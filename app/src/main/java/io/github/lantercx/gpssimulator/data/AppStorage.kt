package io.github.lantercx.gpssimulator.data

import io.github.lantercx.gpssimulator.model.GpxPoint
import io.github.lantercx.gpssimulator.model.GpxTrack
import io.github.lantercx.gpssimulator.model.SavedPlace
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Simple atomic JSON file store for places, imported GPX tracks, and target fusion-filter packages.
 * Pure java.io.File + org.json implementation so it can be unit-tested directly on the JVM.
 */
class AppStorage(private val rootDir: File) {
    private val placesFile = File(rootDir, "saved_places.json")
    private val tracksFile = File(rootDir, "gpx_tracks.json")
    private val targetsFile = File(rootDir, "target_packages.json")

    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    fun loadPlaces(): List<SavedPlace> {
        val raw = readFileOrNull(placesFile) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        SavedPlace(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            latitude = o.getDouble("latitude"),
                            longitude = o.getDouble("longitude"),
                            altitude = o.optDouble("altitude", 35.0),
                            accuracy = o.optDouble("accuracy", 5.0).toFloat(),
                            createdAtMs = o.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePlaces(places: List<SavedPlace>) {
        val arr = JSONArray()
        places.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("latitude", p.latitude)
                    put("longitude", p.longitude)
                    put("altitude", p.altitude)
                    put("accuracy", p.accuracy.toDouble())
                    put("createdAtMs", p.createdAtMs)
                }
            )
        }
        writeAtomically(placesFile, arr.toString())
    }

    fun loadTracks(): List<GpxTrack> {
        val raw = readFileOrNull(tracksFile) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val ptsArr = o.getJSONArray("points")
                    val pts = buildList {
                        for (j in 0 until ptsArr.length()) {
                            val po = ptsArr.getJSONObject(j)
                            add(
                                GpxPoint(
                                    latitude = po.getDouble("lat"),
                                    longitude = po.getDouble("lon"),
                                    elevation = po.optDouble("ele", 35.0),
                                    timeMs = if (po.has("t") && !po.isNull("t")) po.getLong("t") else null
                                )
                            )
                        }
                    }
                    add(
                        GpxTrack(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            points = pts,
                            totalDistanceMeters = o.optDouble("totalDistanceMeters", 0.0),
                            durationMs = o.optLong("durationMs", 1_000L),
                            hasTimestamps = o.optBoolean("hasTimestamps", false),
                            createdAtMs = o.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveTracks(tracks: List<GpxTrack>) {
        val arr = JSONArray()
        tracks.forEach { t ->
            val ptsArr = JSONArray()
            t.points.forEach { pt ->
                ptsArr.put(
                    JSONObject().apply {
                        put("lat", pt.latitude)
                        put("lon", pt.longitude)
                        put("ele", pt.elevation)
                        if (pt.timeMs != null) put("t", pt.timeMs)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("points", ptsArr)
                    put("totalDistanceMeters", t.totalDistanceMeters)
                    put("durationMs", t.durationMs)
                    put("hasTimestamps", t.hasTimestamps)
                    put("createdAtMs", t.createdAtMs)
                }
            )
        }
        writeAtomically(tracksFile, arr.toString())
    }

    fun loadTargetPackages(): Set<String> {
        val raw = readFileOrNull(targetsFile) ?: return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val pkg = arr.optString(i, "")
                    if (pkg.isNotBlank()) add(pkg)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun saveTargetPackages(packages: Set<String>) {
        val arr = JSONArray()
        packages.sorted().forEach { arr.put(it) }
        writeAtomically(targetsFile, arr.toString())
    }

    private fun readFileOrNull(file: File): String? {
        return if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    private fun writeAtomically(file: File, content: String) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
