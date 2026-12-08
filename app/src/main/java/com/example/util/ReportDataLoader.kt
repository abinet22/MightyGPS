package com.example.util

import com.example.data.model.Event
import com.example.data.model.Position
import com.example.data.model.ReportStop
import com.example.data.model.ReportSummary
import com.example.data.model.ReportTrip
import com.example.data.repo.TraccarRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

enum class ReportType(
    val title: String,
    val shortTitle: String,
    val description: String
) {
    SUMMARY("Summary", "Summary", "Total distance, speeds, fuel & engine hours"),
    TRIPS("Trips", "Trips", "Origin, destination, duration & trip distance"),
    STOPS("Stops", "Stops", "Parking & idling intervals with locations"),
    EVENTS("Events", "Events", "Alarms, ignition, speeding & status alerts"),
    GEOFENCES("Geofences", "Geofences", "Virtual boundary entry & exit timestamps"),
    POSITIONS("Positions", "Positions", "Raw GPS coordinates & sensor attributes"),
    CHART("Chart", "Chart", "Timeline chart of distance, speed & activity"),
    COMBINED("Combined", "Combined", "Unified summary, trips, stops & events"),
    REPLAY("Replay", "Replay", "Animate historical route step by step on map")
}

data class ReportQueryPlan(
    val fetchSummary: Boolean = false,
    val fetchTrips: Boolean = false,
    val fetchStops: Boolean = false,
    val fetchEvents: Boolean = false,
    val fetchPositions: Boolean = false,
    val isNavigationOnly: Boolean = false
) {
    val estimatedEndpointCount: Int
        get() = listOf(fetchSummary, fetchTrips, fetchStops, fetchEvents, fetchPositions).count { it }
}

data class ReportBundle(
    val trips: List<ReportTrip>,
    val stops: List<ReportStop>,
    val summaries: List<ReportSummary>,
    val events: List<Event>,
    val route: List<Position> = emptyList()
)

object ReportDataLoader {

    fun planForReportType(reportType: ReportType): ReportQueryPlan = when (reportType) {
        ReportType.SUMMARY -> ReportQueryPlan(fetchSummary = true)
        ReportType.CHART -> ReportQueryPlan(fetchSummary = true)
        ReportType.TRIPS -> ReportQueryPlan(fetchTrips = true)
        ReportType.STOPS -> ReportQueryPlan(fetchStops = true)
        ReportType.EVENTS -> ReportQueryPlan(fetchEvents = true)
        ReportType.GEOFENCES -> ReportQueryPlan(fetchEvents = true)
        ReportType.POSITIONS -> ReportQueryPlan(fetchPositions = true)
        ReportType.COMBINED -> ReportQueryPlan(
            fetchSummary = true,
            fetchTrips = true,
            fetchStops = true,
            fetchEvents = true
        )
        ReportType.REPLAY -> ReportQueryPlan(isNavigationOnly = true)
    }

    /**
     * Eager full-bundle loader preserved for Today, Weekly, and quick-hour presets.
     */
    suspend fun load(
        repository: TraccarRepository,
        deviceId: Long?,
        from: String,
        to: String
    ): ReportBundle = coroutineScope {
        val tripsDeferred = async(Dispatchers.IO) { repository.getTripsReport(deviceId, from, to) }
        val stopsDeferred = async(Dispatchers.IO) { repository.getStopsReport(deviceId, from, to) }
        val summariesDeferred = async(Dispatchers.IO) { repository.getSummaryReport(deviceId, from, to) }
        val eventsDeferred = async(Dispatchers.IO) { repository.getEventsReport(deviceId, from, to) }
        ReportBundle(
            trips = tripsDeferred.await(),
            stops = stopsDeferred.await(),
            summaries = summariesDeferred.await(),
            events = eventsDeferred.await()
        )
    }

    /**
     * Selective report-mode loader used for Monthly reports so only the endpoint(s) required
     * by [reportType] are queried from the database/server.
     */
    suspend fun loadForType(
        reportType: ReportType,
        existing: ReportBundle = ReportBundle(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
        fetchSummary: suspend () -> List<ReportSummary>,
        fetchTrips: suspend () -> List<ReportTrip>,
        fetchStops: suspend () -> List<ReportStop>,
        fetchEvents: suspend () -> List<Event>,
        fetchPositions: suspend () -> List<Position>
    ): ReportBundle = coroutineScope {
        val plan = planForReportType(reportType)
        if (plan.isNavigationOnly) return@coroutineScope existing

        val summaryDeferred = if (plan.fetchSummary) async(Dispatchers.IO) { fetchSummary() } else null
        val tripsDeferred = if (plan.fetchTrips) async(Dispatchers.IO) { fetchTrips() } else null
        val stopsDeferred = if (plan.fetchStops) async(Dispatchers.IO) { fetchStops() } else null
        val eventsDeferred = if (plan.fetchEvents) async(Dispatchers.IO) { fetchEvents() } else null
        val positionsDeferred = if (plan.fetchPositions) async(Dispatchers.IO) { fetchPositions() } else null

        ReportBundle(
            trips = tripsDeferred?.await() ?: existing.trips,
            stops = stopsDeferred?.await() ?: existing.stops,
            summaries = summaryDeferred?.await() ?: existing.summaries,
            events = eventsDeferred?.await() ?: existing.events,
            route = positionsDeferred?.await() ?: existing.route
        )
    }

    suspend fun loadSelective(
        repository: TraccarRepository,
        deviceId: Long?,
        from: String,
        to: String,
        reportType: ReportType,
        existing: ReportBundle = ReportBundle(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    ): ReportBundle {
        return loadForType(
            reportType = reportType,
            existing = existing,
            fetchSummary = {
                repository.getSummaryReport(
                    deviceId = deviceId,
                    from = from,
                    to = to,
                    daily = false,
                    allowRouteFallback = false
                )
            },
            fetchTrips = { repository.getTripsReport(deviceId, from, to) },
            fetchStops = { repository.getStopsReport(deviceId, from, to) },
            fetchEvents = { repository.getEventsReport(deviceId, from, to) },
            fetchPositions = {
                if (deviceId != null) repository.getRouteHistory(deviceId, from, to) else emptyList()
            }
        )
    }
}
