package io.github.lantercx.gpssimulator.engine

import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

data class SyntheticSatellite(
    val constellationType: Int, // Matches android.location.GnssStatus constants
    val svid: Int,
    val cn0DbHz: Float,
    val elevationDegrees: Float,
    val azimuthDegrees: Float,
    val usedInFix: Boolean,
    val hasEphemeris: Boolean = true,
    val hasAlmanac: Boolean = true,
    val carrierFrequencyHz: Float = 1_575_420_000f
)

object GnssDataSynthesizer {
    // Matches android.location.GnssStatus constants without requiring Android runtime in JVM unit tests
    const val CONSTELLATION_GPS = 1
    const val CONSTELLATION_GLONASS = 3
    const val CONSTELLATION_BEIDOU = 5
    const val CONSTELLATION_GALILEO = 6

    private val utcTimeFormatter = DateTimeFormatter.ofPattern("HHmmss.SS", Locale.US)
        .withZone(ZoneOffset.UTC)
    private val utcDateFormatter = DateTimeFormatter.ofPattern("ddMMyy", Locale.US)
        .withZone(ZoneOffset.UTC)

    /**
     * Generates a dynamic multi-constellation satellite set (12 visible, 8–10 used in fix)
     * whose CN0, elevation, and azimuth drift smoothly with time and location.
     */
    fun generateSatellites(snapshot: SimulationSnapshot, epochSeconds: Long): List<SyntheticSatellite> {
        val phase = (epochSeconds % 86400L) / 600.0
        val geoSeed = (snapshot.latitude * 13.7 + snapshot.longitude * 7.3)
        val specs = listOf(
            Triple(CONSTELLATION_GPS, 3, 1_575_420_000f),
            Triple(CONSTELLATION_GPS, 8, 1_575_420_000f),
            Triple(CONSTELLATION_GPS, 14, 1_575_420_000f),
            Triple(CONSTELLATION_GPS, 22, 1_575_420_000f),
            Triple(CONSTELLATION_BEIDOU, 6, 1_561_098_000f),
            Triple(CONSTELLATION_BEIDOU, 12, 1_561_098_000f),
            Triple(CONSTELLATION_BEIDOU, 24, 1_561_098_000f),
            Triple(CONSTELLATION_GLONASS, 4, 1_602_000_000f),
            Triple(CONSTELLATION_GLONASS, 17, 1_602_000_000f),
            Triple(CONSTELLATION_GALILEO, 5, 1_575_420_000f),
            Triple(CONSTELLATION_GALILEO, 19, 1_575_420_000f),
            Triple(CONSTELLATION_GPS, 28, 1_575_420_000f)
        )

        return specs.mapIndexed { idx, (constellation, svid, freqHz) ->
            val angle = phase * (0.4 + idx * 0.05) + geoSeed + idx * 0.52
            val elevation = (22.0 + 55.0 * abs(sin(angle))).toFloat().coerceIn(8f, 86f)
            val azimuth = (((idx * 31.0 + epochSeconds * 0.02 + abs(geoSeed)) % 360.0)).toFloat()
            val cn0 = (26.0 + 13.0 * abs(cos(angle * 1.3)) + (if (idx < 9) 2.5 else 0.0))
                .toFloat()
                .coerceIn(20.0f, 44.5f)
            val usedInFix = idx < 9 && elevation >= 15f
            SyntheticSatellite(
                constellationType = constellation,
                svid = svid,
                cn0DbHz = cn0,
                elevationDegrees = elevation,
                azimuthDegrees = azimuth,
                usedInFix = usedInFix,
                carrierFrequencyHz = freqHz
            )
        }
    }

    /**
     * Generates a consistent batch of NMEA-0183 sentences (GGA, RMC, GSA, GSV) with valid XOR checksums.
     */
    fun generateNmeaSentences(
        snapshot: SimulationSnapshot,
        satellites: List<SyntheticSatellite>
    ): List<String> {
        val instant = Instant.ofEpochMilli(
            if (snapshot.timeMs > 0L) snapshot.timeMs else System.currentTimeMillis()
        )
        val utcTime = utcTimeFormatter.format(instant)
        val utcDate = utcDateFormatter.format(instant)

        val latDm = formatLatitudeNmea(snapshot.latitude)
        val latHemi = if (snapshot.latitude >= 0.0) "N" else "S"
        val lonDm = formatLongitudeNmea(snapshot.longitude)
        val lonHemi = if (snapshot.longitude >= 0.0) "E" else "W"

        val usedSats = satellites.filter { it.usedInFix }
        val satCount = usedSats.size.coerceIn(4, 12)
        val hdop = (snapshot.accuracy / 4.5f).coerceIn(0.6f, 3.5f)
        val speedKnots = snapshot.speed * 1.943844f
        val altStr = String.format(Locale.US, "%.1f", snapshot.altitude)

        val ggaBody = String.format(
            Locale.US,
            "GPGGA,%s,%s,%s,%s,%s,1,%02d,%.1f,%s,M,0.0,M,,",
            utcTime, latDm, latHemi, lonDm, lonHemi, satCount, hdop, altStr
        )

        val rmcBody = String.format(
            Locale.US,
            "GPRMC,%s,A,%s,%s,%s,%s,%.2f,%.1f,%s,,,A",
            utcTime, latDm, latHemi, lonDm, lonHemi, speedKnots, snapshot.bearing, utcDate
        )

        val gsaPrns = (0 until 12).joinToString(",") { i ->
            val sat = usedSats.getOrNull(i)
            if (sat != null) String.format(Locale.US, "%02d", sat.svid) else ""
        }
        val pdop = (hdop * 1.35f).coerceIn(0.9f, 5.0f)
        val vdop = (hdop * 1.15f).coerceIn(0.8f, 4.5f)
        val gsaBody = String.format(
            Locale.US,
            "GPGSA,A,3,%s,%.1f,%.1f,%.1f",
            gsaPrns, pdop, hdop, vdop
        )

        val gpsSats = satellites.filter { it.constellationType == CONSTELLATION_GPS }.take(4)
        val gsvItems = gpsSats.joinToString(",") { sat ->
            String.format(
                Locale.US,
                "%02d,%02d,%03d,%02d",
                sat.svid,
                sat.elevationDegrees.toInt().coerceIn(0, 90),
                sat.azimuthDegrees.toInt().coerceIn(0, 359),
                sat.cn0DbHz.toInt().coerceIn(0, 99)
            )
        }
        val gsvBody = String.format(Locale.US, "GPGSV,1,1,%02d,%s", gpsSats.size, gsvItems)

        return listOf(
            wrapNmea(ggaBody),
            wrapNmea(rmcBody),
            wrapNmea(gsaBody),
            wrapNmea(gsvBody)
        )
    }

    fun wrapNmea(body: String): String {
        val checksum = computeXorChecksum(body)
        return String.format(Locale.US, "$%s*%02X\r\n", body, checksum)
    }

    fun computeXorChecksum(body: String): Int {
        var xor = 0
        for (ch in body) {
            xor = xor xor ch.code
        }
        return xor and 0xFF
    }

    fun verifyNmeaChecksum(sentence: String): Boolean {
        val trimmed = sentence.trim()
        if (!trimmed.startsWith("$")) return false
        val starIdx = trimmed.indexOf('*')
        if (starIdx <= 1 || starIdx + 2 >= trimmed.length) return false
        val body = trimmed.substring(1, starIdx)
        val expectedHex = trimmed.substring(starIdx + 1, starIdx + 3)
        val actualHex = String.format(Locale.US, "%02X", computeXorChecksum(body))
        return expectedHex.equals(actualHex, ignoreCase = true)
    }

    private fun formatLatitudeNmea(lat: Double): String {
        val absLat = abs(lat)
        val deg = floor(absLat).toInt()
        val min = (absLat - deg) * 60.0
        return String.format(Locale.US, "%02d%07.4f", deg, min)
    }

    private fun formatLongitudeNmea(lon: Double): String {
        val absLon = abs(lon)
        val deg = floor(absLon).toInt()
        val min = (absLon - deg) * 60.0
        return String.format(Locale.US, "%03d%07.4f", deg, min)
    }
}
