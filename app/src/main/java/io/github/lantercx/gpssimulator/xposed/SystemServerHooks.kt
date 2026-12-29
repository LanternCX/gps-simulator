package io.github.lantercx.gpssimulator.xposed

import android.location.GnssStatus
import android.location.Location
import android.net.wifi.WifiInfo
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.lantercx.gpssimulator.engine.GnssDataSynthesizer
import io.github.lantercx.gpssimulator.engine.SyntheticSatellite
import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import io.github.lantercx.gpssimulator.model.TargetUidFilter
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * system_server ("android") hooks:
 * 1) LocationProviderManager: constructor registration, onReportLocation, getLastLocation/getLastLocationUnsafe, 1Hz scheduler.
 * 2) GnssStatusProvider: onReportSvStatus + GnssStatus.Builder multi-constellation injection.
 * 3) GnssNmeaProvider + GnssNative.readNmea: lazy-read NMEA replacement & periodic push.
 * 4) GnssMeasurementsProvider: suppress real raw measurements while active.
 * 5) SystemServiceManager.startServiceFromJar -> com.android.wifi APEX classloader -> WifiServiceImpl filtering by targetUid.
 *
 * Every hook is fail-open (wrapped in try/catch Throwable) and never blocks system_server hot paths.
 */
object SystemServerHooks {
    private val initialized = AtomicBoolean(false)
    private val wifiHooked = AtomicBoolean(false)
    private val schedulerStarted = AtomicBoolean(false)
    private val schedulerErrorCount = AtomicInteger(0)

    private val providerManagers = ConcurrentHashMap<String, Any>()
    private val gnssStatusProviders = Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    private val gnssNmeaProviders = Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    private val pendingNmeaQueue = ConcurrentLinkedQueue<String>()

    @Volatile
    private var locationResultClass: Class<*>? = null
    @Volatile
    private var isInjectingLocation = ThreadLocal<Boolean>()
    @Volatile
    private var isInjectingGnss = ThreadLocal<Boolean>()

    fun init(classLoader: ClassLoader) {
        if (!initialized.compareAndSet(false, true)) return
        SnapshotClient.ensureStarted("android")

        runSafe("LocationProviderManager") { hookLocationProviderManager(classLoader) }
        runSafe("GnssStatusProvider") { hookGnssStatusProvider(classLoader) }
        runSafe("GnssNmeaProvider") { hookGnssNmeaProvider(classLoader) }
        runSafe("GnssMeasurementsProvider") { hookGnssMeasurementsProvider(classLoader) }
        runSafe("WifiApexLoader") { hookWifiApexLoading(classLoader) }

        startInjectionScheduler()
    }

    // -------------------------------------------------------------------------
    // 1. LocationProviderManager hooks
    // -------------------------------------------------------------------------
    private fun hookLocationProviderManager(cl: ClassLoader) {
        val lpmClass = XposedHelpers.findClass(
            "com.android.server.location.provider.LocationProviderManager",
            cl
        )
        locationResultClass = runCatching {
            XposedHelpers.findClass("android.location.LocationResult", cl)
        }.getOrNull()

        // Track every LocationProviderManager instance by provider name (gps/network/fused/passive)
        XposedBridge.hookAllConstructors(lpmClass, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try {
                    val name = resolveProviderName(param.thisObject) ?: return
                    providerManagers[name] = param.thisObject
                } catch (_: Throwable) {
                }
            }
        })

        // Replace incoming real LocationResult with clean simulated LocationResult
        val reportHooks = XposedBridge.hookAllMethods(lpmClass, "onReportLocation", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                try {
                    if (isInjectingLocation.get() == true) return
                    val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return
                    if (param.args.isEmpty()) return
                    val providerName = resolveProviderName(param.thisObject) ?: "gps"
                    val arg0 = param.args[0]
                    if (arg0 != null && locationResultClass?.isInstance(arg0) == true) {
                        val fakeResult = createLocationResult(snapshot, providerName)
                        if (fakeResult != null) {
                            param.args[0] = fakeResult
                        }
                    } else if (arg0 is Location) {
                        param.args[0] = buildCleanLocation(snapshot, providerName)
                    }
                } catch (_: Throwable) {
                }
            }
        })

        // Ensure getLastLocation & getLastLocationUnsafe return simulated Location even without prior hardware fix
        val lastLocHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try {
                    val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return
                    val providerName = resolveProviderName(param.thisObject) ?: "gps"
                    param.result = buildCleanLocation(snapshot, providerName)
                } catch (_: Throwable) {
                }
            }
        }
        val lastLocHooks = XposedBridge.hookAllMethods(lpmClass, "getLastLocation", lastLocHook)
        val lastUnsafeHooks = XposedBridge.hookAllMethods(lpmClass, "getLastLocationUnsafe", lastLocHook)
        XposedBridge.log(
            "${XposedEntry.TAG}: LocationProviderManager hooks installed " +
                "(onReportLocation=${reportHooks.size}, getLastLocation=${lastLocHooks.size}, " +
                "getLastLocationUnsafe=${lastUnsafeHooks.size})"
        )
    }

    // -------------------------------------------------------------------------
    // 2. GnssStatusProvider hooks
    // -------------------------------------------------------------------------
    private fun hookGnssStatusProvider(cl: ClassLoader) {
        val statusClass = XposedHelpers.findClass(
            "com.android.server.location.gnss.GnssStatusProvider",
            cl
        )
        XposedBridge.hookAllConstructors(statusClass, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                synchronized(gnssStatusProviders) {
                    gnssStatusProviders.add(param.thisObject)
                }
            }
        })
        XposedBridge.hookAllMethods(statusClass, "onReportSvStatus", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                try {
                    if (isInjectingGnss.get() == true) return
                    val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return
                    if (param.args.isNotEmpty() && param.args[0] is GnssStatus) {
                        val sats = GnssDataSynthesizer.generateSatellites(
                            snapshot,
                            System.currentTimeMillis() / 1000L
                        )
                        val fakeStatus = buildGnssStatus(sats)
                        if (fakeStatus != null) {
                            param.args[0] = fakeStatus
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        })
        XposedBridge.log("${XposedEntry.TAG}: GnssStatusProvider hooks installed")
    }

    // -------------------------------------------------------------------------
    // 3. GnssNmeaProvider + GnssNative.readNmea hooks
    // -------------------------------------------------------------------------
    private fun hookGnssNmeaProvider(cl: ClassLoader) {
        val nmeaClass = XposedHelpers.findClass(
            "com.android.server.location.gnss.GnssNmeaProvider",
            cl
        )
        XposedBridge.hookAllConstructors(nmeaClass, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                synchronized(gnssNmeaProviders) {
                    gnssNmeaProviders.add(param.thisObject)
                }
            }
        })

        // AOSP16: onReportNmea(long timestamp) lazily pulls NMEA text via GnssNative.readNmea(byte[], int)
        XposedBridge.hookAllMethods(nmeaClass, "onReportNmea", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                try {
                    if (isInjectingGnss.get() == true) return
                    val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return
                    // Suppress hardware-triggered real NMEA while simulation scheduler pushes coherent NMEA
                    if (snapshot.active) {
                        param.result = null
                    }
                } catch (_: Throwable) {
                }
            }
        })

        val gnssNativeClass = XposedHelpers.findClass(
            "com.android.server.location.gnss.hal.GnssNative",
            cl
        )
        XposedBridge.hookAllMethods(gnssNativeClass, "readNmea", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                try {
                    val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return
                    if (param.args.size < 2) return
                    val buffer = param.args[0] as? ByteArray ?: return
                    val bufferSize = (param.args[1] as? Int) ?: buffer.size
                    val sentence = pendingNmeaQueue.poll() ?: run {
                        val sats = GnssDataSynthesizer.generateSatellites(
                            snapshot,
                            System.currentTimeMillis() / 1000L
                        )
                        GnssDataSynthesizer.generateNmeaSentences(snapshot, sats).first()
                    }
                    val bytes = sentence.toByteArray(Charsets.US_ASCII)
                    val len = minOf(bytes.size, bufferSize, buffer.size)
                    System.arraycopy(bytes, 0, buffer, 0, len)
                    param.result = len
                } catch (_: Throwable) {
                }
            }
        })
        XposedBridge.log("${XposedEntry.TAG}: GnssNmeaProvider + GnssNative.readNmea hooks installed")
    }

    // -------------------------------------------------------------------------
    // 4. GnssMeasurementsProvider hook (suppress real raw pseudoranges while active)
    // -------------------------------------------------------------------------
    private fun hookGnssMeasurementsProvider(cl: ClassLoader) {
        val measClass = XposedHelpers.findClass(
            "com.android.server.location.gnss.GnssMeasurementsProvider",
            cl
        )
        XposedBridge.hookAllMethods(measClass, "onReportMeasurements", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                try {
                    if (SnapshotClient.activeSnapshotOrNull() != null) {
                        param.result = null
                    }
                } catch (_: Throwable) {
                }
            }
        })
        XposedBridge.log("${XposedEntry.TAG}: GnssMeasurementsProvider suppression hook installed")
    }

    // -------------------------------------------------------------------------
    // 5. Wi-Fi APEX (com.android.wifi) classloader capture & UID filtering
    // -------------------------------------------------------------------------
    private fun hookWifiApexLoading(cl: ClassLoader) {
        val ssmClass = XposedHelpers.findClass(
            "com.android.server.SystemServiceManager",
            cl
        )
        XposedBridge.hookAllMethods(ssmClass, "startServiceFromJar", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try {
                    if (wifiHooked.get()) return
                    val serviceObj = param.result ?: return
                    val className = serviceObj.javaClass.name
                    if (className.startsWith("com.android.server.wifi.")) {
                        val wifiCl = serviceObj.javaClass.classLoader ?: return
                        if (wifiHooked.compareAndSet(false, true)) {
                            hookWifiServices(wifiCl)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        })
        XposedBridge.log("${XposedEntry.TAG}: SystemServiceManager.startServiceFromJar watcher installed")
    }

    private fun hookWifiServices(wifiCl: ClassLoader) {
        runSafe("WifiServiceImpl") {
            val wifiServiceImpl = XposedHelpers.findClass(
                "com.android.server.wifi.WifiServiceImpl",
                wifiCl
            )
            // AOSP16 WifiServiceImpl.getScanResults(String, String) returns ParceledListSlice<ScanResult>,
            // NOT java.util.List. Returning null causes WifiManager.getScanResults() to safely return emptyList().
            val scanHooks = XposedBridge.hookAllMethods(wifiServiceImpl, "getScanResults", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return
                        val uid = Binder.getCallingUid()
                        if (TargetUidFilter.shouldFilter(uid, snapshot, SystemClock.elapsedRealtime())) {
                            param.result = null
                        }
                    } catch (_: Throwable) {
                    }
                }
            })

            val connHooks = XposedBridge.hookAllMethods(wifiServiceImpl, "getConnectionInfo", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    try {
                        val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return
                        val uid = Binder.getCallingUid()
                        if (!TargetUidFilter.shouldFilter(uid, snapshot, SystemClock.elapsedRealtime())) return
                        val info = param.result as? WifiInfo ?: return
                        // Sanitize BSSID/SSID only; preserve connectivity/IP/linkSpeed fields so apps don't break
                        param.result = sanitizeWifiInfo(info)
                    } catch (_: Throwable) {
                    }
                }
            })
            XposedBridge.log(
                "${XposedEntry.TAG}: WifiServiceImpl (APEX) hooks installed " +
                    "(getScanResults=${scanHooks.size}, getConnectionInfo=${connHooks.size})"
            )
        }
    }

    private fun sanitizeWifiInfo(original: WifiInfo): WifiInfo {
        return try {
            val copy = WifiInfo::class.java.getConstructor(WifiInfo::class.java).newInstance(original)
            runCatching { XposedHelpers.callMethod(copy, "setBSSID", "02:00:00:00:00:00") }
            runCatching { XposedHelpers.setObjectField(copy, "mBSSID", "02:00:00:00:00:00") }
            runCatching { XposedHelpers.setObjectField(copy, "mWifiSsid", null) }
            copy
        } catch (_: Throwable) {
            original
        }
    }

    // -------------------------------------------------------------------------
    // 6. Periodic 1Hz injection scheduler (Location + GnssStatus + NMEA)
    // -------------------------------------------------------------------------
    private fun startInjectionScheduler() {
        if (!schedulerStarted.compareAndSet(false, true)) return
        val thread = Thread({
            runCatching { Thread.sleep(5_000L) }
            while (true) {
                try {
                    val snapshot = SnapshotClient.activeSnapshotOrNull()
                    if (snapshot != null) {
                        injectAllProviders(snapshot)
                        injectGnssAndNmea(snapshot)
                        schedulerErrorCount.set(0)
                    } else {
                        pendingNmeaQueue.clear()
                    }
                } catch (t: Throwable) {
                    val errCount = schedulerErrorCount.incrementAndGet()
                    if (errCount <= 3 || errCount % 60 == 0) {
                        XposedBridge.log("${XposedEntry.TAG}: scheduler tick error #$errCount: ${t.javaClass.simpleName}")
                    }
                    // Circuit breaker: back off if repeated errors occur
                    if (errCount >= 10) {
                        runCatching { Thread.sleep(10_000L) }
                    }
                }
                try {
                    Thread.sleep(1_000L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "gps-sim-injector").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
        thread.start()
    }

    private fun injectAllProviders(snapshot: SimulationSnapshot) {
        val entries = providerManagers.entries.toList()
        for ((providerName, manager) in entries) {
            if (providerName == "passive") continue // Passive receives automatically from other managers
            val fakeResult = createLocationResult(snapshot, providerName) ?: continue
            val lock = runCatching {
                XposedHelpers.getObjectField(manager, "mMultiplexerLock")
            }.getOrNull() ?: manager

            isInjectingLocation.set(true)
            try {
                synchronized(lock) {
                    XposedHelpers.callMethod(manager, "onReportLocation", fakeResult)
                }
            } catch (_: Throwable) {
            } finally {
                isInjectingLocation.set(false)
            }
        }
    }

    private fun injectGnssAndNmea(snapshot: SimulationSnapshot) {
        val sats = GnssDataSynthesizer.generateSatellites(snapshot, System.currentTimeMillis() / 1000L)

        // Push GnssStatus to registered GnssStatusProvider instances
        val statusProviders = synchronized(gnssStatusProviders) { gnssStatusProviders.toList() }
        if (statusProviders.isNotEmpty()) {
            val status = buildGnssStatus(sats)
            if (status != null) {
                isInjectingGnss.set(true)
                try {
                    statusProviders.forEach { provider ->
                        runCatching { XposedHelpers.callMethod(provider, "onReportSvStatus", status) }
                    }
                } finally {
                    isInjectingGnss.set(false)
                }
            }
        }

        // Push coherent NMEA sentences via GnssNmeaProvider.onReportNmea(long elapsedRealtimeNanos) + readNmea queue
        val nmeaProviders = synchronized(gnssNmeaProviders) { gnssNmeaProviders.toList() }
        if (nmeaProviders.isNotEmpty()) {
            val sentences = GnssDataSynthesizer.generateNmeaSentences(snapshot, sats)
            val nowNanos = SystemClock.elapsedRealtimeNanos()
            val tsNanos = if (snapshot.elapsedRealtimeNanos in 1L..nowNanos) {
                snapshot.elapsedRealtimeNanos
            } else {
                nowNanos
            }
            isInjectingGnss.set(true)
            try {
                sentences.forEach { sentence ->
                    pendingNmeaQueue.offer(sentence)
                    nmeaProviders.forEach { provider ->
                        runCatching { XposedHelpers.callMethod(provider, "onReportNmea", tsNanos) }
                    }
                }
            } finally {
                isInjectingGnss.set(false)
            }
            while (pendingNmeaQueue.size > 16) {
                pendingNmeaQueue.poll()
            }
        }
    }

    private fun buildCleanLocation(snapshot: SimulationSnapshot, provider: String): Location {
        val nowTime = if (snapshot.timeMs > 0L) snapshot.timeMs else System.currentTimeMillis()
        val nowNanos = SystemClock.elapsedRealtimeNanos()
        return Location(provider).apply {
            latitude = snapshot.latitude
            longitude = snapshot.longitude
            altitude = snapshot.altitude
            accuracy = snapshot.accuracy.coerceIn(1.5f, 100.0f)
            speed = snapshot.speed.coerceAtLeast(0f)
            bearing = ((snapshot.bearing % 360f) + 360f) % 360f
            time = nowTime
            elapsedRealtimeNanos = if (snapshot.elapsedRealtimeNanos in 1L..nowNanos) {
                snapshot.elapsedRealtimeNanos
            } else {
                nowNanos
            }
            verticalAccuracyMeters = (accuracy * 1.4f).coerceIn(2.0f, 100.0f)
            speedAccuracyMetersPerSecond = 0.5f
            bearingAccuracyDegrees = 5.0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                isMock = false
            }
            extras = Bundle().apply {
                putInt("satellites", 9)
            }
        }
    }

    private fun createLocationResult(snapshot: SimulationSnapshot, provider: String): Any? {
        val lrClass = locationResultClass ?: return null
        val loc = buildCleanLocation(snapshot, provider)
        // Explicit reflection for LocationResult.wrap(Location...) (varargs => Location[].class)
        val wrapped = runCatching {
            val wrapMethod = lrClass.getDeclaredMethod("wrap", Array<Location>::class.java).apply {
                isAccessible = true
            }
            wrapMethod.invoke(null, arrayOf(loc))
        }.getOrNull()
        if (wrapped != null) return wrapped

        // Fallback to LocationResult.create(List<Location>)
        return runCatching {
            val createMethod = lrClass.getDeclaredMethod("create", List::class.java).apply {
                isAccessible = true
            }
            createMethod.invoke(null, Collections.singletonList(loc))
        }.onFailure { t ->
            if (schedulerErrorCount.get() < 3) {
                XposedBridge.log("${XposedEntry.TAG}: createLocationResult failed: ${t.javaClass.simpleName}")
            }
        }.getOrNull()
    }

    private fun buildGnssStatus(sats: List<SyntheticSatellite>): GnssStatus? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val builder = GnssStatus.Builder()
            sats.forEach { s ->
                builder.addSatellite(
                    s.constellationType,
                    s.svid,
                    s.cn0DbHz,
                    s.elevationDegrees,
                    s.azimuthDegrees,
                    s.hasEphemeris,
                    s.hasAlmanac,
                    s.usedInFix,
                    true,
                    s.carrierFrequencyHz,
                    false,
                    0f
                )
            }
            builder.build()
        }.getOrNull()
    }

    private fun resolveProviderName(manager: Any): String? {
        return runCatching {
            XposedHelpers.callMethod(manager, "getName") as? String
        }.recoverCatching {
            XposedHelpers.getObjectField(manager, "mName") as? String
        }.getOrNull()
    }

    private fun runSafe(label: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            XposedBridge.log("${XposedEntry.TAG}: $label disabled (fail-open): ${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
