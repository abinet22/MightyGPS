package com.example

import com.example.data.model.DailySummary
import com.example.data.model.Event
import com.example.data.model.PeriodType
import com.example.data.model.Position
import com.example.util.ReportReconciliationManager
import com.example.util.TelemetrySanitizerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.TimeZone

class TelemetryAndReconciliationTest {

    // =========================================================================
    // 1. RECONCILIATION & MATHEMATICAL CONSISTENCY (0.01% TOLERANCE)
    // =========================================================================

    @Test
    fun dailySums_matchWeeklyAndMonthlyTotals_withinTolerance() {
        // Create 7 daily summaries for a week
        val dailySummaries = listOf(
            DailySummary("2026-08-21", 1L, "Truck 01", 125_450.0, 3_600_000L * 2, 1_800_000L, 0L, 45.0, 33.87, 11.5, 9_000_000L),
            DailySummary("2026-08-22", 1L, "Truck 01", 89_200.0, 3_600_000L * 1, 900_000L, 0L, 42.0, 48.16, 8.2, 4_500_000L),
            DailySummary("2026-08-23", 1L, "Truck 01", 210_000.0, 3_600_000L * 3, 3_600_000L, 0L, 50.0, 37.80, 19.3, 14_400_000L),
            DailySummary("2026-08-24", 1L, "Truck 01", 45_000.0, 1_800_000L, 600_000L, 0L, 38.0, 48.60, 4.1, 2_400_000L),
            DailySummary("2026-08-25", 1L, "Truck 01", 175_300.0, 3_600_000L * 2, 1_200_000L, 0L, 48.0, 47.33, 16.1, 8_400_000L),
            DailySummary("2026-08-26", 1L, "Truck 01", 130_000.0, 3_600_000L * 2, 1_800_000L, 0L, 44.0, 35.10, 12.0, 9_000_000L),
            DailySummary("2026-08-27", 1L, "Truck 01", 95_500.0, 3_600_000L * 1, 900_000L, 0L, 40.0, 51.57, 8.8, 4_500_000L)
        )

        val weeklyReport = ReportReconciliationManager.reconcilePeriodReport(
            periodType = PeriodType.WEEKLY,
            dailySummaries = dailySummaries,
            deviceId = 1L,
            deviceName = "Truck 01",
            fromUtc = "2026-08-21T00:00:00Z",
            toUtc = "2026-08-27T23:59:59Z"
        )

        val manualSumDistance = dailySummaries.sumOf { it.totalDistanceMeters }
        val manualSumMovingMs = dailySummaries.sumOf { it.movingDurationMs }
        val manualSumIdleMs = dailySummaries.sumOf { it.idleDurationMs }
        val manualSumFuel = dailySummaries.sumOf { it.spentFuelLiters }
        val manualSumEngineHours = dailySummaries.sumOf { it.engineHoursMs }
        val manualMaxSpeed = dailySummaries.maxOf { it.maxSpeedKnots }

        // Verify 0.01% (0.0001) tolerance
        assertEquals(manualSumDistance, weeklyReport.totalDistanceMeters, manualSumDistance * 0.0001)
        assertEquals(manualSumMovingMs, weeklyReport.totalMovingDurationMs)
        assertEquals(manualSumIdleMs, weeklyReport.totalIdleDurationMs)
        assertEquals(manualSumFuel, weeklyReport.totalFuelLiters, manualSumFuel * 0.0001)
        assertEquals(manualSumEngineHours, weeklyReport.totalEngineHoursMs)
        assertEquals(manualMaxSpeed, weeklyReport.maxSpeedKnots, 0.001)
    }

    @Test
    fun weightedAverageSpeed_calculatesAccurately_usingTotalMovingDuration() {
        // Day 1: 100 km in 1 hour = 100 km/h
        // Day 2: 100 km in 2 hours = 50 km/h
        // Naive average of daily speeds = (100 + 50) / 2 = 75 km/h (INCORRECT)
        // Weighted average = (100 + 100) / (1 + 2) = 200 km / 3 h = 66.67 km/h (CORRECT)
        val dailySummaries = listOf(
            DailySummary(
                date = "2026-08-01",
                totalDistanceMeters = 100_000.0,
                movingDurationMs = 3_600_000L, // 1 hour
                maxSpeedKnots = 60.0
            ),
            DailySummary(
                date = "2026-08-02",
                totalDistanceMeters = 100_000.0,
                movingDurationMs = 7_200_000L, // 2 hours
                maxSpeedKnots = 40.0
            )
        )

        val report = ReportReconciliationManager.reconcilePeriodReport(
            periodType = PeriodType.CUSTOM,
            dailySummaries = dailySummaries,
            deviceId = 1L,
            deviceName = "Test Vehicle",
            fromUtc = "2026-08-01T00:00:00Z",
            toUtc = "2026-08-02T23:59:59Z"
        )

        val expectedWeightedAvgKmh = 200.0 / 3.0 // 66.6666...
        val actualWeightedAvgKmh = report.weightedAverageSpeedKmh

        assertEquals(expectedWeightedAvgKmh, actualWeightedAvgKmh, 0.01)
    }

    // =========================================================================
    // 2. UNIT NORMALIZATION LAYER
    // =========================================================================

    @Test
    fun unitNormalization_convertsMetricsAccurately() {
        // Distance
        val meters = 15_430.0
        val km = TelemetrySanitizerService.metersToKilometers(meters)
        val miles = TelemetrySanitizerService.metersToMiles(meters)

        assertEquals(15.43, km, 0.001)
        assertEquals(9.5877, miles, 0.01)
        assertEquals("15.43 km", TelemetrySanitizerService.formatDistance(meters, isMetric = true))
        assertEquals("9.59 mi", TelemetrySanitizerService.formatDistance(meters, isMetric = false))

        // Speed
        val knots = 30.0
        val kmh = TelemetrySanitizerService.knotsToKmh(knots)
        val mph = TelemetrySanitizerService.knotsToMph(knots)

        assertEquals(55.56, kmh, 0.01)
        assertEquals(34.523, mph, 0.01)
        assertEquals("55.6 km/h", TelemetrySanitizerService.formatSpeedFromKnots(knots, isMetric = true))
        assertEquals("34.5 mph", TelemetrySanitizerService.formatSpeedFromKnots(knots, isMetric = false))

        // Duration
        val durationMs = 3_723_000L // 1h 2m 3s
        assertEquals("01:02:03", TelemetrySanitizerService.formatDurationHms(durationMs))
        assertEquals("1h 2m", TelemetrySanitizerService.formatDurationCompact(durationMs))
    }

    // =========================================================================
    // 3. ROUTE INTERPOLATION & STATIC DRIFT SCRUBBING
    // =========================================================================

    @Test
    fun telemetrySanitizer_filtersStaticDriftAndInvalidCoordinates() {
        val rawPositions = listOf(
            Position(id = 1, latitude = 37.7749, longitude = -122.4194, speed = 0.0, valid = true, accuracy = 5.0),
            Position(id = 2, latitude = 37.774901, longitude = -122.419402, speed = 0.1, valid = true, accuracy = 5.0), // static jitter (<1m)
            Position(id = 3, latitude = 37.774902, longitude = -122.419401, speed = 0.2, valid = true, accuracy = 5.0), // static jitter (<1m)
            Position(id = 4, latitude = 0.0, longitude = 0.0, speed = 0.0, valid = false), // corrupt 0,0
            Position(id = 5, latitude = 37.7800, longitude = -122.4100, speed = 25.0, valid = true, accuracy = 5.0), // real move
            Position(id = 6, latitude = 37.7850, longitude = -122.4000, speed = 30.0, valid = true, accuracy = 5.0), // real move
            Position(id = 7, latitude = 37.785001, longitude = -122.400001, speed = 0.0, valid = true, accuracy = 5.0) // final stop
        )

        val sanitized = TelemetrySanitizerService.sanitizeRoute(rawPositions)

        // Invalid 0,0 position should be excluded
        assertFalse(sanitized.any { it.latitude == 0.0 && it.longitude == 0.0 })
        // Static jitter points 2 and 3 should be scrubbed
        assertEquals(4, sanitized.size) // Point 1 (start), Point 5, Point 6, Point 7 (end)
    }

    @Test
    fun telemetrySanitizer_sortsChronologicallyAndPreservesGeoValidFallback() {
        val outOfOrderFallback = listOf(
            Position(id = 3, latitude = 9.0300, longitude = 38.7600, speed = 20.0, valid = false, fixTime = "2026-11-26T10:02:00Z"),
            Position(id = 1, latitude = 9.0100, longitude = 38.7400, speed = 15.0, valid = false, fixTime = "2026-11-26T10:00:00Z"),
            Position(id = 2, latitude = 9.0200, longitude = 38.7500, speed = 18.0, valid = false, fixTime = "2026-11-26T10:01:00Z"),
            Position(id = 4, latitude = 0.0, longitude = 0.0, speed = 0.0, valid = false, fixTime = "2026-11-26T10:03:00Z")
        )

        val sanitized = TelemetrySanitizerService.sanitizeRoute(outOfOrderFallback)

        assertEquals(listOf(1L, 2L, 3L), sanitized.map { it.id })
    }

    // =========================================================================
    // 4. ADVANCED TELEMATICS REPORT GENERATORS
    // =========================================================================

    @Test
    fun speedingViolationReport_detectsBreachesCorrectly() {
        val positions = listOf(
            Position(id = 1, latitude = 37.7749, longitude = -122.4194, speed = 30.0, valid = true, deviceTime = "2026-08-27T10:00:00Z"), // 55.56 km/h
            Position(id = 2, latitude = 37.7760, longitude = -122.4180, speed = 50.0, valid = true, deviceTime = "2026-08-27T10:01:00Z"), // 92.6 km/h -> OVERSPEED
            Position(id = 3, latitude = 37.7770, longitude = -122.4170, speed = 55.0, valid = true, deviceTime = "2026-08-27T10:02:00Z"), // 101.86 km/h -> OVERSPEED
            Position(id = 4, latitude = 37.7780, longitude = -122.4160, speed = 35.0, valid = true, deviceTime = "2026-08-27T10:03:00Z")  // 64.82 km/h -> NORMAL
        )

        val report = ReportReconciliationManager.generateSpeedingViolationReport(
            positions = positions,
            speedLimitKmh = 80.0,
            deviceId = 1L,
            deviceName = "Express Cargo"
        )

        assertEquals(1, report.violationCount)
        assertTrue(report.topRecordedSpeedKmh > 100.0)
        assertEquals(1, report.violations.size)
        assertEquals(101.86, report.violations[0].topSpeedKmh, 0.5)
    }

    @Test
    fun geofenceAnalyticsReport_calculatesDwellDurationAccurately() {
        val events = listOf(
            Event(id = 1, type = "geofenceEnter", eventTime = "2026-08-27T08:00:00Z", deviceId = 1L, geofenceId = 10L),
            Event(id = 2, type = "geofenceExit", eventTime = "2026-08-27T09:30:00Z", deviceId = 1L, geofenceId = 10L), // 1.5 hours = 5,400,000 ms
            Event(id = 3, type = "geofenceEnter", eventTime = "2026-08-27T14:00:00Z", deviceId = 1L, geofenceId = 10L),
            Event(id = 4, type = "geofenceExit", eventTime = "2026-08-27T15:00:00Z", deviceId = 1L, geofenceId = 10L)  // 1.0 hour = 3,600,000 ms
        )

        val report = ReportReconciliationManager.generateGeofenceReport(
            events = events,
            geofenceId = 10L,
            geofenceName = "Central Logistics Depot",
            deviceId = 1L,
            deviceName = "Truck 01",
            periodStartUtc = "2026-08-27T00:00:00Z",
            periodEndUtc = "2026-08-27T23:59:59Z"
        )

        val expectedDwellMs = (1.5 + 1.0) * 3600 * 1000L // 9,000,000 ms
        assertEquals(expectedDwellMs.toLong(), report.totalDwellDurationMs)
        assertEquals(2, report.entryCount)
        assertEquals(2, report.exitCount)
        assertEquals(2, report.history.size)
    }

    @Test
    fun timezoneBoundaryAlignment_projectsIso8601UtcCorrectly() {
        val (fromUtc, toUtc) = ReportReconciliationManager.calculateUtcRangeForPeriod(
            periodType = PeriodType.DAILY,
            referenceDate = Date(),
            localTimeZone = TimeZone.getTimeZone("UTC")
        )

        assertTrue(fromUtc.endsWith("00:00:00Z"))
        assertTrue(toUtc.endsWith("23:59:59Z"))
    }

    @Test
    fun telemetrySanitizer_formatsIso8601ToLocalTimezone() {
        val isoUtc = "2026-08-27T14:30:00Z"
        val utcZone = TimeZone.getTimeZone("UTC")
        val formattedUtc = TelemetrySanitizerService.formatIsoToLocalDisplay(
            isoString = isoUtc,
            pattern = "yyyy-MM-dd HH:mm",
            targetTimeZone = utcZone
        )
        assertEquals("2026-08-27 14:30", formattedUtc)

        val timeOnly = TelemetrySanitizerService.formatIsoToLocalTime(
            isoString = isoUtc,
            targetTimeZone = utcZone
        )
        assertEquals("14:30:00", timeOnly)
    }

    // =========================================================================
    // 5. LIVE TELEMETRY MERGE & STALENESS FILTERING
    // =========================================================================

    @Test
    fun livePositionMerge_rejectsZeroCoordsAndStaleOutOfOrderUpdates() {
        val current = Position(
            id = 500L,
            deviceId = 10L,
            fixTime = "2026-11-13T10:00:10Z",
            deviceTime = "2026-11-13T10:00:10Z",
            latitude = 9.0192,
            longitude = 38.7525,
            speed = 25.0,
            course = 90.0,
            attributes = mapOf("ignition" to true, "batteryLevel" to 88)
        )

        // 1. Heartbeat (0.0, 0.0) packet must NEVER erase a valid live coordinate
        val zeroHeartbeat = current.copy(
            id = 501L,
            fixTime = "2026-11-13T10:00:15Z",
            latitude = 0.0,
            longitude = 0.0
        )
        assertFalse(com.example.data.repo.TraccarRepository.shouldAcceptPosition(current, zeroHeartbeat))

        // 2. Older delayed REST position must NOT regress newer WebSocket fix
        val stalePoll = current.copy(
            id = 499L,
            fixTime = "2026-11-13T10:00:05Z",
            deviceTime = "2026-11-13T10:00:05Z",
            latitude = 9.0180
        )
        assertFalse(com.example.data.repo.TraccarRepository.shouldAcceptPosition(current, stalePoll))

        // 3. Identical duplicate REST poll must be ignored to prevent unnecessary recompositions
        assertFalse(com.example.data.repo.TraccarRepository.shouldAcceptPosition(current, current.copy()))

        // 4. Newer live fix must be accepted immediately
        val newerFix = current.copy(
            id = 502L,
            fixTime = "2026-11-13T10:00:12Z",
            latitude = 9.0198,
            longitude = 38.7531
        )
        assertTrue(com.example.data.repo.TraccarRepository.shouldAcceptPosition(current, newerFix))

        // 5. Same-timestamp ignition/speed update must also be accepted
        val attributeChange = current.copy(
            speed = 0.0,
            attributes = mapOf("ignition" to false, "batteryLevel" to 87)
        )
        assertTrue(com.example.data.repo.TraccarRepository.shouldAcceptPosition(current, attributeChange))
    }

    // =========================================================================
    // 6. SELECTIVE REPORT MODE QUERY PLANNING (TRACCAR 9 REPORT TYPES)
    // =========================================================================

    @Test
    fun selectiveReportPlan_onlyQueriesRequiredEndpointsPerMode() {
        val summaryPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.SUMMARY)
        assertTrue(summaryPlan.fetchSummary)
        assertFalse(summaryPlan.fetchTrips)
        assertFalse(summaryPlan.fetchStops)
        assertFalse(summaryPlan.fetchEvents)
        assertFalse(summaryPlan.fetchPositions)
        assertEquals(1, summaryPlan.estimatedEndpointCount)

        val tripsPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.TRIPS)
        assertFalse(tripsPlan.fetchSummary)
        assertTrue(tripsPlan.fetchTrips)
        assertFalse(tripsPlan.fetchStops)
        assertFalse(tripsPlan.fetchEvents)
        assertEquals(1, tripsPlan.estimatedEndpointCount)

        val stopsPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.STOPS)
        assertTrue(stopsPlan.fetchStops)
        assertEquals(1, stopsPlan.estimatedEndpointCount)

        val eventsPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.EVENTS)
        assertTrue(eventsPlan.fetchEvents)
        assertEquals(1, eventsPlan.estimatedEndpointCount)

        val geofencesPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.GEOFENCES)
        assertTrue(geofencesPlan.fetchEvents)
        assertEquals(1, geofencesPlan.estimatedEndpointCount)

        val positionsPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.POSITIONS)
        assertTrue(positionsPlan.fetchPositions)
        assertEquals(1, positionsPlan.estimatedEndpointCount)

        val chartPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.CHART)
        assertTrue(chartPlan.fetchSummary)
        assertEquals(1, chartPlan.estimatedEndpointCount)

        val combinedPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.COMBINED)
        assertTrue(combinedPlan.fetchSummary)
        assertTrue(combinedPlan.fetchTrips)
        assertTrue(combinedPlan.fetchStops)
        assertTrue(combinedPlan.fetchEvents)
        assertFalse(combinedPlan.fetchPositions)
        assertEquals(4, combinedPlan.estimatedEndpointCount)

        val replayPlan = com.example.util.ReportDataLoader.planForReportType(com.example.util.ReportType.REPLAY)
        assertTrue(replayPlan.isNavigationOnly)
        assertEquals(0, replayPlan.estimatedEndpointCount)
    }

    @Test
    fun selectiveReportLoader_executesOnlySelectedEndpointAndPreservesLoadedData() = kotlinx.coroutines.runBlocking {
        var summaryCalls = 0
        var tripsCalls = 0
        var stopsCalls = 0
        var eventsCalls = 0
        var positionsCalls = 0

        val sampleSummary = com.example.data.model.ReportSummary(deviceId = 1L, deviceName = "Truck 01", distance = 42_000.0)
        val sampleTrip = com.example.data.model.ReportTrip(deviceId = 1L, deviceName = "Truck 01", distance = 12_500.0)

        val afterSummary = com.example.util.ReportDataLoader.loadForType(
            reportType = com.example.util.ReportType.SUMMARY,
            fetchSummary = { summaryCalls++; listOf(sampleSummary) },
            fetchTrips = { tripsCalls++; listOf(sampleTrip) },
            fetchStops = { stopsCalls++; emptyList() },
            fetchEvents = { eventsCalls++; emptyList() },
            fetchPositions = { positionsCalls++; emptyList() }
        )

        assertEquals(1, summaryCalls)
        assertEquals(0, tripsCalls)
        assertEquals(0, stopsCalls)
        assertEquals(0, eventsCalls)
        assertEquals(0, positionsCalls)
        assertEquals(1, afterSummary.summaries.size)
        assertEquals(0, afterSummary.trips.size)

        // Now user switches to Trips in Monthly mode -> ONLY fetchTrips is invoked, summary remains intact
        val afterTrips = com.example.util.ReportDataLoader.loadForType(
            reportType = com.example.util.ReportType.TRIPS,
            existing = afterSummary,
            fetchSummary = { summaryCalls++; listOf(sampleSummary) },
            fetchTrips = { tripsCalls++; listOf(sampleTrip) },
            fetchStops = { stopsCalls++; emptyList() },
            fetchEvents = { eventsCalls++; emptyList() },
            fetchPositions = { positionsCalls++; emptyList() }
        )

        assertEquals(1, summaryCalls) // unchanged!
        assertEquals(1, tripsCalls)
        assertEquals(0, stopsCalls)
        assertEquals(0, eventsCalls)
        assertEquals(0, positionsCalls)
        assertEquals(1, afterTrips.summaries.size)
        assertEquals(1, afterTrips.trips.size)
    }

    @Test
    fun customDateRange_validatesAndNormalizesUtcBounds() {
        val startMs = 1_755_000_000_000L
        val endMs = startMs + 3L * 24L * 3600L * 1000L + 2L * 3600L * 1000L // +3d 2h

        assertTrue(TelemetrySanitizerService.isValidCustomRange(startMs, endMs))
        assertFalse(TelemetrySanitizerService.isValidCustomRange(endMs, startMs))
        assertFalse(TelemetrySanitizerService.isValidCustomRange(startMs, startMs))

        val (fromUtc, toUtc) = TelemetrySanitizerService.computeCustomRange(Date(startMs), Date(endMs))
        val (swappedFrom, swappedTo) = TelemetrySanitizerService.computeCustomRange(Date(endMs), Date(startMs))
        assertEquals(fromUtc, swappedFrom)
        assertEquals(toUtc, swappedTo)

        val (reconciledFrom, reconciledTo) = ReportReconciliationManager.calculateUtcRangeForPeriod(
            periodType = PeriodType.CUSTOM,
            customFromDate = Date(startMs),
            customToDate = Date(endMs)
        )
        assertEquals(fromUtc, reconciledFrom)
        assertEquals(toUtc, reconciledTo)

        val daySpan = ReportReconciliationManager.calculateCustomDaySpan(fromUtc, toUtc)
        assertEquals(4, daySpan)
    }

    // =========================================================================
    // 7. ROUTE SIMPLIFICATION & OFFLOADED ROUTE METRICS
    // =========================================================================

    @Test
    fun douglasPeucker_downsamplesDenseTrailWhilePreservingStartEndAndStops() {
        val denseRoute = (0 until 1200).map { idx ->
            val tSec = idx * 5
            val min = (tSec / 60) % 60
            val hr = 8 + (tSec / 3600)
            val sec = tSec % 60
            val iso = String.format(java.util.Locale.US, "2026-11-26T%02d:%02d:%02dZ", hr, min, sec)
            // Create a curve with a clear stop cluster around idx 400..405
            val isStop = idx in 400..405
            val lat = 9.0 + idx * 0.0002 + kotlin.math.sin(idx * 0.05) * 0.0004
            val lng = 38.7 + idx * 0.00015
            Position(
                id = idx.toLong() + 1L,
                latitude = lat,
                longitude = lng,
                speed = if (isStop) 0.0 else 25.0,
                valid = true,
                fixTime = iso,
                deviceTime = iso
            )
        }

        val sanitized = TelemetrySanitizerService.sanitizeRoute(denseRoute, maxPoints = 350)

        assertTrue("Expected <= 350 points, got ${sanitized.size}", sanitized.size <= 350)
        assertTrue("Expected substantial route shape preserved", sanitized.size >= 20)
        assertEquals(denseRoute.first().id, sanitized.first().id)
        assertEquals(denseRoute.last().id, sanitized.last().id)
        assertTrue("Expected stop transition preserved", sanitized.any { it.speedKmh < 2.0 })
    }

    @Test
    fun computeRouteMetrics_calculatesDistanceSpeedsAndCountsAccurately() {
        val positions = listOf(
            Position(id = 1L, latitude = 9.0000, longitude = 38.7000, speed = 0.5),   // ~0.93 km/h -> stop
            Position(id = 2L, latitude = 9.0090, longitude = 38.7000, speed = 30.0),  // ~55.56 km/h
            Position(id = 3L, latitude = 9.0180, longitude = 38.7000, speed = 50.0)   // ~92.60 km/h -> high speed
        )

        val metrics = TelemetrySanitizerService.computeRouteMetrics(positions)

        assertEquals(3, metrics.cumulativeDistanceKm.size)
        assertEquals(0.0, metrics.cumulativeDistanceKm[0], 0.001)
        assertTrue(metrics.cumulativeDistanceKm[1] > 0.9 && metrics.cumulativeDistanceKm[1] < 1.1)
        assertEquals(metrics.totalDistanceKm, metrics.cumulativeDistanceKm.last(), 0.0001)
        assertTrue(metrics.totalDistanceKm > 1.8 && metrics.totalDistanceKm < 2.2)
        assertEquals(50.0 * 1.852, metrics.maxSpeedKmh, 0.2)
        assertEquals(1, metrics.stopCount)
        assertEquals(1, metrics.highSpeedCount)
    }
}
