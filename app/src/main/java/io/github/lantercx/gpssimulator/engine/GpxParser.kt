package io.github.lantercx.gpssimulator.engine

import io.github.lantercx.gpssimulator.model.GpxPoint
import io.github.lantercx.gpssimulator.model.GpxTrack
import org.xml.sax.InputSource
import java.io.InputStream
import java.io.StringReader
import java.time.Instant
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object GpxParser {
    const val DEFAULT_SPEED_MPS = 5.0 // 18 km/h fallback when GPX has no timestamps
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun parse(xmlContent: String, fallbackName: String = "导入轨迹"): GpxTrack {
        require(xmlContent.isNotBlank()) { "GPX 文件内容为空" }
        return parseInputSource(InputSource(StringReader(xmlContent)), fallbackName)
    }

    fun parse(inputStream: InputStream, fallbackName: String = "导入轨迹"): GpxTrack {
        return parseInputSource(InputSource(inputStream), fallbackName)
    }

    private fun parseInputSource(source: InputSource, fallbackName: String): GpxTrack {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = try {
            factory.newDocumentBuilder().parse(source)
        } catch (e: Exception) {
            throw IllegalArgumentException("GPX XML 格式错误: ${e.message}", e)
        }

        val root = doc.documentElement
            ?: throw IllegalArgumentException("GPX 缺少根节点")
        if (!root.tagName.endsWith("gpx", ignoreCase = true)) {
            throw IllegalArgumentException("无效的 GPX 根节点: ${root.tagName}")
        }

        val trackName = extractTrackName(doc) ?: fallbackName
        val trkPoints = extractPointsByTag(doc, "trkpt")
        val rtePoints = if (trkPoints.isEmpty()) extractPointsByTag(doc, "rtept") else emptyList()
        val wptPoints = if (trkPoints.isEmpty() && rtePoints.isEmpty()) {
            extractPointsByTag(doc, "wpt")
        } else {
            emptyList()
        }

        val points = when {
            trkPoints.isNotEmpty() -> trkPoints
            rtePoints.isNotEmpty() -> rtePoints
            else -> wptPoints
        }

        if (points.size < 2) {
            throw IllegalArgumentException("GPX 有效轨迹点不足（至少需要 2 个坐标点）")
        }

        val totalDistance = computeTotalDistance(points)
        val hasValidTimestamps = hasMonotonicTimestamps(points)
        val durationMs = if (hasValidTimestamps) {
            (points.last().timeMs!! - points.first().timeMs!!).coerceAtLeast(1_000L)
        } else {
            ((totalDistance / DEFAULT_SPEED_MPS) * 1000.0).toLong().coerceAtLeast(2_000L)
        }

        return GpxTrack(
            id = UUID.randomUUID().toString(),
            name = trackName,
            points = points,
            totalDistanceMeters = totalDistance,
            durationMs = durationMs,
            hasTimestamps = hasValidTimestamps
        )
    }

    private fun extractTrackName(doc: org.w3c.dom.Document): String? {
        val candidates = listOf("trk", "rte", "metadata")
        for (parentTag in candidates) {
            val parents = doc.getElementsByTagName(parentTag)
            for (i in 0 until parents.length) {
                val children = parents.item(i).childNodes
                for (j in 0 until children.length) {
                    val child = children.item(j)
                    if (child.nodeName.equals("name", ignoreCase = true)) {
                        val text = child.textContent?.trim()
                        if (!text.isNullOrEmpty()) return text
                    }
                }
            }
        }
        return null
    }

    private fun extractPointsByTag(doc: org.w3c.dom.Document, tagName: String): List<GpxPoint> {
        val nodeList = doc.getElementsByTagName(tagName)
        val result = mutableListOf<GpxPoint>()
        for (i in 0 until nodeList.length) {
            val node = nodeList.item(i)
            val attrs = node.attributes ?: continue
            val lat = attrs.getNamedItem("lat")?.nodeValue?.trim()?.toDoubleOrNull() ?: continue
            val lon = attrs.getNamedItem("lon")?.nodeValue?.trim()?.toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

            var ele = 35.0
            var timeMs: Long? = null
            val children = node.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                when (child.nodeName.lowercase()) {
                    "ele" -> child.textContent?.trim()?.toDoubleOrNull()?.let { ele = it }
                    "time" -> child.textContent?.trim()?.let { timeMs = parseIsoTime(it) }
                    // Ignore vendor <extensions> and unknown tags
                }
            }
            result.add(GpxPoint(lat, lon, ele, timeMs))
        }
        return result
    }

    private fun parseIsoTime(raw: String): Long? {
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    private fun hasMonotonicTimestamps(points: List<GpxPoint>): Boolean {
        if (points.any { it.timeMs == null }) return false
        val first = points.first().timeMs!!
        val last = points.last().timeMs!!
        if (last <= first) return false
        for (i in 1 until points.size) {
            if (points[i].timeMs!! < points[i - 1].timeMs!!) return false
        }
        return true
    }

    fun computeTotalDistance(points: List<GpxPoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += haversineMeters(
                points[i - 1].latitude, points[i - 1].longitude,
                points[i].latitude, points[i].longitude
            )
        }
        return total
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2.0).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLon / 2.0).pow(2)
        return 2.0 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(rLat2)
        val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return ((deg + 360.0) % 360.0).toFloat()
    }

    fun createSampleGpxXml(): String {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="GPS Simulator">
              <trk>
                <name>示例轨迹 · 北京奥森公园慢跑</name>
                <trkseg>
                  <trkpt lat="40.015200" lon="116.389500"><ele>46.0</ele><time>2026-01-01T08:00:00Z</time></trkpt>
                  <trkpt lat="40.016100" lon="116.390800"><ele>46.5</ele><time>2026-01-01T08:00:35Z</time></trkpt>
                  <trkpt lat="40.017250" lon="116.391900"><ele>47.2</ele><time>2026-01-01T08:01:15Z</time></trkpt>
                  <trkpt lat="40.018400" lon="116.391600"><ele>48.0</ele><time>2026-01-01T08:01:55Z</time></trkpt>
                  <trkpt lat="40.019100" lon="116.390100"><ele>47.5</ele><time>2026-01-01T08:02:35Z</time></trkpt>
                  <trkpt lat="40.018500" lon="116.388600"><ele>46.8</ele><time>2026-01-01T08:03:15Z</time></trkpt>
                  <trkpt lat="40.017100" lon="116.388200"><ele>46.2</ele><time>2026-01-01T08:03:55Z</time></trkpt>
                  <trkpt lat="40.015600" lon="116.388900"><ele>46.0</ele><time>2026-01-01T08:04:35Z</time></trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()
    }
}
