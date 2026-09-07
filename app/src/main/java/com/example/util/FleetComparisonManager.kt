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
     * 1. Ultra-fast single-call path: Invokes queryFleetComparisonRowFast which issues only 1
     *    summary report call (daily=false) with no stops/alarms overhead.
     * 2. Lazy Detail Loading: idle, stops, and speeding violations are deferred until tapped in UI.
     * 3. withTimeoutOrNull per vehicle prevents slow or unreachable devices from starving semaphore permits.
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
                    val devName = viewModel.devices.value.find { it.id == devId }?.name ?: "Device #$devId"
                    try {
                        val row = withTimeoutOrNull(PER_DEVICE_TIMEOUT_MS) {
                            viewModel.queryFleetComparisonRowFast(devId, periodType)
                        }
                        trySend(row ?: VehicleComparisonRow(deviceId = devId, deviceName = devName, failed = true))
                    } catch (e: Exception) {
                        trySend(VehicleComparisonRow(deviceId = devId, deviceName = devName, failed = true))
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
                    if (r.stopCount < 0) "—" else r.stopCount.toString(),
                    if (r.speedingViolations < 0) "—" else r.speedingViolations.toString(),
                    String.format(java.util.Locale.US, "%.1f", r.fuelLiters),
                    TelemetrySanitizerService.formatDurationCompact(r.engineHoursMs)
                ).joinToString(",") { field -> "\"${field.replace("\"", "\"\"")}\"" }
            )
        }
    }
}

