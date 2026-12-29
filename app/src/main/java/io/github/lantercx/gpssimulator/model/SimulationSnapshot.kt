package io.github.lantercx.gpssimulator.model

import org.json.JSONArray
import org.json.JSONObject

data class SimulationSnapshot(
    val active: Boolean = false,
    val generation: Long = 0L,
    val expiresAtElapsedRealtimeMs: Long = 0L,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Double = 35.0,
    val accuracy: Float = 5.0f,
    val speed: Float = 0.0f,
    val bearing: Float = 0.0f,
    val timeMs: Long = 0L,
    val elapsedRealtimeNanos: Long = 0L,
    val mode: String = SimulationMode.IDLE.name,
    val targetUids: Set<Int> = emptySet()
) {
    fun isValidAt(nowElapsedRealtimeMs: Long): Boolean {
        if (!active) return false
        if (expiresAtElapsedRealtimeMs <= 0L) return false
        if (nowElapsedRealtimeMs > expiresAtElapsedRealtimeMs) return false
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return false
        if (latitude.isNaN() || longitude.isNaN() || altitude.isNaN()) return false
        return true
    }

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("active", active)
        obj.put("generation", generation)
        obj.put("expiresAtElapsedRealtimeMs", expiresAtElapsedRealtimeMs)
        obj.put("latitude", latitude)
        obj.put("longitude", longitude)
        obj.put("altitude", altitude)
        obj.put("accuracy", accuracy.toDouble())
        obj.put("speed", speed.toDouble())
        obj.put("bearing", bearing.toDouble())
        obj.put("timeMs", timeMs)
        obj.put("elapsedRealtimeNanos", elapsedRealtimeNanos)
        obj.put("mode", mode)
        val uidsArray = JSONArray()
        targetUids.sorted().forEach { uid ->
            if (uid >= TargetUidFilter.FIRST_APPLICATION_UID) {
                uidsArray.put(uid)
            }
        }
        obj.put("targetUids", uidsArray)
        return obj.toString()
    }

    companion object {
        const val DEFAULT_TTL_MS = 5_000L

        val INACTIVE = SimulationSnapshot(active = false)

        fun fromJson(raw: String?): SimulationSnapshot {
            if (raw.isNullOrBlank()) return INACTIVE
            return try {
                val obj = JSONObject(raw)
                val uids = mutableSetOf<Int>()
                val arr = obj.optJSONArray("targetUids")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val uid = arr.optInt(i, -1)
                        if (uid >= TargetUidFilter.FIRST_APPLICATION_UID) {
                            uids.add(uid)
                        }
                    }
                }
                SimulationSnapshot(
                    active = obj.optBoolean("active", false),
                    generation = obj.optLong("generation", 0L),
                    expiresAtElapsedRealtimeMs = obj.optLong("expiresAtElapsedRealtimeMs", 0L),
                    latitude = obj.optDouble("latitude", 0.0),
                    longitude = obj.optDouble("longitude", 0.0),
                    altitude = obj.optDouble("altitude", 35.0),
                    accuracy = obj.optDouble("accuracy", 5.0).toFloat(),
                    speed = obj.optDouble("speed", 0.0).toFloat(),
                    bearing = obj.optDouble("bearing", 0.0).toFloat(),
                    timeMs = obj.optLong("timeMs", 0L),
                    elapsedRealtimeNanos = obj.optLong("elapsedRealtimeNanos", 0L),
                    mode = obj.optString("mode", SimulationMode.IDLE.name),
                    targetUids = uids
                )
            } catch (_: Throwable) {
                INACTIVE
            }
        }
    }
}

object TargetUidFilter {
    const val FIRST_APPLICATION_UID = 10000
    const val SYSTEM_UID = 1000
    const val PHONE_UID = 1001

    fun isSelectableAppUid(uid: Int): Boolean = uid >= FIRST_APPLICATION_UID

    fun shouldFilter(
        callingUid: Int,
        snapshot: SimulationSnapshot,
        nowElapsedRealtimeMs: Long
    ): Boolean {
        if (callingUid < FIRST_APPLICATION_UID) return false
        if (!snapshot.isValidAt(nowElapsedRealtimeMs)) return false
        return callingUid in snapshot.targetUids
    }

    fun isAuthorizedIpcCaller(callingUid: Int, ownUid: Int): Boolean {
        return callingUid == SYSTEM_UID || callingUid == PHONE_UID || callingUid == ownUid
    }
}
