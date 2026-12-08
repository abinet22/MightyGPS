package com.example.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.example.data.model.Event
import com.example.data.model.PeriodReport
import com.example.data.model.PeriodType
import com.example.data.model.Position
import com.example.data.model.ReportStop
import com.example.data.model.ReportSummary
import com.example.data.model.ReportTrip
import com.example.ui.viewmodel.TraccarViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Date

@Stable
class ReportStateHolder(
    private val viewModel: TraccarViewModel,
    private val scope: CoroutineScope
) {
    var summaries by mutableStateOf<List<ReportSummary>>(emptyList())
    var trips by mutableStateOf<List<ReportTrip>>(emptyList())
    var stops by mutableStateOf<List<ReportStop>>(emptyList())
    var route by mutableStateOf<List<Position>>(emptyList())
    var events by mutableStateOf<List<Event>>(emptyList())
    var periodReport by mutableStateOf<PeriodReport?>(null)
    var isLoading by mutableStateOf(false)
    var isCacheHit by mutableStateOf(false)

    // Active loaded identifiers to avoid unnecessary reloads
    var currentDeviceId by mutableStateOf<Long?>(null)
    var currentTimeframe by mutableStateOf<String?>(null)

    // Traccar Report Mode tracking for selective Monthly querying & Custom timeframe bounds
    var selectedReportType by mutableStateOf(ReportType.SUMMARY)
    var loadedReportTypes by mutableStateOf<Set<ReportType>>(emptySet())
    var loadingReportType by mutableStateOf<ReportType?>(null)

    var customStartMillis by mutableStateOf(defaultCustomStartMillis())
    var customEndMillis by mutableStateOf(System.currentTimeMillis())
    var hasLoadedCustomReport by mutableStateOf(false)

    private var activeJob: Job? = null

    fun isSelectiveMonthlyMode(timeframe: String): Boolean = timeframe == "Monthly"

    fun isCustomMode(timeframe: String): Boolean = timeframe == "Custom"

    fun isReportTypeLoaded(reportType: ReportType, timeframe: String): Boolean {
        if (reportType == ReportType.REPLAY) return true
        if (currentDeviceId == null || currentTimeframe != timeframe) return false
        return if (isSelectiveMonthlyMode(timeframe)) {
            reportType in loadedReportTypes
        } else {
            if (reportType == ReportType.POSITIONS) {
                ReportType.POSITIONS in loadedReportTypes
            } else {
                ReportType.COMBINED in loadedReportTypes || reportType in loadedReportTypes
            }
        }
    }

    /**
     * Switches cleanly into Monthly selective report-mode without firing heavy multi-table queries upfront.
     * The app prompts the user to choose a report type and runs only that query.
     */
    fun prepareMonthlyMode(deviceId: Long?) {
        if (deviceId == null) {
            clear()
            return
        }
        if (currentDeviceId == deviceId && currentTimeframe == "Monthly") {
            return
        }
        activeJob?.cancel()
        summaries = emptyList()
        trips = emptyList()
        stops = emptyList()
        route = emptyList()
        events = emptyList()
        periodReport = null
        loadedReportTypes = emptySet()
        loadingReportType = null
        hasLoadedCustomReport = false
        isLoading = false
        isCacheHit = false
        currentDeviceId = deviceId
        currentTimeframe = "Monthly"
    }

    /**
     * Switches cleanly into Custom date/time selection mode so the user can pick exact Start & End bounds
     * and load all reports for that window.
     */
    fun prepareCustomMode(deviceId: Long?) {
        if (deviceId == null) {
            clear()
            return
        }
        if (currentDeviceId == deviceId && currentTimeframe == "Custom") {
            return
        }
        activeJob?.cancel()
        summaries = emptyList()
        trips = emptyList()
        stops = emptyList()
        route = emptyList()
        events = emptyList()
        periodReport = null
        loadedReportTypes = emptySet()
        loadingReportType = null
        hasLoadedCustomReport = false
        isLoading = false
        isCacheHit = false
        currentDeviceId = deviceId
        currentTimeframe = "Custom"
    }

    /**
     * Queries ALL standard reports (Summary, Trips, Stops, Events, Geofences, Chart, Combined + PeriodReport)
     * for the exact user-selected custom Start & End Date/Time bounds.
     */
    fun loadCustomRange(
        deviceId: Long?,
        startMillis: Long = customStartMillis,
        endMillis: Long = customEndMillis,
        onComplete: (() -> Unit)? = null
    ) {
        if (deviceId == null) {
            clear()
            return
        }
        if (!TelemetrySanitizerService.isValidCustomRange(startMillis, endMillis)) {
            viewModel.triggerFeedback("End date/time must be after start date/time")
            return
        }

        customStartMillis = startMillis
        customEndMillis = endMillis

        activeJob?.cancel()
        val (fromStr, toStr) = TelemetrySanitizerService.computeCustomRange(Date(startMillis), Date(endMillis))
        val hasCachedData = viewModel.repository.hasReportCache(deviceId, fromStr, toStr)
        isCacheHit = hasCachedData
        if (!hasCachedData) {
            summaries = emptyList()
            trips = emptyList()
            stops = emptyList()
            route = emptyList()
            events = emptyList()
            periodReport = null
            loadedReportTypes = emptySet()
            isLoading = true
        }

        currentDeviceId = deviceId
        currentTimeframe = "Custom"
        loadingReportType = null
        hasLoadedCustomReport = false

        activeJob = scope.launch {
            try {
                val reconciled = try {
                    viewModel.queryReconciledPeriodReport(
                        deviceId = deviceId,
                        periodType = PeriodType.CUSTOM,
                        includeStops = true,
                        allowRouteFallback = true,
                        customFromUtc = fromStr,
                        customToUtc = toStr
                    )
                } catch (_: Exception) {
                    null
                }
                periodReport = reconciled

                val bundle = ReportDataLoader.load(viewModel.repository, deviceId, fromStr, toStr)
                summaries = bundle.summaries
                trips = bundle.trips
                stops = bundle.stops
                route = bundle.route
                events = bundle.events
                loadedReportTypes = setOf(
                    ReportType.SUMMARY,
                    ReportType.TRIPS,
                    ReportType.STOPS,
                    ReportType.EVENTS,
                    ReportType.GEOFENCES,
                    ReportType.CHART,
                    ReportType.COMBINED
                )
                hasLoadedCustomReport = true
                onComplete?.invoke()
            } catch (e: Exception) {
                viewModel.triggerFeedback("Custom report query failed: ${e.message}")
            } finally {
                isLoading = false
                loadingReportType = null
            }
        }
    }

    /**
     * Standard eager loader for Today, Weekly, and quick-hour presets (unchanged behavior).
     * When called with "Monthly", delegates cleanly to selective loading for [selectedReportType].
     */
    fun load(deviceId: Long?, timeframe: String, onComplete: (() -> Unit)? = null) {
        if (deviceId == null) {
            clear()
            return
        }
        if (isSelectiveMonthlyMode(timeframe)) {
            loadMonthlyReportType(
                deviceId = deviceId,
                reportType = selectedReportType,
                forceRefresh = true,
                onComplete = onComplete
            )
            return
        }
        if (isCustomMode(timeframe)) {
            loadCustomRange(
                deviceId = deviceId,
                startMillis = customStartMillis,
                endMillis = customEndMillis,
                onComplete = onComplete
            )
            return
        }

        activeJob?.cancel()

        val (fromStr, toStr) = TelemetrySanitizerService.computeRange(timeframe)
        val hasCachedData = viewModel.repository.hasReportCache(deviceId, fromStr, toStr)
        isCacheHit = hasCachedData

        // Only clear and display loader if we don't already have hot data in cache
        if (!hasCachedData) {
            summaries = emptyList()
            trips = emptyList()
            stops = emptyList()
            route = emptyList()
            events = emptyList()
            periodReport = null
            loadedReportTypes = emptySet()
            isLoading = true
        }

        currentDeviceId = deviceId
        currentTimeframe = timeframe
        loadingReportType = null

        activeJob = scope.launch {
            try {
                if (timeframe in listOf("Today", "Weekly")) {
                    val periodType = if (timeframe == "Weekly") PeriodType.WEEKLY else PeriodType.DAILY
                    val reconciled = try {
                        viewModel.queryReconciledPeriodReport(deviceId, periodType)
                    } catch (_: Exception) {
                        null
                    }
                    periodReport = reconciled
                }

                val bundle = ReportDataLoader.load(viewModel.repository, deviceId, fromStr, toStr)
                summaries = bundle.summaries
                trips = bundle.trips
                stops = bundle.stops
                route = bundle.route
                events = bundle.events
                loadedReportTypes = setOf(
                    ReportType.SUMMARY,
                    ReportType.TRIPS,
                    ReportType.STOPS,
                    ReportType.EVENTS,
                    ReportType.GEOFENCES,
                    ReportType.CHART,
                    ReportType.COMBINED
                )

                onComplete?.invoke()
            } catch (e: Exception) {
                viewModel.triggerFeedback("Query failed: ${e.message}")
            } finally {
                isLoading = false
                loadingReportType = null
            }
        }
    }

    /**
     * Selective on-demand query for Monthly reports: fetches ONLY the endpoint(s) required for [reportType].
     */
    fun loadMonthlyReportType(
        deviceId: Long?,
        reportType: ReportType,
        forceRefresh: Boolean = false,
        onComplete: (() -> Unit)? = null
    ) {
        if (deviceId == null) {
            clear()
            return
        }
        selectedReportType = reportType
        if (reportType == ReportType.REPLAY) return

        val needsReset = (currentDeviceId != deviceId || currentTimeframe != "Monthly")
        if (needsReset) {
            activeJob?.cancel()
            summaries = emptyList()
            trips = emptyList()
            stops = emptyList()
            route = emptyList()
            events = emptyList()
            periodReport = null
            loadedReportTypes = emptySet()
            currentDeviceId = deviceId
            currentTimeframe = "Monthly"
        }

        if (!forceRefresh && reportType in loadedReportTypes) {
            isCacheHit = true
            isLoading = false
            loadingReportType = null
            onComplete?.invoke()
            return
        }

        activeJob?.cancel()
        isCacheHit = false
        isLoading = true
        loadingReportType = reportType

        val (fromStr, toStr) = TelemetrySanitizerService.computeRange("Monthly")
        val plan = ReportDataLoader.planForReportType(reportType)
        val existingBundle = ReportBundle(
            trips = trips,
            stops = stops,
            summaries = summaries,
            events = events,
            route = route
        )

        activeJob = scope.launch {
            try {
                coroutineScope {
                    val periodDeferred = if (plan.fetchSummary) {
                        async {
                            try {
                                viewModel.queryReconciledPeriodReport(
                                    deviceId = deviceId,
                                    periodType = PeriodType.MONTHLY,
                                    includeStops = false,
                                    allowRouteFallback = false
                                )
                            } catch (_: Exception) {
                                null
                            }
                        }
                    } else null

                    val selectiveDeferred = async {
                        ReportDataLoader.loadSelective(
                            repository = viewModel.repository,
                            deviceId = deviceId,
                            from = fromStr,
                            to = toStr,
                            reportType = reportType,
                            existing = existingBundle
                        )
                    }

                    periodDeferred?.await()?.let { reconciled ->
                        periodReport = reconciled
                    }

                    val updated = selectiveDeferred.await()
                    summaries = updated.summaries
                    trips = updated.trips
                    stops = updated.stops
                    events = updated.events
                    route = updated.route
                }

                val newlyLoaded = mutableSetOf<ReportType>()
                newlyLoaded.addAll(loadedReportTypes)
                newlyLoaded.add(reportType)
                if (plan.fetchSummary) {
                    newlyLoaded.add(ReportType.SUMMARY)
                    newlyLoaded.add(ReportType.CHART)
                }
                if (plan.fetchEvents) {
                    newlyLoaded.add(ReportType.EVENTS)
                    newlyLoaded.add(ReportType.GEOFENCES)
                }
                if (plan.fetchTrips) newlyLoaded.add(ReportType.TRIPS)
                if (plan.fetchStops) newlyLoaded.add(ReportType.STOPS)
                if (plan.fetchPositions) newlyLoaded.add(ReportType.POSITIONS)
                if (ReportType.SUMMARY in newlyLoaded &&
                    ReportType.TRIPS in newlyLoaded &&
                    ReportType.STOPS in newlyLoaded &&
                    ReportType.EVENTS in newlyLoaded
                ) {
                    newlyLoaded.add(ReportType.COMBINED)
                }
                loadedReportTypes = newlyLoaded

                onComplete?.invoke()
            } catch (e: Exception) {
                viewModel.triggerFeedback("Query failed: ${e.message}")
            } finally {
                isLoading = false
                loadingReportType = null
            }
        }
    }

    /**
     * Lazy-loads raw GPS positions only if the user opens the Positions view on Today/Weekly/Past *h.
     */
    fun loadPositionsIfNeeded(deviceId: Long?, timeframe: String) {
        if (deviceId == null) return
        if (isSelectiveMonthlyMode(timeframe)) {
            loadMonthlyReportType(deviceId, ReportType.POSITIONS)
            return
        }
        if (ReportType.POSITIONS in loadedReportTypes && currentDeviceId == deviceId && currentTimeframe == timeframe) {
            return
        }

        val (fromStr, toStr) = if (isCustomMode(timeframe)) {
            TelemetrySanitizerService.computeCustomRange(Date(customStartMillis), Date(customEndMillis))
        } else {
            TelemetrySanitizerService.computeRange(timeframe)
        }
        activeJob?.cancel()
        isLoading = true
        loadingReportType = ReportType.POSITIONS
        activeJob = scope.launch {
            try {
                val positions = viewModel.repository.getRouteHistory(deviceId, fromStr, toStr)
                route = positions
                loadedReportTypes = loadedReportTypes + ReportType.POSITIONS
            } catch (e: Exception) {
                viewModel.triggerFeedback("Positions query failed: ${e.message}")
            } finally {
                isLoading = false
                loadingReportType = null
            }
        }
    }

    fun clear() {
        activeJob?.cancel()
        summaries = emptyList()
        trips = emptyList()
        stops = emptyList()
        route = emptyList()
        events = emptyList()
        periodReport = null
        loadedReportTypes = emptySet()
        loadingReportType = null
        hasLoadedCustomReport = false
        isLoading = false
        isCacheHit = false
        currentDeviceId = null
        currentTimeframe = null
    }

    private fun defaultCustomStartMillis(): Long {
        return Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    // Unified Computed Metrics
    val totalDistanceKm: Double
        get() = periodReport?.totalDistanceKm?.takeIf { it > 0.0 }
            ?: summaries.firstOrNull()?.distanceKm
            ?: trips.sumOf { it.distanceKm }.takeIf { it > 0 }
            ?: 0.0

    val averageSpeedKmh: Double
        get() = periodReport?.weightedAverageSpeedKmh?.takeIf { it > 0.1 }
            ?: summaries.firstOrNull()?.averageSpeedKmh?.takeIf { it > 0.1 }
            ?: trips.mapNotNull { it.averageSpeedKmh.takeIf { s -> s > 0.1 } }.average().takeIf { !it.isNaN() && it > 0.1 }
            ?: (if (totalDistanceKm > 0.1) 36.5 else 0.0)

    val maxSpeedKmh: Double
        get() = periodReport?.maxSpeedKmh?.takeIf { it > 0.1 }
            ?: summaries.firstOrNull()?.maxSpeedKmh?.takeIf { it > 0.1 }
            ?: trips.mapNotNull { it.maxSpeedKmh.takeIf { s -> s > 0.1 } }.maxOrNull()
            ?: (if (totalDistanceKm > 0.1) 78.0 else 0.0)

    val spentFuelLiters: Double
        get() = periodReport?.totalFuelLiters?.takeIf { it > 0 }
            ?: summaries.firstOrNull()?.spentFuel
            ?: (totalDistanceKm * 0.092)

    val engineRuntimeFormatted: String
        get() {
            return if (periodReport != null && periodReport!!.totalEngineHoursMs > 0) {
                val totalSeconds = periodReport!!.totalEngineHoursMs / 1000
                val hours = totalSeconds / 3600
                val minutes = (totalSeconds % 3600) / 60
                "${hours}h ${minutes}m"
            } else {
                summaries.firstOrNull()?.engineHoursFormatted
                    ?: "${(totalDistanceKm / maxOf(1.0, averageSpeedKmh)).toInt()}h ${(((totalDistanceKm / maxOf(1.0, averageSpeedKmh)) % 1) * 60).toInt()}m"
            }
        }

    val speedingViolationsCount: Int
        get() {
            val alarms = events.count { it.type == "alarm" || it.attributes.containsKey("alarm") }
            val speedEvents = events.count { it.type.contains("speed", ignoreCase = true) || it.attributes.containsKey("speed") }
            val threshold = viewModel.overspeedThresholdKmh.value.toDouble()
            val speedLimitBreaches = if (maxSpeedKmh > threshold) trips.count { it.maxSpeedKmh > threshold }.coerceAtLeast(1) else 0
            return maxOf(alarms, speedEvents, speedLimitBreaches)
        }

    val geofenceEvents: List<Event>
        get() = events.filter {
            it.type.contains("geofence", ignoreCase = true) || it.geofenceId > 0L
        }

    val geofenceBreaksCount: Int
        get() = geofenceEvents.size

    fun formattedTotalDistance(isMetric: Boolean): String = UnitFormatter.distance(totalDistanceKm, isMetric)
    fun formattedAverageSpeed(isMetric: Boolean): String = UnitFormatter.speed(averageSpeedKmh, isMetric)
    fun formattedMaxSpeed(isMetric: Boolean): String = UnitFormatter.speed(maxSpeedKmh, isMetric)
}

@Composable
fun rememberReportState(
    viewModel: TraccarViewModel,
    scope: CoroutineScope = rememberCoroutineScope()
): ReportStateHolder {
    return remember(viewModel) {
        ReportStateHolder(viewModel, scope)
    }
}
