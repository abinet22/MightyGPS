package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ComparisonSortField
import com.example.data.model.Device
import com.example.data.model.PeriodType
import com.example.data.model.Position
import com.example.data.model.VehicleComparisonRow
import com.example.ui.theme.MC
import com.example.ui.viewmodel.TraccarViewModel
import com.example.util.FleetComparisonManager
import com.example.util.UnitFormatter
import com.example.util.generateFleetComparisonPdf
import com.example.util.sharePdfReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * FleetComparisonScreen provides:
 * 1. Fleet Summary Card at the top displaying total active devices & aggregate distance across the selected group.
 * 2. Multi-device selection chips with Select All / Clear All toggles.
 * 3. Side-by-side comparison table showing vehicle name, last position, speed, and real-time status.
 * 4. Comprehensive metric comparison (Historical trips, distance, average speed, violations, export to CSV / PDF).
 */
@Composable
fun FleetComparisonScreen(
    viewModel: TraccarViewModel,
    devices: List<Device>,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isMetric = viewModel.sessionManager.unitSystem == "metric"
    val realtimePositions by viewModel.realtimePositions.collectAsState()

    var selectedDeviceIds by remember(devices) { mutableStateOf(devices.map { it.id }.toSet()) }
    var periodType by remember { mutableStateOf(PeriodType.WEEKLY) }
    var sortField by remember { mutableStateOf(ComparisonSortField.DISTANCE) }
    val rows = remember { mutableStateListOf<VehicleComparisonRow>() }
    var isRunning by remember { mutableStateOf(false) }
    var isDetailFetching by remember { mutableStateOf(false) }
    var completedCount by remember { mutableStateOf(0) }
    var viewMode by remember { mutableStateOf(0) } // 0: Live Telemetry Table, 1: Historical Comparison

    // Immediately prune deselected vehicles from rows to keep table and exports consistent
    LaunchedEffect(selectedDeviceIds) {
        rows.removeAll { row -> !selectedDeviceIds.contains(row.deviceId) }
    }

    val selectedDevices = remember(devices, selectedDeviceIds) {
        devices.filter { selectedDeviceIds.contains(it.id) }
    }

    val selectedActiveCount = remember(selectedDevices) {
        selectedDevices.count { it.status.equals("online", ignoreCase = true) }
    }

    val aggregateDistanceKm by remember(selectedDeviceIds, rows) {
        derivedStateOf {
            rows.filter { selectedDeviceIds.contains(it.deviceId) }.sumOf { it.totalDistanceKm }
        }
    }

    val sortedRows by remember(sortField, rows.toList()) {
        derivedStateOf {
            when (sortField) {
                ComparisonSortField.DISTANCE -> rows.sortedByDescending { it.totalDistanceKm }
                ComparisonSortField.AVG_SPEED -> rows.sortedByDescending { it.avgSpeedKmh }
                ComparisonSortField.MAX_SPEED -> rows.sortedByDescending { it.maxSpeedKmh }
                ComparisonSortField.VIOLATIONS -> rows.sortedByDescending { it.speedingViolations }
                ComparisonSortField.FUEL -> rows.sortedByDescending { it.fuelLiters }
                ComparisonSortField.IDLE -> rows.sortedByDescending { it.idleDurationMs }
            }
        }
    }

    fun runComparison() {
        if (selectedDeviceIds.isEmpty()) {
            viewModel.triggerFeedback("Select at least one vehicle to compare")
            return
        }
        rows.clear()
        completedCount = 0
        isRunning = true
        scope.launch {
            try {
                FleetComparisonManager.generateStream(viewModel, selectedDeviceIds.toList(), periodType)
                    .collect { row ->
                        rows.add(row)
                        completedCount++
                        if (completedCount >= selectedDeviceIds.size) {
                            isRunning = false
                        }
                    }
            } finally {
                isRunning = false
            }

            // Automate background detail fetching (stops, alarms, idle duration)
            if (rows.isNotEmpty()) {
                isDetailFetching = true
                val snapshot = rows.toList()
                for (row in snapshot) {
                    if (row.speedingViolations < 0 || row.stopCount < 0) {
                        try {
                            val detail = viewModel.queryFleetComparisonRowDetail(row.deviceId, periodType)
                            val idx = rows.indexOfFirst { it.deviceId == row.deviceId }
                            if (idx >= 0) {
                                rows[idx] = detail
                            }
                        } catch (_: Exception) {
                            // Keep fast row
                        }
                    }
                }
                isDetailFetching = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // Top Bar (if back navigation requested)
        if (onBack != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = MC.TextPrimary)
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Fleet Comparison",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MC.TextPrimary
                )
            }
        } else {
            Text(
                text = "Fleet Comparison",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MC.TextPrimary
            )
            Text(
                text = "Side-by-side comparison of device positions, speeds, status, and aggregate metrics.",
                style = MaterialTheme.typography.bodySmall,
                color = MC.TextSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
            )
        }

        // ==========================================
        // 1. FLEET SUMMARY CARD AT THE TOP
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(containerColor = MC.Surface1),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.DirectionsCar,
                            contentDescription = null,
                            tint = MC.AccentCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Fleet Summary",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MC.TextPrimary
                        )
                    }
                    Surface(
                        color = MC.Surface2,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = "${selectedDeviceIds.size} Selected",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MC.AccentPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Total Active Devices metric
                    Surface(
                        modifier = Modifier.weight(1f),
                        color = MC.Surface2,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Total Active Devices",
                                style = MaterialTheme.typography.labelSmall,
                                color = MC.TextSecondary
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "$selectedActiveCount",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MC.StatusOnline
                                )
                                Text(
                                    text = " / ${selectedDevices.size} active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MC.TextTertiary,
                                    modifier = Modifier.padding(bottom = 2.dp, start = 4.dp)
                                )
                            }
                        }
                    }

                    // Aggregate Distance across selected group
                    Surface(
                        modifier = Modifier.weight(1f),
                        color = MC.Surface2,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Aggregate Distance",
                                style = MaterialTheme.typography.labelSmall,
                                color = MC.TextSecondary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (rows.isNotEmpty()) {
                                    UnitFormatter.distance(aggregateDistanceKm, isMetric)
                                } else {
                                    "Tap Compare"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (rows.isNotEmpty()) MC.AccentPrimary else MC.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // ==========================================
        // 2. MULTI-DEVICE SELECTION CARD
        // ==========================================
        Card(
            colors = CardDefaults.cardColors(containerColor = MC.Surface1),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Select Devices (${selectedDeviceIds.size}/${devices.size})",
                        color = MC.TextPrimary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = {
                        selectedDeviceIds = if (selectedDeviceIds.size == devices.size) emptySet() else devices.map { it.id }.toSet()
                    }) {
                        Text(
                            text = if (selectedDeviceIds.size == devices.size) "Clear All" else "Select All",
                            color = MC.AccentPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    devices.forEach { dev ->
                        val selected = selectedDeviceIds.contains(dev.id)
                        val isOnline = dev.status.equals("online", ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedDeviceIds = if (selected) selectedDeviceIds - dev.id else selectedDeviceIds + dev.id
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(
                                            if (isOnline) MC.StatusOnline else MC.StatusOffline,
                                            CircleShape
                                        )
                                )
                            },
                            label = { Text(dev.name, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MC.AccentPrimary,
                                selectedLabelColor = MC.TextPrimary,
                                containerColor = MC.Surface2,
                                labelColor = MC.TextSecondary
                            ),
                            border = null,
                            shape = RoundedCornerShape(8.dp)
                        )
                    }
                }
            }
        }

        // ==========================================
        // 3. VIEW MODE TOGGLE (LIVE TELEMETRY TABLE vs HISTORICAL METRICS)
        // ==========================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clickable { viewMode = 0 },
                color = if (viewMode == 0) MC.AccentPrimary else MC.Surface1,
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.TableChart,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (viewMode == 0) MC.TextPrimary else MC.TextSecondary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Live Table",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (viewMode == 0) MC.TextPrimary else MC.TextSecondary
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clickable { viewMode = 1 },
                color = if (viewMode == 1) MC.AccentPrimary else MC.Surface1,
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Timeline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (viewMode == 1) MC.TextPrimary else MC.TextSecondary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Trip History",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (viewMode == 1) MC.TextPrimary else MC.TextSecondary
                    )
                }
            }
        }

        // ==========================================
        // 4. MAIN CONTENT
        // ==========================================
        if (selectedDevices.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.CompareArrows,
                        contentDescription = null,
                        tint = MC.TextTertiary,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Select one or more devices to compare",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MC.TextSecondary
                    )
                }
            }
        } else if (viewMode == 0) {
            // SIDE-BY-SIDE LIVE TABLE
            Card(
                colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Table Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MC.Surface2)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Vehicle",
                            modifier = Modifier.weight(1.3f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MC.TextPrimary
                        )
                        Text(
                            text = "Last Position",
                            modifier = Modifier.weight(1.8f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MC.TextPrimary
                        )
                        Text(
                            text = "Speed",
                            modifier = Modifier.weight(1.0f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MC.TextPrimary,
                            textAlign = TextAlign.End
                        )
                        Text(
                            text = "Status",
                            modifier = Modifier.weight(1.0f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MC.TextPrimary,
                            textAlign = TextAlign.End
                        )
                    }

                    HorizontalDivider(color = MC.Surface3, thickness = 1.dp)

                    // Table Rows
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(selectedDevices, key = { it.id }) { device ->
                            val pos = realtimePositions[device.id]
                            val isOnline = device.status.equals("online", ignoreCase = true)
                            val speedValue = pos?.let {
                                if (isMetric) it.speedKmh else it.speedMph
                            } ?: 0.0

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Vehicle Name + UniqueId
                                Column(modifier = Modifier.weight(1.3f)) {
                                    Text(
                                        text = device.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MC.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = device.category ?: device.uniqueId,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MC.TextTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // Last Position (Address or Lat/Lng)
                                Column(modifier = Modifier.weight(1.8f)) {
                                    if (pos != null) {
                                        Text(
                                            text = pos.address ?: String.format(java.util.Locale.US, "%.4f, %.4f", pos.latitude, pos.longitude),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MC.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = String.format(java.util.Locale.US, "%.4f, %.4f", pos.latitude, pos.longitude),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MC.TextTertiary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    } else {
                                        Text(
                                            text = "No fix yet",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MC.TextTertiary
                                        )
                                    }
                                }

                                // Speed
                                Column(
                                    modifier = Modifier.weight(1.0f),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text(
                                        text = UnitFormatter.speed(speedValue, isMetric),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (speedValue > 5.0) MC.AccentPrimary else MC.TextSecondary,
                                        textAlign = TextAlign.End
                                    )
                                }

                                // Status Badge
                                Column(
                                    modifier = Modifier.weight(1.0f),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Surface(
                                        color = (if (isOnline) MC.StatusOnline else MC.StatusOffline).copy(alpha = 0.15f),
                                        shape = RoundedCornerShape(6.dp),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            (if (isOnline) MC.StatusOnline else MC.StatusOffline).copy(alpha = 0.5f)
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .background(
                                                        if (isOnline) MC.StatusOnline else MC.StatusOffline,
                                                        CircleShape
                                                    )
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = if (isOnline) "Online" else "Offline",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isOnline) MC.StatusOnline else MC.StatusOffline
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = MC.Surface2, thickness = 0.5.dp)
                        }
                    }
                }
            }
        } else {
            // HISTORICAL TRIP METRICS COMPARISON
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                // Period + Generate Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Reporting Period", color = MC.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(PeriodType.DAILY to "Today", PeriodType.WEEKLY to "Weekly", PeriodType.MONTHLY to "Monthly").forEach { (p, label) ->
                                val active = periodType == p
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(if (active) MC.StatusOnline else MC.Surface2, RoundedCornerShape(8.dp))
                                        .clickable { periodType = p }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label,
                                        color = if (active) MC.TextPrimary else MC.TextSecondary,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { runComparison() },
                            enabled = !isRunning,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MC.AccentPrimary),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MC.TextPrimary, strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Comparing... ($completedCount/${selectedDeviceIds.size})", color = MC.TextPrimary, style = MaterialTheme.typography.labelSmall)
                            } else {
                                Icon(Icons.Default.CompareArrows, contentDescription = null, tint = MC.TextPrimary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Calculate Aggregate Metrics", color = MC.TextPrimary, fontWeight = FontWeight.Bold)
                            }
                        }

                        var isTestingBatchApi by remember { mutableStateOf(false) }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isTestingBatchApi = true
                                    val testIds = if (selectedDeviceIds.isNotEmpty()) selectedDeviceIds.take(3).toList() else listOf(1L, 2L, 3L)
                                    val (ok, logMsg) = viewModel.repository.testBatchApiCapability(testIds)
                                    viewModel.triggerFeedback(logMsg)
                                    isTestingBatchApi = false
                                }
                            },
                            enabled = !isTestingBatchApi && !isRunning,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MC.AccentSecondary),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isTestingBatchApi) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), color = MC.AccentSecondary, strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("Testing Server...", color = MC.AccentSecondary, style = MaterialTheme.typography.labelSmall)
                            } else {
                                Icon(Icons.Default.Speed, contentDescription = null, tint = MC.AccentSecondary, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Test Traccar Batch Support (Logcat & Status)", color = MC.AccentSecondary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (isRunning) {
                            Spacer(Modifier.height(8.dp))
                            val progress = if (selectedDeviceIds.isNotEmpty()) completedCount.toFloat() / selectedDeviceIds.size.toFloat() else 0f
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                                color = MC.AccentPrimary,
                                trackColor = MC.Surface2,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Loading summaries: $completedCount of ${selectedDeviceIds.size} vehicles...",
                                color = MC.TextSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        } else if (isDetailFetching) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = MC.StatusOnline,
                                trackColor = MC.Surface2,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Enhancing report with stops & safety telemetry in background...",
                                color = MC.StatusOnline,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }

                if (rows.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))

                    // Sort Chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            ComparisonSortField.DISTANCE to "Distance",
                            ComparisonSortField.AVG_SPEED to "Avg Speed",
                            ComparisonSortField.MAX_SPEED to "Max Speed",
                            ComparisonSortField.VIOLATIONS to "Violations",
                            ComparisonSortField.FUEL to "Fuel",
                            ComparisonSortField.IDLE to "Idle"
                        ).forEach { (field, label) ->
                            FilterChip(
                                selected = sortField == field,
                                onClick = { sortField = field },
                                label = { Text("Sort: $label", style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MC.AccentPrimary,
                                    selectedLabelColor = MC.TextPrimary,
                                    containerColor = MC.Surface2,
                                    labelColor = MC.TextSecondary
                                ),
                                border = null,
                                shape = RoundedCornerShape(8.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Export actions
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    val uri = withContext(Dispatchers.IO) {
                                        // Export with fully loaded rows snapshot, resolving any pending details
                                        val exportRows = sortedRows.map { row ->
                                            if (row.speedingViolations < 0 || row.stopCount < 0) {
                                                try {
                                                    viewModel.queryFleetComparisonRowDetail(row.deviceId, periodType)
                                                } catch (_: Exception) {
                                                    row
                                                }
                                            } else {
                                                row
                                            }
                                        }
                                        val csv = FleetComparisonManager.buildCsv(exportRows, isMetric)
                                        val file = File(context.cacheDir, "fleet_comparison.csv")
                                        FileOutputStream(file).use { it.write(csv.toByteArray()) }
                                        androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                                    }
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/csv"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Export CSV"))
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MC.Surface2),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, tint = MC.TextPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export CSV", color = MC.TextPrimary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    val pdfFile = withContext(Dispatchers.IO) {
                                        val exportRows = sortedRows.map { row ->
                                            if (row.speedingViolations < 0 || row.stopCount < 0) {
                                                try {
                                                    viewModel.queryFleetComparisonRowDetail(row.deviceId, periodType)
                                                } catch (_: Exception) {
                                                    row
                                                }
                                            } else {
                                                row
                                            }
                                        }
                                        generateFleetComparisonPdf(context, periodType.name, exportRows, isMetric)
                                    }
                                    if (pdfFile != null) sharePdfReport(context, pdfFile, "Fleet")
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MC.StatusOnline),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.List, contentDescription = null, tint = MC.TextPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export PDF", color = MC.TextPrimary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Structured Side-by-Side Comparison Table (Horizontally Scrollable)
                    val tableScrollState = rememberScrollState()
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(tableScrollState)
                        ) {
                            // Table Header Row
                            Row(
                                modifier = Modifier
                                    .background(MC.Surface2)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Vehicle",
                                    modifier = Modifier.width(130.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary
                                )
                                Text(
                                    text = "Distance",
                                    modifier = Modifier.width(95.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                                Text(
                                    text = "Avg Speed",
                                    modifier = Modifier.width(90.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                                Text(
                                    text = "Max Speed",
                                    modifier = Modifier.width(90.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                                Text(
                                    text = "Moving",
                                    modifier = Modifier.width(85.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                                Text(
                                    text = "Idle Time",
                                    modifier = Modifier.width(85.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                                Text(
                                    text = "Stops",
                                    modifier = Modifier.width(75.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                                Text(
                                    text = "Violations",
                                    modifier = Modifier.width(85.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                                Text(
                                    text = "Fuel (L)",
                                    modifier = Modifier.width(80.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MC.TextPrimary,
                                    textAlign = TextAlign.End
                                )
                            }

                            HorizontalDivider(color = MC.Surface3, thickness = 1.dp)

                            // Table Data Rows
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(vertical = 4.dp)
                            ) {
                                items(sortedRows, key = { it.deviceId }) { row ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (row.speedingViolations < 0 || row.stopCount < 0) {
                                                    scope.launch {
                                                        val detail = viewModel.queryFleetComparisonRowDetail(row.deviceId, periodType)
                                                        val idx = rows.indexOfFirst { it.deviceId == row.deviceId }
                                                        if (idx >= 0) rows[idx] = detail
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 14.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Vehicle Name Column
                                        Column(modifier = Modifier.width(130.dp)) {
                                            Text(
                                                text = row.deviceName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MC.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (row.failed) {
                                                Text(
                                                    text = "Sync error",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MC.StatusOffline
                                                )
                                            }
                                        }

                                        // Distance Column
                                        Text(
                                            text = UnitFormatter.distance(row.totalDistanceKm, isMetric),
                                            modifier = Modifier.width(95.dp),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MC.AccentPrimary,
                                            textAlign = TextAlign.End
                                        )

                                        // Avg Speed Column
                                        Text(
                                            text = UnitFormatter.speed(row.avgSpeedKmh, isMetric),
                                            modifier = Modifier.width(90.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MC.TextSecondary,
                                            textAlign = TextAlign.End
                                        )

                                        // Max Speed Column
                                        Text(
                                            text = UnitFormatter.speed(row.maxSpeedKmh, isMetric),
                                            modifier = Modifier.width(90.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (row.maxSpeedKmh > 100) FontWeight.Bold else FontWeight.Normal,
                                            color = if (row.maxSpeedKmh > 100) MC.StatusOffline else MC.TextSecondary,
                                            textAlign = TextAlign.End
                                        )

                                        // Moving Duration
                                        Text(
                                            text = com.example.util.TelemetrySanitizerService.formatDurationCompact(row.movingDurationMs),
                                            modifier = Modifier.width(85.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MC.TextSecondary,
                                            textAlign = TextAlign.End
                                        )

                                        // Idle Duration
                                        Text(
                                            text = com.example.util.TelemetrySanitizerService.formatDurationCompact(row.idleDurationMs),
                                            modifier = Modifier.width(85.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MC.TextSecondary,
                                            textAlign = TextAlign.End
                                        )

                                        // Stops
                                        Text(
                                            text = if (row.stopCount < 0) "…" else row.stopCount.toString(),
                                            modifier = Modifier.width(75.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (row.stopCount < 0) MC.TextTertiary else MC.TextPrimary,
                                            textAlign = TextAlign.End
                                        )

                                        // Violations
                                        Text(
                                            text = if (row.speedingViolations < 0) "…" else row.speedingViolations.toString(),
                                            modifier = Modifier.width(85.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (row.speedingViolations > 0) FontWeight.Bold else FontWeight.Normal,
                                            color = if (row.speedingViolations < 0) MC.TextTertiary else if (row.speedingViolations > 0) MC.StatusOffline else MC.TextSecondary,
                                            textAlign = TextAlign.End
                                        )

                                        // Fuel
                                        Text(
                                            text = String.format(java.util.Locale.US, "%.1f", row.fuelLiters),
                                            modifier = Modifier.width(80.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MC.TextSecondary,
                                            textAlign = TextAlign.End
                                        )
                                    }
                                    HorizontalDivider(color = MC.Surface2, thickness = 0.5.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
