package io.github.lantercx.gpssimulator.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateValidatorTest {

    @Test
    fun validate_validCoordinates_succeeds() {
        val res = CoordinateValidator.validate("39.9042", "116.4074", "43.5", "5.0")
        assertTrue(res is ValidationResult.Valid)
        val coord = (res as ValidationResult.Valid).coordinate
        assertEquals(39.9042, coord.latitude, 1e-6)
        assertEquals(116.4074, coord.longitude, 1e-6)
        assertEquals(43.5, coord.altitude, 1e-6)
        assertEquals(5.0f, coord.accuracy, 1e-4f)
    }

    @Test
    fun validate_outOfRangeLatitudeOrLongitude_fails() {
        assertTrue(CoordinateValidator.validate("91.0", "116.4") is ValidationResult.Invalid)
        assertTrue(CoordinateValidator.validate("-90.1", "116.4") is ValidationResult.Invalid)
        assertTrue(CoordinateValidator.validate("39.9", "181.0") is ValidationResult.Invalid)
        assertTrue(CoordinateValidator.validate("39.9", "-180.5") is ValidationResult.Invalid)
    }

    @Test
    fun validate_invalidAltitudeOrAccuracy_fails() {
        assertTrue(CoordinateValidator.validate("39.9", "116.4", "-900", "5.0") is ValidationResult.Invalid)
        assertTrue(CoordinateValidator.validate("39.9", "116.4", "35.0", "0.2") is ValidationResult.Invalid)
        assertTrue(CoordinateValidator.validate("abc", "116.4") is ValidationResult.Invalid)
    }

    @Test
    fun parsePastedCoordinates_supportsMultipleFormats() {
        val r1 = CoordinateValidator.parsePastedCoordinates("31.2304, 121.4737")
        assertTrue(r1 is ValidationResult.Valid)
        assertEquals(31.2304, (r1 as ValidationResult.Valid).coordinate.latitude, 1e-6)
        assertEquals(121.4737, r1.coordinate.longitude, 1e-6)

        val r2 = CoordinateValidator.parsePastedCoordinates("lat: 22.5431 lon: 114.0579 alt: 28.5")
        assertTrue(r2 is ValidationResult.Valid)
        assertEquals(28.5, (r2 as ValidationResult.Valid).coordinate.altitude, 1e-6)

        assertTrue(CoordinateValidator.parsePastedCoordinates("invalid text") is ValidationResult.Invalid)
    }
}
