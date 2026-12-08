package com.example.util

import android.util.Log
import com.example.data.model.PeriodType
import com.example.data.model.VehicleComparisonRow
import com.example.ui.viewmodel.TraccarViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

object FleetComparisonManager {

    private const val TAG = "FleetComparisonManager"
    private const val REQUEST_TIMEOUT_MS = 6_000L // Reduced timeout (5-8s range) to prevent slow network hanging
    private const val MAX_RETRIES = 1 // Tightened retry: max 1 fast retry
    private const val RETRY_DELAY_MS = 300L
    private const val MULTI_DEVICE_CHUNK_SIZE = 8 // Chunk fleet to avoid URL length or server request limit

    /**
     * Executes the fleet comparison report pipeline with:
     * 1. Multi-device batching: splits devices into chunks (e.g. 8), querying via queryFleetComparisonRowsBatch
     *    with explicit deviceIds list to guarantee reliability across all Traccar user permission tiers.
     * 2. Detailed Logcat timing: logs start time, end time, duration (ms), and success status for each device / batch.
     * 3. Elimination of heavy route history fallback (allowRouteFallback = false).
     * 4. Tightened timeout (6s) and maximum 1 fast retry.
     * 5. Progressive emission of each VehicleComparisonRow as soon as resolved.
     */
    fun generateStream(
        viewModel: TraccarViewModel,
        deviceIds: List<Long>,
        periodType: PeriodType
    ): Flow<VehicleComparisonRow> = callbackFlow {
        val streamStartTime = System.currentTimeMillis()
        Log.d(TAG, "Starting fleet comparison stream for ${deviceIds.size} devices [Period: $periodType] at $streamStartTime")

        val job = launch(Dispatchers.IO) {
            val chunks = deviceIds.chunked(MULTI_DEVICE_CHUNK_SIZE)
            val unresolvedDeviceIds = mutableListOf<Long>()

            for (chunk in chunks) {
                var chunkSuccess = false
                var chunkResult: Map<Long, VehicleComparisonRow> = emptyMap()
                var attempt = 0

                while (attempt <= MAX_RETRIES && !chunkSuccess) {
                    val batchReqStart = System.currentTimeMillis()
                    Log.d(TAG, "Batch request attempt $attempt starting at $batchReqStart for chunk: $chunk")
                    try {
                        val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                            viewModel.queryFleetComparisonRowsBatch(chunk, periodType)
                        }
                        val batchReqEnd = System.currentTimeMillis()
                        val durationMs = batchReqEnd - batchReqStart

                        if (result != null && result.isNotEmpty()) {
                            Log.i(TAG, "Batch request SUCCEEDED in ${durationMs}ms with ${result.size} records")
                            chunkResult = result
                            chunkSuccess = true
                        } else {
                            Log.w(TAG, "Batch request returned empty or timed out in ${durationMs}ms (attempt $attempt)")
                        }
                    } catch (e: Exception) {
                        val batchReqEnd = System.currentTimeMillis()
                        Log.e(TAG, "Batch request FAILED in ${batchReqEnd - batchReqStart}ms (attempt $attempt): ${e.message}")
                    }

                    if (!chunkSuccess && attempt < MAX_RETRIES) {
                        delay(RETRY_DELAY_MS)
                    }
                    attempt++
                }

                if (chunkSuccess) {
                    chunk.forEach { devId ->
                        val row = chunkResult[devId]
                        if (row != null) {
                            trySend(row)
                        } else {
                            unresolvedDeviceIds.add(devId)
                        }
                    }
                } else {
                    unresolvedDeviceIds.addAll(chunk)
                }
            }

            // If any chunk failed or returned empty, query individual devices with concurrency control
            if (unresolvedDeviceIds.isNotEmpty()) {
                Log.w(TAG, "Falling back to per-device individual queries for ${unresolvedDeviceIds.size} devices")
                val semaphore = Semaphore(2)
                unresolvedDeviceIds.forEach { devId ->
                    semaphore.withPermit {
                        val devName = viewModel.devices.value.find { it.id == devId }?.name ?: "Device #$devId"
                        val devStart = System.currentTimeMillis()
                        Log.d(TAG, "[Device #$devId ($devName)] Request started at $devStart")

                        var row: VehicleComparisonRow? = null
                        var devAttempt = 0
                        while (devAttempt <= MAX_RETRIES && row == null) {
                            try {
                                row = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                                    viewModel.queryFleetComparisonRowFast(devId, periodType)
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "[Device #$devId] Error on attempt $devAttempt: ${e.message}")
                                row = null
                            }
                            if (row == null && devAttempt < MAX_RETRIES) {
                                delay(RETRY_DELAY_MS)
                            }
                            devAttempt++
                        }

                        val devEnd = System.currentTimeMillis()
                        val devDurationMs = devEnd - devStart
                        val isSuccess = row != null && !row.failed
                        Log.i(TAG, "[Device #$devId ($devName)] Finished in ${devDurationMs}ms (Success: $isSuccess, Attempts: $devAttempt)")

                        trySend(row ?: VehicleComparisonRow(deviceId = devId, deviceName = devName, failed = true))
                    }
                }
            }

            val totalDurationMs = System.currentTimeMillis() - streamStartTime
            Log.i(TAG, "Fleet comparison stream completed in ${totalDurationMs}ms for ${deviceIds.size} vehicles")
        }

        awaitClose { job.cancel() }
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

