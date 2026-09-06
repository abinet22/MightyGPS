package com.example.data.model

data class VehicleComparisonRow(
    val deviceId: Long,
    val deviceName: String,
    val totalDistanceKm: Double = 0.0,
    val avgSpeedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val idleDurationMs: Long = 0L,
    val movingDurationMs: Long = 0L,
    val stopCount: Int = 0,
    val speedingViolations: Int = 0,
    val fuelLiters: Double = 0.0,
    val engineHoursMs: Long = 0L,
    val isLoading: Boolean = false,
    val failed: Boolean = false
)

data class FleetComparisonReport(
    val periodType: PeriodType,
    val fromUtc: String = "",
    val toUtc: String = "",
    val rows: List<VehicleComparisonRow> = emptyList()
) {
    val fleetTotalDistanceKm: Double get() = rows.sumOf { it.totalDistanceKm }
    val fleetTotalViolations: Int get() = rows.sumOf { it.speedingViolations }
    val fleetAvgSpeedKmh: Double
        get() {
            val moving = rows.filter { it.movingDurationMs > 0 }
            return if (moving.isEmpty()) 0.0 else moving.sumOf { it.avgSpeedKmh } / moving.size
        }
    val mostDistanceRow: VehicleComparisonRow? get() = rows.maxByOrNull { it.totalDistanceKm }
    val mostEfficientRow: VehicleComparisonRow?
        get() = rows.filter { it.fuelLiters > 0 && it.totalDistanceKm > 0 }
            .minByOrNull { it.fuelLiters / it.totalDistanceKm }
    val mostViolationsRow: VehicleComparisonRow? get() = rows.maxByOrNull { it.speedingViolations }
}

enum class ComparisonSortField {
    DISTANCE, AVG_SPEED, MAX_SPEED, VIOLATIONS, FUEL, IDLE
}
