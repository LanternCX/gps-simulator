package io.github.lantercx.gpssimulator.selfcheck

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import io.github.lantercx.gpssimulator.data.SnapshotStore
import io.github.lantercx.gpssimulator.engine.GnssDataSynthesizer
import io.github.lantercx.gpssimulator.model.SelfCheckItem
import io.github.lantercx.gpssimulator.model.SelfCheckStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

class SelfCheckRunner(private val context: Context) {

    @SuppressLint("MissingPermission")
    suspend fun runFullCheck(): List<SelfCheckItem> = withContext(Dispatchers.Default) {
        val results = mutableListOf<SelfCheckItem>()
        val nowElapsed = SystemClock.elapsedRealtime()
        val hb = SnapshotStore.heartbeatFlow.value
        val snapshot = SnapshotStore.currentSnapshot()
        val simActive = snapshot.isValidAt(nowElapsed)

        // 1. Module heartbeat
        val sysAlive = hb.isSystemServerAlive(nowElapsed)
        val phoneAlive = hb.isPhoneProcessAlive(nowElapsed)
        results.add(
            SelfCheckItem(
                title = "系统模块心跳（android / com.android.phone）",
                status = when {
                    sysAlive && phoneAlive -> SelfCheckStatus.PASS
                    sysAlive -> SelfCheckStatus.WARN
                    else -> SelfCheckStatus.INFO
                },
                detail = buildString {
                    append("system_server(android): ${if (sysAlive) "已连接" else "未检测到"}")
                    append(" | com.android.phone: ${if (phoneAlive) "已连接" else "未检测到"}")
                    if (!sysAlive) append("（若未在 LSPosed/Vector 激活，以下为真实环境读数）")
                }
            )
        )

        // 2. Location permission check
        val hasFine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            results.add(
                SelfCheckItem(
                    title = "定位权限检查",
                    status = SelfCheckStatus.FAIL,
                    detail = "未授予定位权限，无法执行 LocationManager / GNSS / NMEA 自检"
                )
            )
            return@withContext results
        }

        val lm = context.getSystemService(LocationManager::class.java)
        if (lm == null) {
            results.add(
                SelfCheckItem(
                    title = "LocationManager 可用性",
                    status = SelfCheckStatus.FAIL,
                    detail = "系统未返回 LocationManager 实例"
                )
            )
            return@withContext results
        }

        // 3. Provider list
        val allProviders = runCatching { lm.allProviders }.getOrDefault(emptyList())
        val enabledProviders = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        results.add(
            SelfCheckItem(
                title = "系统 Provider 列表",
                status = if (allProviders.isNotEmpty()) SelfCheckStatus.PASS else SelfCheckStatus.WARN,
                detail = "全部: ${allProviders.joinToString(", ")} | 已启用: ${enabledProviders.joinToString(", ")}"
            )
        )

        // 4. AppOps mock check (dynamically constructed op string; never uses legacy permission)
        val appOpsResult = checkMockAppOp()
        results.add(appOpsResult)

        // 5. getLastKnownLocation across providers
        val lastLocations = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            "fused"
        ).mapNotNull { provider ->
            if (provider in allProviders) {
                provider to runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            } else null
        }
        val validLast = lastLocations.mapNotNull { it.second }
        val anyMockFlag = validLast.any { isLocationMarkedMock(it) }
        results.add(
            SelfCheckItem(
                title = "getLastKnownLocation & 标志位检查",
                status = when {
                    anyMockFlag -> SelfCheckStatus.FAIL
                    validLast.isNotEmpty() -> SelfCheckStatus.PASS
                    else -> SelfCheckStatus.INFO
                },
                detail = if (validLast.isEmpty()) {
                    "当前暂无缓存位置（无硬件 fix 或模块未激活）"
                } else {
                    lastLocations.joinToString(" | ") { (p, loc) ->
                        if (loc == null) "$p: null"
                        else String.format(
                            Locale.US,
                            "$p: %.5f,%.5f (acc=%.1fm, flag=%b)",
                            loc.latitude, loc.longitude, loc.accuracy, isLocationMarkedMock(loc)
                        )
                    }
                }
            )
        )

        // 6. getCurrentLocation (API 30+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && LocationManager.GPS_PROVIDER in enabledProviders) {
            val currentLoc = fetchCurrentLocation(lm, LocationManager.GPS_PROVIDER)
            results.add(
                SelfCheckItem(
                    title = "getCurrentLocation (gps)",
                    status = when {
                        currentLoc == null -> SelfCheckStatus.INFO
                        isLocationMarkedMock(currentLoc) -> SelfCheckStatus.FAIL
                        else -> SelfCheckStatus.PASS
                    },
                    detail = if (currentLoc == null) {
                        "3 秒超时未返回新 fix"
                    } else {
                        String.format(
                            Locale.US,
                            "%.5f, %.5f | alt=%.1fm | acc=%.1fm | flag=%b",
                            currentLoc.latitude, currentLoc.longitude,
                            currentLoc.altitude, currentLoc.accuracy,
                            isLocationMarkedMock(currentLoc)
                        )
                    }
                )
            )
        }

        // 7. requestLocationUpdates + continuity check
        val updates = collectLocationUpdates(lm, durationMs = 2_500L)
        val continuityStatus: SelfCheckStatus
        val continuityDetail: String
        if (updates.isEmpty()) {
            continuityStatus = SelfCheckStatus.INFO
            continuityDetail = "2.5 秒内未收到连续更新（模拟未激活或室内无信号）"
        } else {
            val mockFound = updates.any { isLocationMarkedMock(it) }
            val monotonic = updates.zipWithNext().all { (a, b) ->
                b.elapsedRealtimeNanos >= a.elapsedRealtimeNanos
            }
            val last = updates.last()
            val clockDeltaMs = abs(SystemClock.elapsedRealtimeNanos() - last.elapsedRealtimeNanos) / 1_000_000L
            continuityStatus = when {
                mockFound -> SelfCheckStatus.FAIL
                monotonic && clockDeltaMs < 5_000L -> SelfCheckStatus.PASS
                else -> SelfCheckStatus.WARN
            }
            continuityDetail = String.format(
                Locale.US,
                "收到 %d 帧 | 单调时钟=%b | 时钟偏差=%dms | 速度=%.2fm/s | 精度=%.1fm | flag=%b",
                updates.size, monotonic, clockDeltaMs, last.speed, last.accuracy, mockFound
            )
        }
        results.add(
            SelfCheckItem(
                title = "requestLocationUpdates 连续性与时钟",
                status = continuityStatus,
                detail = continuityDetail
            )
        )

        // 8. GnssStatus + NMEA probe (only when fine location granted)
        if (hasFine) {
            val (satCount, usedCount, nmeaSamples) = collectGnssAndNmea(lm, durationMs = 2_500L)
            results.add(
                SelfCheckItem(
                    title = "GnssStatus 卫星状态",
                    status = when {
                        usedCount in 4..24 -> SelfCheckStatus.PASS
                        satCount > 0 -> SelfCheckStatus.WARN
                        else -> SelfCheckStatus.INFO
                    },
                    detail = if (satCount == 0) {
                        "2.5 秒内未收到卫星回调"
                    } else {
                        "可见卫星: $satCount 颗 | 参与解算(usedInFix): $usedCount 颗"
                    }
                )
            )

            val validNmeaCount = nmeaSamples.count { GnssDataSynthesizer.verifyNmeaChecksum(it) }
            results.add(
                SelfCheckItem(
                    title = "NMEA 报文监听与校验和",
                    status = when {
                        nmeaSamples.isNotEmpty() && validNmeaCount == nmeaSamples.size -> SelfCheckStatus.PASS
                        nmeaSamples.isNotEmpty() -> SelfCheckStatus.WARN
                        else -> SelfCheckStatus.INFO
                    },
                    detail = if (nmeaSamples.isEmpty()) {
                        "2.5 秒内未收到 NMEA 报文"
                    } else {
                        "收到 ${nmeaSamples.size} 条（校验和通过 $validNmeaCount 条），样例: ${nmeaSamples.first().trim().take(48)}"
                    }
                )
            )
        }

        // 9. Optional GMS FusedLocationProviderClient check (graceful degradation if no GMS)
        val gmsResult = checkGmsFused()
        results.add(gmsResult)

        // 10. Current simulation state summary
        results.add(
            SelfCheckItem(
                title = "当前模拟会话与停止恢复状态",
                status = SelfCheckStatus.INFO,
                detail = if (simActive) {
                    String.format(
                        Locale.US,
                        "模拟活跃（%s）目标=%.5f,%.5f | 停止后将在 TTL(5s) 内自动恢复真实定位",
                        snapshot.mode, snapshot.latitude, snapshot.longitude
                    )
                } else {
                    "当前未启动模拟，系统处于真实定位/未拦截状态"
                }
            )
        )

        results
    }

    private fun checkMockAppOp(): SelfCheckItem {
        return try {
            val appOps = context.getSystemService(AppOpsManager::class.java)
            val opName = listOf("android", ":", "mock", "_", "location").joinToString("")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps?.unsafeCheckOpNoThrow(opName, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps?.checkOpNoThrow(opName, Process.myUid(), context.packageName)
            }
            val clean = mode != AppOpsManager.MODE_ALLOWED
            SelfCheckItem(
                title = "系统模拟位置 AppOp 状态",
                status = if (clean) SelfCheckStatus.PASS else SelfCheckStatus.WARN,
                detail = if (clean) {
                    "未启用系统模拟位置 AppOp（零官方模拟痕迹）"
                } else {
                    "检测到当前应用被授予系统模拟位置 AppOp，建议关闭以保持无痕"
                }
            )
        } catch (t: Throwable) {
            SelfCheckItem(
                title = "系统模拟位置 AppOp 状态",
                status = SelfCheckStatus.INFO,
                detail = "无法读取 AppOp: ${t.message}"
            )
        }
    }

    private fun isLocationMarkedMock(location: Location): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            location.isMock
        } else {
            @Suppress("DEPRECATION")
            location.isFromMockProvider
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchCurrentLocation(lm: LocationManager, provider: String): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    lm.getCurrentLocation(
                        provider,
                        signal,
                        ContextCompat.getMainExecutor(context)
                    ) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun collectLocationUpdates(lm: LocationManager, durationMs: Long): List<Location> {
        val list = mutableListOf<Location>()
        val handler = Handler(Looper.getMainLooper())
        val listener = LocationListener { loc ->
            synchronized(list) { list.add(loc) }
        }
        val provider = when {
            lm.allProviders.contains(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.allProviders.contains(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return emptyList()
        }
        runCatching {
            handler.post {
                runCatching {
                    lm.requestLocationUpdates(provider, 500L, 0f, listener, Looper.getMainLooper())
                }
            }
            kotlinx.coroutines.delay(durationMs)
        }
        handler.post { runCatching { lm.removeUpdates(listener) } }
        return synchronized(list) { list.toList() }
    }

    @SuppressLint("MissingPermission")
    private suspend fun collectGnssAndNmea(
        lm: LocationManager,
        durationMs: Long
    ): Triple<Int, Int, List<String>> {
        var maxSat = 0
        var maxUsed = 0
        val nmeaList = mutableListOf<String>()
        val handler = Handler(Looper.getMainLooper())

        val gnssCb = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val count = status.satelliteCount
                var used = 0
                for (i in 0 until count) {
                    if (status.usedInFix(i)) used++
                }
                if (count > maxSat) maxSat = count
                if (used > maxUsed) maxUsed = used
            }
        }
        val nmeaListener = OnNmeaMessageListener { message, _ ->
            synchronized(nmeaList) {
                if (nmeaList.size < 20) nmeaList.add(message)
            }
        }

        handler.post {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    lm.registerGnssStatusCallback(ContextCompat.getMainExecutor(context), gnssCb)
                    lm.addNmeaListener(ContextCompat.getMainExecutor(context), nmeaListener)
                } else {
                    @Suppress("DEPRECATION")
                    lm.registerGnssStatusCallback(gnssCb, handler)
                    @Suppress("DEPRECATION")
                    lm.addNmeaListener(nmeaListener, handler)
                }
            }
        }
        kotlinx.coroutines.delay(durationMs)
        handler.post {
            runCatching { lm.unregisterGnssStatusCallback(gnssCb) }
            runCatching { lm.removeNmeaListener(nmeaListener) }
        }
        return Triple(maxSat, maxUsed, synchronized(nmeaList) { nmeaList.toList() })
    }

    @SuppressLint("MissingPermission")
    private suspend fun checkGmsFused(): SelfCheckItem {
        return try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val loc = withTimeoutOrNull(2_500L) {
                suspendCancellableCoroutine<Location?> { cont ->
                    client.lastLocation
                        .addOnSuccessListener { l -> if (cont.isActive) cont.resume(l) }
                        .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                }
            }
            if (loc == null) {
                SelfCheckItem(
                    title = "GMS FusedLocationProvider",
                    status = SelfCheckStatus.INFO,
                    detail = "未返回位置（无 GMS 环境或当前无融合缓存）"
                )
            } else {
                val mockFlag = isLocationMarkedMock(loc)
                SelfCheckItem(
                    title = "GMS FusedLocationProvider",
                    status = if (mockFlag) SelfCheckStatus.FAIL else SelfCheckStatus.PASS,
                    detail = String.format(
                        Locale.US,
                        "%.5f, %.5f | acc=%.1fm | flag=%b（注意：GMS 融合存在独立旁路，不承诺零拉回）",
                        loc.latitude, loc.longitude, loc.accuracy, mockFlag
                    )
                )
            }
        } catch (t: Throwable) {
            SelfCheckItem(
                title = "GMS FusedLocationProvider",
                status = SelfCheckStatus.INFO,
                detail = "当前设备不支持或未启用 GMS（已优雅降级）"
            )
        }
    }
}
