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
import kotlinx.coroutines.withContext

object FleetComparisonManager {

    private const val MAX_CONCURRENT_REQUESTS = 4

    /**
     * Emits one VehicleComparisonRow per device as soon as its data resolves,
     * instead of blocking the whole comparison on the slowest vehicle/request.
     * Bounded to MAX_CONCURRENT_REQUESTS to avoid flooding the Traccar server
     * or a slow client connection with N simultaneous report requests.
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
                        val period = viewModel.queryReconciledPeriodReport(devId, periodType)

                        val speeding = runCatching {
                            viewModel.querySpeedingViolationReport(
                                deviceId = devId,
                                from = period.fromUtc,
                                to = period.toUtc
                            )
                        }.getOrNull()

                        val stops = runCatching {
                            viewModel.queryStopsReport(devId, period.fromUtc, period.toUtc)
                        }.getOrNull()

                        trySend(
                            VehicleComparisonRow(
                                deviceId = devId,
                                deviceName = devName,
                                totalDistanceKm = period.totalDistanceKm,
                                avgSpeedKmh = period.weightedAverageSpeedKmh,
                                maxSpeedKmh = period.maxSpeedKmh,
                                idleDurationMs = period.totalIdleDurationMs,
                                movingDurationMs = period.totalMovingDurationMs,
                                stopCount = stops?.size ?: 0,
                                speedingViolations = speeding?.violationCount ?: 0,
                                fuelLiters = period.totalFuelLiters,
                                engineHoursMs = period.totalEngineHoursMs
                            )
                        )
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
}
