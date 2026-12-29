package io.github.lantercx.gpssimulator.engine

import io.github.lantercx.gpssimulator.model.GeoCoordinate

sealed class ValidationResult {
    data class Valid(val coordinate: GeoCoordinate) : ValidationResult()
    data class Invalid(val reason: String) : ValidationResult()
}

object CoordinateValidator {
    const val MIN_ALTITUDE_M = -500.0
    const val MAX_ALTITUDE_M = 20_000.0
    const val MIN_ACCURACY_M = 1.0f
    const val MAX_ACCURACY_M = 500.0f

    fun validate(
        latText: String,
        lonText: String,
        altText: String = "35.0",
        accText: String = "5.0"
    ): ValidationResult {
        val lat = latText.trim().toDoubleOrNull()
            ?: return ValidationResult.Invalid("纬度格式无效，请输入 -90 到 90 之间的数字")
        val lon = lonText.trim().toDoubleOrNull()
            ?: return ValidationResult.Invalid("经度格式无效，请输入 -180 到 180 之间的数字")
        val alt = if (altText.isBlank()) 35.0 else altText.trim().toDoubleOrNull()
            ?: return ValidationResult.Invalid("海拔格式无效")
        val acc = if (accText.isBlank()) 5.0f else accText.trim().toFloatOrNull()
            ?: return ValidationResult.Invalid("精度格式无效")

        if (lat.isNaN() || lat.isInfinite() || lat < -90.0 || lat > 90.0) {
            return ValidationResult.Invalid("纬度超出范围（-90° ~ 90°）")
        }
        if (lon.isNaN() || lon.isInfinite() || lon < -180.0 || lon > 180.0) {
            return ValidationResult.Invalid("经度超出范围（-180° ~ 180°）")
        }
        if (alt.isNaN() || alt.isInfinite() || alt < MIN_ALTITUDE_M || alt > MAX_ALTITUDE_M) {
            return ValidationResult.Invalid("海拔超出合理范围（-500m ~ 20000m）")
        }
        if (acc.isNaN() || acc.isInfinite() || acc < MIN_ACCURACY_M || acc > MAX_ACCURACY_M) {
            return ValidationResult.Invalid("精度超出合理范围（1m ~ 500m）")
        }

        return ValidationResult.Valid(GeoCoordinate(lat, lon, alt, acc))
    }

    /**
     * Parses pasted coordinate text such as:
     * - "39.9042, 116.4074"
     * - "39.9042 116.4074"
     * - "39.9042,116.4074,45.0"
     * - "lat: 39.9042, lon: 116.4074"
     */
    fun parsePastedCoordinates(input: String): ValidationResult {
        val cleaned = input.trim()
        if (cleaned.isEmpty()) {
            return ValidationResult.Invalid("粘贴内容为空")
        }
        val numberRegex = Regex("""[-+]?\d+(?:\.\d+)?""")
        val numbers = numberRegex.findAll(cleaned).mapNotNull { it.value.toDoubleOrNull() }.toList()
        if (numbers.size < 2) {
            return ValidationResult.Invalid("无法识别经纬度，请使用“纬度, 经度”格式")
        }
        val lat = numbers[0]
        val lon = numbers[1]
        val alt = if (numbers.size >= 3) numbers[2] else 35.0
        return validate(lat.toString(), lon.toString(), alt.toString(), "5.0")
    }
}
