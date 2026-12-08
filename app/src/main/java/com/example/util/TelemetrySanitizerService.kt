package com.example.util

import com.example.data.model.Position
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object TelemetrySanitizerService {

    const val METERS_PER_MILE = 1609.344
    const val KNOTS_TO_KMH = 1.852
    const val KNOTS_TO_MPH = 1.15077945
    const val KMH_TO_MPH = 0.621371192
    const val DEFAULT_MAX_ACCURACY_METERS = 100.0
    const val DEFAULT_STATIC_DRIFT_SPEED_KMH = 0.8
    const val DEFAULT_MIN_DRIFT_DISTANCE_METERS = 3.5

    // ==========================================
    // 1. UNIT NORMALIZATION LAYER
    // ==========================================

    fun metersToKilometers(meters: Double): Double {
        return meters / 1000.0
    }

    fun metersToMiles(meters: Double): Double {
        return meters / METERS_PER_MILE
    }

    fun formatDistance(meters: Double, isMetric: Boolean = true): String {
        return if (isMetric) {
            String.format(Locale.US, "%.2f km", metersToKilometers(meters))
        } else {
            String.format(Locale.US, "%.2f mi", metersToMiles(meters))
        }
    }

    fun formatDistanceKm(km: Double, isMetric: Boolean = true): String {
        return if (isMetric) {
            String.format(Locale.US, "%.2f km", km)
        } else {
            String.format(Locale.US, "%.2f mi", km * KMH_TO_MPH)
        }
    }

    fun knotsToKmh(knots: Double): Double {
        return knots * KNOTS_TO_KMH
    }

    fun knotsToMph(knots: Double): Double {
        return knots * KNOTS_TO_MPH
    }

    fun kmhToMph(kmh: Double): Double {
        return kmh * KMH_TO_MPH
    }

    fun formatSpeedFromKnots(knots: Double, isMetric: Boolean = true): String {
        return if (isMetric) {
            String.format(Locale.US, "%.1f km/h", knotsToKmh(knots))
        } else {
            String.format(Locale.US, "%.1f mph", knotsToMph(knots))
        }
    }

    fun formatSpeedFromKmh(kmh: Double, isMetric: Boolean = true): String {
        return if (isMetric) {
            String.format(Locale.US, "%.1f km/h", kmh)
        } else {
            String.format(Locale.US, "%.1f mph", kmhToMph(kmh))
        }
    }

    fun formatDurationHms(durationMs: Long): String {
        val totalSeconds = durationMs / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    fun formatDurationCompact(durationMs: Long): String {
        val totalSeconds = durationMs / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
    }

    // ==========================================
    // 2. ROUTE DRIFT SCRUBBING & INTERPOLATION
    // ==========================================

    const val DEFAULT_MAX_ROUTE_POINTS = 500

    data class RouteMetrics(
        val cumulativeDistanceKm: DoubleArray = DoubleArray(0),
        val totalDistanceKm: Double = 0.0,
        val maxSpeedKmh: Double = 0.0,
        val avgSpeedKmh: Double = 0.0,
        val stopCount: Int = 0,
        val highSpeedCount: Int = 0
    )

    fun computeRouteMetrics(positions: List<Position>): RouteMetrics {
        if (positions.isEmpty()) return RouteMetrics()
        val prefix = DoubleArray(positions.size)
        var maxSpeed = 0.0
        var speedSum = 0.0
        var stops = 0
        var highSpeed = 0

        for (i in positions.indices) {
            val p = positions[i]
            val spd = p.speedKmh
            if (spd > maxSpeed) maxSpeed = spd
            speedSum += spd
            if (spd < 2.5) stops++
            if (spd > 80.0) highSpeed++

            if (i > 0) {
                val prev = positions[i - 1]
                prefix[i] = prefix[i - 1] + (GeofenceUtils.calculateDistanceMeters(
                    prev.latitude, prev.longitude, p.latitude, p.longitude
                ) / 1000.0)
            }
        }

        return RouteMetrics(
            cumulativeDistanceKm = prefix,
            totalDistanceKm = prefix.lastOrNull() ?: 0.0,
            maxSpeedKmh = maxSpeed,
            avgSpeedKmh = speedSum / positions.size,
            stopCount = stops,
            highSpeedCount = highSpeed
        )
    }

    fun sanitizeRoute(
        positions: List<Position>,
        maxAccuracyMeters: Double = 1000.0,
        minDriftDistanceMeters: Double = DEFAULT_MIN_DRIFT_DISTANCE_METERS,
        driftSpeedThresholdKmh: Double = DEFAULT_STATIC_DRIFT_SPEED_KMH,
        maxPoints: Int = DEFAULT_MAX_ROUTE_POINTS
    ): List<Position> {
        if (positions.isEmpty()) return emptyList()

        // 1. Keep geometrically valid non-zero coordinates
        val geoValid = positions.filter { p ->
            !p.latitude.isNaN() && !p.longitude.isNaN() &&
            p.latitude != 0.0 && p.longitude != 0.0 &&
            p.latitude in -90.0..90.0 &&
            p.longitude in -180.0..180.0
        }
        if (geoValid.isEmpty()) return emptyList()

        // Prefer fixes marked valid with acceptable accuracy; fall back to all geo-valid coordinates if needed
        val strictFixes = geoValid.filter { p ->
            p.valid && (p.accuracy <= 0.0 || p.accuracy <= maxAccuracyMeters)
        }
        val candidateFixes = (if (strictFixes.isNotEmpty()) strictFixes else geoValid)
            .sortedWith(
                compareBy<Position>(
                    { parseUtcIso8601(it.fixTime ?: it.deviceTime)?.time ?: Long.MAX_VALUE },
                    { it.id }
                )
            )

        if (candidateFixes.size <= 2) return candidateFixes

        // 2. Remove static GPS drift while stationary (speed ~ 0 and distance jitter < threshold)
        val sanitized = ArrayList<Position>(minOf(candidateFixes.size, maxPoints + 32))
        sanitized.add(candidateFixes.first())

        for (i in 1 until candidateFixes.size) {
            val curr = candidateFixes[i]
            val prev = sanitized.last()
            val dist = GeofenceUtils.calculateDistanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            val speedKmh = curr.speedKmh

            // Check if device is stationary and jittering around same coordinate
            val isStaticDrift = (speedKmh <= driftSpeedThresholdKmh && dist < minDriftDistanceMeters)

            // Keep if moving, or if significant position change, or if it's the last point
            if (!isStaticDrift || i == candidateFixes.lastIndex) {
                sanitized.add(curr)
            }
        }

        // 3. Downsample large trails using shape-preserving Douglas-Peucker so Maps never chokes on 10k+ points
        return if (maxPoints > 2 && sanitized.size > maxPoints) {
            simplifyRouteDouglasPeucker(sanitized, maxPoints)
        } else {
            sanitized
        }
    }

    /**
     * Iterative Ramer-Douglas-Peucker simplification that caps rendered/playback coordinates while
     * preserving route shape, start/end points, and stationary stop transitions.
     */
    fun simplifyRouteDouglasPeucker(points: List<Position>, maxPoints: Int): List<Position> {
        if (points.size <= maxPoints || maxPoints < 3) return points

        var epsilonMeters = 6.0
        var simplified = douglasPeuckerPass(points, epsilonMeters)
        var attempts = 0
        while (simplified.size > maxPoints && attempts < 8) {
            epsilonMeters *= 1.8
            simplified = douglasPeuckerPass(points, epsilonMeters)
            attempts++
        }

        if (simplified.size <= maxPoints) return simplified

        // Uniform stride fallback if route is genuinely massive across hundreds of km
        val result = ArrayList<Position>(maxPoints)
        val step = (simplified.size - 1).toDouble() / (maxPoints - 1).toDouble()
        for (i in 0 until maxPoints - 1) {
            result.add(simplified[(i * step).toInt()])
        }
        result.add(simplified.last())
        return result
    }

    private fun douglasPeuckerPass(points: List<Position>, epsilonMeters: Double): List<Position> {
        val n = points.size
        if (n <= 2) return points

        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true

        // Preserve stop entry/exit transitions for accurate stop markers
        for (i in 1 until n - 1) {
            val prevStopped = points[i - 1].speedKmh < 2.0
            val currStopped = points[i].speedKmh < 2.0
            if (prevStopped != currStopped) {
                keep[i] = true
            }
        }

        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, n - 1))

        while (stack.isNotEmpty()) {
            val range = stack.removeLast()
            val start = range[0]
            val end = range[1]
            if (end - start <= 1) continue

            val a = points[start]
            val b = points[end]
            var maxDist = -1.0
            var maxIdx = start

            for (i in start + 1 until end) {
                val d = perpendicularDistanceMeters(points[i], a, b)
                if (d > maxDist) {
                    maxDist = d
                    maxIdx = i
                }
            }

            if (maxDist > epsilonMeters) {
                keep[maxIdx] = true
                stack.addLast(intArrayOf(start, maxIdx))
                stack.addLast(intArrayOf(maxIdx, end))
            }
        }

        val out = ArrayList<Position>(n / 2)
        for (i in 0 until n) {
            if (keep[i]) out.add(points[i])
        }
        return out
    }

    private fun perpendicularDistanceMeters(p: Position, start: Position, end: Position): Double {
        val avgLatRad = Math.toRadians((start.latitude + end.latitude) * 0.5)
        val metersPerDegLat = 111_132.0
        val metersPerDegLng = 111_320.0 * cos(avgLatRad)

        val ax = 0.0
        val ay = 0.0
        val bx = (end.longitude - start.longitude) * metersPerDegLng
        val by = (end.latitude - start.latitude) * metersPerDegLat
        val px = (p.longitude - start.longitude) * metersPerDegLng
        val py = (p.latitude - start.latitude) * metersPerDegLat

        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6) {
            return sqrt(px * px + py * py)
        }
        val t = ((px * dx + py * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = t * dx
        val projY = t * dy
        val distX = px - projX
        val distY = py - projY
        return sqrt(distX * distX + distY * distY)
    }

    // ==========================================
    // 3. TIMEZONE & ISO 8601 FORMATTING
    // ==========================================

    private const val ISO_8601_PATTERN = "yyyy-MM-dd'T'HH:mm:ss'Z'"
    private const val DISPLAY_DATETIME_PATTERN = "yyyy-MM-dd HH:mm"
    private const val DISPLAY_TIME_PATTERN = "HH:mm:ss"
    private const val DISPLAY_DATE_PATTERN = "yyyy-MM-dd"

    fun getUtcIso8601Formatter(): java.text.SimpleDateFormat {
        val format = java.text.SimpleDateFormat(ISO_8601_PATTERN, Locale.US)
        format.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return format
    }

    fun formatToUtcIso8601(date: java.util.Date): String {
        return getUtcIso8601Formatter().format(date)
    }

    fun parseUtcIso8601(isoString: String?): java.util.Date? {
        if (isoString.isNullOrBlank()) return null
        val clean = isoString.trim()

        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm",
            "yyyy-MM-dd HH:mm:ss.SSS",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm"
        )

        for (p in patterns) {
            try {
                val sdf = java.text.SimpleDateFormat(p, Locale.US)
                if (p.contains("Z") || p.contains("XXX")) {
                    sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
                }
                val parsed = sdf.parse(clean)
                if (parsed != null) return parsed
            } catch (_: Exception) {
                // Try next pattern
            }
        }
        return null
    }

    fun formatIsoToLocalDisplay(
        isoString: String?,
        pattern: String = DISPLAY_DATETIME_PATTERN,
        targetTimeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
    ): String {
        if (isoString.isNullOrBlank()) return "N/A"
        val date = parseUtcIso8601(isoString)
        if (date != null) {
            val localFormat = java.text.SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = targetTimeZone
            }
            return localFormat.format(date)
        }

        // Fallback string manipulation to ensure seconds, milliseconds, and offsets like .000+00:00 are removed
        return try {
            var str = isoString.replace('T', ' ').trim()
            val plusIdx = str.indexOf('+')
            if (plusIdx > 0) str = str.substring(0, plusIdx).trim()
            if (str.endsWith("Z", ignoreCase = true)) str = str.substring(0, str.length - 1).trim()
            val dotIdx = str.indexOf('.')
            if (dotIdx > 0) str = str.substring(0, dotIdx).trim()
            if (str.length >= 16 && str.contains("-") && str.contains(":")) {
                str.substring(0, 16)
            } else {
                str
            }
        } catch (_: Exception) {
            isoString
        }
    }

    fun formatIsoToLocalTime(
        isoString: String?,
        targetTimeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
    ): String {
        return formatIsoToLocalDisplay(isoString, DISPLAY_TIME_PATTERN, targetTimeZone)
    }

    fun formatIsoToLocalDate(
        isoString: String?,
        targetTimeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
    ): String {
        return formatIsoToLocalDisplay(isoString, DISPLAY_DATE_PATTERN, targetTimeZone)
    }

    // ==========================================
    // 4. TIMEFRAME RANGE CALCULATION
    // ==========================================

    fun computeRange(timeframe: String): Pair<String, String> {
        val toTime = java.util.Date()
        val fromTime = when (timeframe) {
            "Today" -> {
                java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, 0)
                    set(java.util.Calendar.MINUTE, 0)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }.time
            }
            "Weekly" -> java.util.Date(toTime.time - 7L * 24 * 3600 * 1000L)
            "Monthly" -> java.util.Date(toTime.time - 30L * 24 * 3600 * 1000L)
            "Past 3h" -> java.util.Date(toTime.time - 3L * 3600 * 1000L)
            "Past 12h" -> java.util.Date(toTime.time - 12L * 3600 * 1000L)
            "Past 24h" -> java.util.Date(toTime.time - 24L * 3600 * 1000L)
            "Past 72h" -> java.util.Date(toTime.time - 72L * 3600 * 1000L)
            else -> java.util.Date(toTime.time - 24L * 3600 * 1000L)
        }
        return Pair(formatToUtcIso8601(fromTime), formatToUtcIso8601(toTime))
    }

    fun isValidCustomRange(startMillis: Long, endMillis: Long): Boolean {
        return endMillis > startMillis
    }

    fun computeCustomRange(startDate: java.util.Date, endDate: java.util.Date): Pair<String, String> {
        val (safeStart, safeEnd) = if (startDate.time <= endDate.time) {
            startDate to endDate
        } else {
            endDate to startDate
        }
        return Pair(formatToUtcIso8601(safeStart), formatToUtcIso8601(safeEnd))
    }

    fun formatCustomRangeLabel(startMillis: Long, endMillis: Long): String {
        val (safeStart, safeEnd) = if (startMillis <= endMillis) startMillis to endMillis else endMillis to startMillis
        val dateTimeFmt = java.text.SimpleDateFormat("MMM dd, HH:mm", Locale.US)
        val sameDayDateFmt = java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
        val startDate = java.util.Date(safeStart)
        val endDate = java.util.Date(safeEnd)
        return if (sameDayDateFmt.format(startDate) == sameDayDateFmt.format(endDate)) {
            val timeFmt = java.text.SimpleDateFormat("HH:mm", Locale.US)
            "${dateTimeFmt.format(startDate)} - ${timeFmt.format(endDate)}"
        } else {
            "${dateTimeFmt.format(startDate)} - ${dateTimeFmt.format(endDate)}"
        }
    }
}
