package com.example.util

import com.example.data.model.PeriodType
import com.example.data.model.VehicleComparisonRow
import com.example.ui.viewmodel.TraccarViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

object FleetComparisonManager {

    private const val MAX_CONCURRENT_REQUESTS = 6
    private const val PER_DEVICE_TIMEOUT_MS = 15_000L

    /**
     * Emits one VehicleComparisonRow per device as soon as its data resolves,
     * instead of blocking the whole comparison on the slowest vehicle/request.
     *
     * Performance optimizations:
     * 1. No raw-route fetch: Uses queryEventsReport(type="alarm") filtered for overspeed/alarm,
     *    avoiding downloading and sanitizing thousands of raw GPS points per vehicle.
     * 2. No duplicate stops call: Reuses the stops list already fetched by queryReconciledPeriodReport.
     * 3. withTimeoutOrNull per vehicle prevents slow or unreachable devices from starving semaphore permits.
     * 4. MAX_CONCURRENT_REQUESTS increased from 4 to 6 safely due to eliminated heavy payloads.
     */
    fun generateStream(
        viewModel: TraccarViewModel,
        deviceIds: List<Long>,
        periodType: PeriodType
    ): Flow<VehicleComparisonRow> = callbackFlow {
        val semaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
        val jobs = deviceIds.map { devId ->
            launch(Dispatchers.IO) {
                semaphore.withPermit {
                    val devName = viewModel.devices.value.find { it.id == devId }?.name
                        ?: "Device #$devId"
                    try {
                        val rowResult = withTimeoutOrNull(PER_DEVICE_TIMEOUT_MS) {
                            val period = viewModel.queryReconciledPeriodReport(devId, periodType)

                            // 1. Cheap event-based overspeed count instead of full raw GPS route fetch
                            val speedingViolationsCount = runCatching {
                                querySpeedingViolationReport(
                                    viewModel = viewModel,
                                    deviceId = devId,
                                    from = period.fromUtc,
                                    to = period.toUtc
                                )
                            }.getOrDefault(0)

                            // 2. Stops list directly from period report (no duplicate queryStopsReport network call)
                            val stopCount = period.stops.size

                            VehicleComparisonRow(
                                deviceId = devId,
                                deviceName = devName,
                                totalDistanceKm = period.totalDistanceKm,
                                avgSpeedKmh = period.weightedAverageSpeedKmh,
                                maxSpeedKmh = period.maxSpeedKmh,
                                idleDurationMs = period.totalIdleDurationMs,
                                movingDurationMs = period.totalMovingDurationMs,
                                stopCount = stopCount,
                                speedingViolations = speedingViolationsCount,
                                fuelLiters = period.totalFuelLiters,
                                engineHoursMs = period.totalEngineHoursMs
                            )
                        }

                        if (rowResult != null) {
                            trySend(rowResult)
                        } else {
                            // Timed out fetching data for this device
                            trySend(
                                VehicleComparisonRow(
                                    deviceId = devId,
                                    deviceName = devName,
                                    failed = true
                                )
                            )
                        }
                    } catch (e: Exception) {
                        // Don't let one failed vehicle block or crash the rest of the comparison
                        trySend(
                            VehicleComparisonRow(
                                deviceId = devId,
                                deviceName = devName,
                                failed = true
                            )
                        )
                    }
                }
            }
        }
        awaitClose { jobs.forEach { it.cancel() } }
    }

    fun buildCsv(rows: List<VehicleComparisonRow>, isMetric: Boolean): String = buildString {
        appendLine("Vehicle,Distance,Avg Speed,Max Speed,Idle Time,Moving Time,Stops,Speeding Violations,Fuel (L),Engine Hours")
        rows.forEach { r ->
            appendLine(
                listOf(
                    r.deviceName,
                    UnitFormatter.distance(r.totalDistanceKm, isMetric),
                    UnitFormatter.speed(r.avgSpeedKmh, isMetric),
                    UnitFormatter.speed(r.maxSpeedKmh, isMetric),
                    TelemetrySanitizerService.formatDurationCompact(r.idleDurationMs),
                    TelemetrySanitizerService.formatDurationCompact(r.movingDurationMs),
                    r.stopCount.toString(),
                    r.speedingViolations.toString(),
                    String.format(java.util.Locale.US, "%.1f", r.fuelLiters),
                    TelemetrySanitizerService.formatDurationCompact(r.engineHoursMs)
                ).joinToString(",") { field -> "\"${field.replace("\"", "\"\"")}\"" }
            )
        }
    }

    /**
     * Efficient speeding violation detection for fleet comparison.
     * Uses queryEventsReport with type='alarm' instead of fetching, buffering, and parsing
     * entire raw GPS routes per vehicle, avoiding heavy network payloads.
     */
    suspend fun querySpeedingViolationReport(
        viewModel: TraccarViewModel,
        deviceId: Long,
        from: String,
        to: String
    ): Int {
        val alarmEvents = viewModel.queryEventsReport(
            deviceId = deviceId,
            from = from,
            to = to,
            type = "alarm"
        )
        return alarmEvents.count { evt ->
            val isAlarm = evt.type == "alarm"
            val isOverspeed = evt.attributes["alarm"] == "overspeed" ||
                    evt.attributes.containsKey("speed") ||
                    evt.type.contains("speed", ignoreCase = true)
            isAlarm && isOverspeed
        }
    }
}

