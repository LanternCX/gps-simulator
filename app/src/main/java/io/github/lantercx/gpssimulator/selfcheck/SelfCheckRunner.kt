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

        // 1. Module status
        val sysAlive = hb.isSystemServerAlive(nowElapsed)
        val phoneAlive = hb.isPhoneProcessAlive(nowElapsed)
        results.add(
            SelfCheckItem(
                title = "增强模块状态",
                status = when {
                    sysAlive && phoneAlive -> SelfCheckStatus.PASS
                    sysAlive -> SelfCheckStatus.WARN
                    else -> SelfCheckStatus.INFO
                },
                detail = buildString {
                    append("系统框架：${if (sysAlive) "已连接" else "未连接"}")
                    append(" · 电话服务：${if (phoneAlive) "已连接" else "未连接"}")
                    if (!sysAlive) append("（未激活时以下为真实环境读数）")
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
                    title = "定位权限",
                    status = SelfCheckStatus.FAIL,
                    detail = "未授予定位权限，无法检查定位与卫星状态"
                )
            )
            return@withContext results
        }

        val lm = context.getSystemService(LocationManager::class.java)
        if (lm == null) {
            results.add(
                SelfCheckItem(
                    title = "系统定位服务",
                    status = SelfCheckStatus.FAIL,
                    detail = "当前设备无法获取系统定位服务"
                )
            )
            return@withContext results
        }

        // 3. System location services
        val allProviders = runCatching { lm.allProviders }.getOrDefault(emptyList())
        val enabledProviders = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        results.add(
            SelfCheckItem(
                title = "系统定位服务",
                status = if (allProviders.isNotEmpty()) SelfCheckStatus.PASS else SelfCheckStatus.WARN,
                detail = "可用：${allProviders.joinToString("、")} · 已启用：${enabledProviders.joinToString("、")}"
            )
        )

        // 4. System mock permission check
        val appOpsResult = checkMockAppOp()
        results.add(appOpsResult)

        // 5. Cached location & mock flag check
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
                title = "位置读取与模拟标记",
                status = when {
                    anyMockFlag -> SelfCheckStatus.FAIL
                    validLast.isNotEmpty() -> SelfCheckStatus.PASS
                    else -> SelfCheckStatus.INFO
                },
                detail = if (validLast.isEmpty()) {
                    "暂无缓存位置（室内无信号或模块未激活）"
                } else {
                    lastLocations.joinToString(" · ") { (p, loc) ->
                        if (loc == null) "$p：无"
                        else String.format(
                            Locale.US,
                            "$p：%.5f, %.5f（精度 %.1fm，%s）",
                            loc.latitude, loc.longitude, loc.accuracy,
                            if (isLocationMarkedMock(loc)) "有模拟标记" else "无模拟标记"
                        )
                    }
                }
            )
        )

        // 6. Real-time location check
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && LocationManager.GPS_PROVIDER in enabledProviders) {
            val currentLoc = fetchCurrentLocation(lm, LocationManager.GPS_PROVIDER)
            results.add(
                SelfCheckItem(
                    title = "实时定位",
                    status = when {
                        currentLoc == null -> SelfCheckStatus.INFO
                        isLocationMarkedMock(currentLoc) -> SelfCheckStatus.FAIL
                        else -> SelfCheckStatus.PASS
                    },
                    detail = if (currentLoc == null) {
                        "3 秒内未获取到新的实时位置"
                    } else {
                        String.format(
                            Locale.US,
                            "%.5f, %.5f · 海拔 %.1fm · 精度 %.1fm · %s",
                            currentLoc.latitude, currentLoc.longitude,
                            currentLoc.altitude, currentLoc.accuracy,
                            if (isLocationMarkedMock(currentLoc)) "有模拟标记" else "无模拟标记"
                        )
                    }
                )
            )
        }

        // 7. Continuous location & time consistency
        val updates = collectLocationUpdates(lm, durationMs = 2_500L)
        val continuityStatus: SelfCheckStatus
        val continuityDetail: String
        if (updates.isEmpty()) {
            continuityStatus = SelfCheckStatus.INFO
            continuityDetail = "2.5 秒内未收到连续位置更新（未模拟或室内无信号）"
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
                "收到 %d 次更新 · 时间%s（偏差 %dms）· 速度 %.1fm/s · 精度 %.1fm",
                updates.size,
                if (monotonic) "连续" else "存在回退",
                clockDeltaMs,
                last.speed,
                last.accuracy
            )
        }
        results.add(
            SelfCheckItem(
                title = "连续定位与时间",
                status = continuityStatus,
                detail = continuityDetail
            )
        )

        // 8. Satellite status & signal data
        if (hasFine) {
            val (satCount, usedCount, nmeaSamples) = collectGnssAndNmea(lm, durationMs = 2_500L)
            results.add(
                SelfCheckItem(
                    title = "卫星状态",
                    status = when {
                        usedCount in 4..24 -> SelfCheckStatus.PASS
                        satCount > 0 -> SelfCheckStatus.WARN
                        else -> SelfCheckStatus.INFO
                    },
                    detail = if (satCount == 0) {
                        "2.5 秒内未收到卫星信息"
                    } else {
                        "可见卫星 $satCount 颗 · 参与定位 $usedCount 颗"
                    }
                )
            )

            val validNmeaCount = nmeaSamples.count { GnssDataSynthesizer.verifyNmeaChecksum(it) }
            results.add(
                SelfCheckItem(
                    title = "卫星信号数据",
                    status = when {
                        nmeaSamples.isNotEmpty() && validNmeaCount == nmeaSamples.size -> SelfCheckStatus.PASS
                        nmeaSamples.isNotEmpty() -> SelfCheckStatus.WARN
                        else -> SelfCheckStatus.INFO
                    },
                    detail = if (nmeaSamples.isEmpty()) {
                        "2.5 秒内未收到卫星信号数据"
                    } else {
                        "收到 ${nmeaSamples.size} 条数据（校验通过 $validNmeaCount 条）"
                    }
                )
            )
        }

        // 9. Optional Google Fused location check
        val gmsResult = checkGmsFused()
        results.add(gmsResult)

        // 10. Current simulation state & auto-restore summary
        results.add(
            SelfCheckItem(
                title = "模拟状态与停止恢复",
                status = SelfCheckStatus.INFO,
                detail = if (simActive) {
                    String.format(
                        Locale.US,
                        "正在模拟（%.5f, %.5f）· 停止后数秒内自动恢复真实定位",
                        snapshot.latitude, snapshot.longitude
                    )
                } else {
                    "当前未启动模拟，设备处于真实定位状态"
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
                title = "系统模拟权限状态",
                status = if (clean) SelfCheckStatus.PASS else SelfCheckStatus.WARN,
                detail = if (clean) {
                    "未开启系统官方模拟位置权限（无常规模拟痕迹）"
                } else {
                    "检测到已开启系统模拟位置权限，建议在系统设置中关闭"
                }
            )
        } catch (t: Throwable) {
            SelfCheckItem(
                title = "系统模拟权限状态",
                status = SelfCheckStatus.INFO,
                detail = "当前无法读取权限状态"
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
                    title = "Google 融合定位",
                    status = SelfCheckStatus.INFO,
                    detail = "当前设备未启用 Google 服务或暂无缓存位置"
                )
            } else {
                val mockFlag = isLocationMarkedMock(loc)
                SelfCheckItem(
                    title = "Google 融合定位",
                    status = if (mockFlag) SelfCheckStatus.FAIL else SelfCheckStatus.PASS,
                    detail = String.format(
                        Locale.US,
                        "%.5f, %.5f · 精度 %.1fm · %s",
                        loc.latitude, loc.longitude, loc.accuracy,
                        if (mockFlag) "有模拟标记" else "无模拟标记"
                    )
                )
            }
        } catch (t: Throwable) {
            SelfCheckItem(
                title = "Google 融合定位",
                status = SelfCheckStatus.INFO,
                detail = "当前设备未安装 Google 服务"
            )
        }
    }
}
