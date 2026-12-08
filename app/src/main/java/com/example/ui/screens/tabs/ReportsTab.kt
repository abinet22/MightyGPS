package com.example.ui.screens.tabs

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.Device
import com.example.ui.screens.components.CombinedReportSection
import com.example.ui.screens.components.CustomDateTimeRangeCard
import com.example.ui.screens.components.DailyBreakdownTable
import com.example.ui.screens.components.DailyTrendBarChart
import com.example.ui.screens.components.EmptyStateView
import com.example.ui.screens.components.EventsReportSection
import com.example.ui.screens.components.GeofencesReportSection
import com.example.ui.screens.components.MetricBox
import com.example.ui.screens.components.MonthlyReportModeChooserCard
import com.example.ui.screens.components.MonthlyStatusHeaderBar
import com.example.ui.screens.components.PositionsReportSection
import com.example.ui.screens.components.ReportAnomalyBanner
import com.example.ui.screens.components.ReportSkeletonLoader
import com.example.ui.screens.components.ReportTypeSelectorBar
import com.example.ui.screens.components.StopsReportSection
import com.example.ui.screens.components.TelemetryChartReportSection
import com.example.ui.screens.components.TripsReportSection
import com.example.ui.theme.MC
import com.example.ui.viewmodel.TraccarViewModel
import com.example.util.ReportType
import com.example.util.TelemetrySanitizerService
import com.example.util.UnitFormatter
import com.example.util.generatePdfReport
import com.example.util.rememberReportState
import com.example.util.sharePdfReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ReportsTab(
    viewModel: TraccarViewModel,
    devices: List<Device>,
    appLanguage: String,
    modifier: Modifier = Modifier,
    onViewPlayback: (Long) -> Unit = {},
    onViewCustomPlayback: ((Long, Long, Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val geofences by viewModel.geofences.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = if (appLanguage == "am") "የተሽከርካሪ እና የፍሊት ታሪካዊ ሪፖርቶች" else "FLEET & ASSET TELEMETRICS REPORTS",
            style = MaterialTheme.typography.titleMedium,
            color = MC.TextPrimary,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(
            text = if (appLanguage == "am") "ዛሬ፣ ሳምንታዊ፣ ወርሃዊ እና ብጁ የጊዜ ሪፖርቶችን ያመንጩ።" else "Generate Today, Weekly, selective Monthly, and Custom Date/Time telematics reports.",
            style = MaterialTheme.typography.bodySmall,
            color = MC.TextSecondary,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        var selectedAssetForReport by remember { mutableStateOf<Long?>(devices.firstOrNull()?.id) }
        var reportTimeframeType by remember { mutableStateOf("Today") }
        var selectedReportType by remember { mutableStateOf(ReportType.SUMMARY) }

        val reportState = rememberReportState(viewModel, scope)
        val isMonthly = reportTimeframeType == "Monthly"
        val isCustom = reportTimeframeType == "Custom"
        val customRangeDisplay = TelemetrySanitizerService.formatCustomRangeLabel(
            reportState.customStartMillis,
            reportState.customEndMillis
        )
        val effectiveTimeframeLabel = if (isCustom) "Custom ($customRangeDisplay)" else reportTimeframeType

        val triggerTimeframeSelection: (Long, String) -> Unit = { devId, timeframe ->
            when (timeframe) {
                "Monthly" -> reportState.prepareMonthlyMode(devId)
                "Custom" -> reportState.prepareCustomMode(devId)
                else -> {
                    reportState.load(devId, timeframe) {
                        viewModel.triggerFeedback(
                            "Report compiled for $timeframe: ${reportState.trips.size} trips, ${reportState.stops.size} stops, ${reportState.events.size} events"
                        )
                    }
                }
            }
        }

        // Lazy-load raw positions if user selects Positions on Today/Weekly/Past *h or loaded Custom
        LaunchedEffect(selectedAssetForReport, reportTimeframeType, selectedReportType, reportState.hasLoadedCustomReport) {
            val devId = selectedAssetForReport ?: return@LaunchedEffect
            if (!isMonthly &&
                (!isCustom || reportState.hasLoadedCustomReport) &&
                selectedReportType == ReportType.POSITIONS &&
                reportState.currentDeviceId == devId &&
                reportState.currentTimeframe == reportTimeframeType &&
                !reportState.isReportTypeLoaded(ReportType.POSITIONS, reportTimeframeType)
            ) {
                reportState.loadPositionsIfNeeded(devId, reportTimeframeType)
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MC.Surface1),
            shape = RoundedCornerShape(12.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // 1. Asset Selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (appLanguage == "am") "ተሽከርካሪ ይምረጡ" else "Select Fleet Asset",
                        style = MaterialTheme.typography.titleSmall,
                        color = MC.TextPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        devices.forEach { dev ->
                            val active = selectedAssetForReport == dev.id
                            FilterChip(
                                selected = active,
                                onClick = {
                                    if (selectedAssetForReport != dev.id) {
                                        selectedAssetForReport = dev.id
                                        triggerTimeframeSelection(dev.id, reportTimeframeType)
                                    }
                                },
                                label = { Text(dev.name, style = MaterialTheme.typography.labelSmall, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MC.AccentPrimary,
                                    selectedLabelColor = MC.TextPrimary,
                                    containerColor = MC.Surface2,
                                    labelColor = MC.TextSecondary
                                ),
                                border = null,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }

                // 2. Primary Timeframe Presets (Today, Weekly, Monthly, Custom)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (appLanguage == "am") "የሪፖርት የጊዜ ገደብ" else "Report Time Window",
                        style = MaterialTheme.typography.titleSmall,
                        color = MC.TextPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MC.Surface0, RoundedCornerShape(8.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val primaryOptions = listOf(
                            "Today" to (if (appLanguage == "am") "ዛሬ" else "Today"),
                            "Weekly" to (if (appLanguage == "am") "ሳምንታዊ" else "Weekly"),
                            "Monthly" to (if (appLanguage == "am") "ወርሃዊ" else "Monthly"),
                            "Custom" to (if (appLanguage == "am") "ብጁ" else "Custom")
                        )
                        primaryOptions.forEach { (key, label) ->
                            val active = reportTimeframeType == key
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .background(if (active) MC.StatusOnline else MC.Surface0, RoundedCornerShape(6.dp))
                                    .clickable {
                                        if (reportTimeframeType != key) {
                                            reportTimeframeType = key
                                            selectedAssetForReport?.let { devId ->
                                                triggerTimeframeSelection(devId, key)
                                            }
                                        }
                                    }
                                    .testTag("reports_tab_timeframe_${key.lowercase(Locale.US)}")
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = if (active) MC.TextPrimary else MC.TextSecondary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // Custom Date & Time Picker Card when Custom timeframe is active
                    if (isCustom) {
                        CustomDateTimeRangeCard(
                            startMillis = reportState.customStartMillis,
                            endMillis = reportState.customEndMillis,
                            onStartMillisChanged = { reportState.customStartMillis = it },
                            onEndMillisChanged = { reportState.customEndMillis = it },
                            isLoading = reportState.isLoading,
                            hasLoaded = reportState.hasLoadedCustomReport,
                            onLoadReports = {
                                val devId = selectedAssetForReport ?: return@CustomDateTimeRangeCard
                                reportState.loadCustomRange(devId) {
                                    viewModel.triggerFeedback("Loaded all reports for $customRangeDisplay")
                                }
                            },
                            showActionButton = false
                        )
                    }

                    // Quick hour chips (preserved unchanged)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Past 3h", "Past 12h", "Past 24h", "Past 72h").forEach { hLabel ->
                            val active = reportTimeframeType == hLabel
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .background(if (active) MC.AccentPrimary else MC.Surface2, RoundedCornerShape(6.dp))
                                    .clickable {
                                        if (reportTimeframeType != hLabel) {
                                            reportTimeframeType = hLabel
                                            selectedAssetForReport?.let { devId ->
                                                triggerTimeframeSelection(devId, hLabel)
                                            }
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(hLabel, color = if (active) MC.TextPrimary else MC.TextSecondary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                // 3. Traccar Report Type Selector (9 Report Modes)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (appLanguage == "am") "የሪፖርት አይነት" else if (isMonthly) "Report Mode (Choose Query Type)" else "Report Type",
                        style = MaterialTheme.typography.titleSmall,
                        color = MC.TextPrimary
                    )
                    ReportTypeSelectorBar(
                        selectedType = selectedReportType,
                        isMonthlyMode = isMonthly,
                        loadedTypes = reportState.loadedReportTypes,
                        reportState = reportState,
                        onSelectType = { type ->
                            selectedReportType = type
                            reportState.selectedReportType = type
                            if (!isMonthly && type == ReportType.REPLAY) {
                                val devId = selectedAssetForReport
                                if (devId != null) {
                                    if (isCustom && onViewCustomPlayback != null) {
                                        onViewCustomPlayback(devId, reportState.customStartMillis, reportState.customEndMillis)
                                    } else {
                                        onViewPlayback(devId)
                                    }
                                }
                            }
                        }
                    )
                }

                val isCustomRangeValid = !isCustom || TelemetrySanitizerService.isValidCustomRange(
                    reportState.customStartMillis,
                    reportState.customEndMillis
                )

                Button(
                    onClick = {
                        val devId = selectedAssetForReport ?: return@Button
                        if (selectedReportType == ReportType.REPLAY) {
                            if (isCustom && onViewCustomPlayback != null) {
                                onViewCustomPlayback(devId, reportState.customStartMillis, reportState.customEndMillis)
                            } else {
                                onViewPlayback(devId)
                            }
                        } else if (isMonthly) {
                            reportState.loadMonthlyReportType(
                                deviceId = devId,
                                reportType = selectedReportType,
                                forceRefresh = true
                            ) {
                                viewModel.triggerFeedback("Loaded Monthly ${selectedReportType.title}")
                            }
                        } else if (isCustom) {
                            reportState.loadCustomRange(devId) {
                                viewModel.triggerFeedback("Loaded all reports for $customRangeDisplay: ${reportState.trips.size} trips, ${reportState.stops.size} stops, ${reportState.events.size} events")
                            }
                        } else {
                            reportState.load(devId, reportTimeframeType) {
                                viewModel.triggerFeedback("Report compiled for $reportTimeframeType: ${reportState.trips.size} trips, ${reportState.stops.size} stops, ${reportState.events.size} events")
                            }
                        }
                    },
                    enabled = selectedAssetForReport != null && !reportState.isLoading && isCustomRangeValid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("reports_tab_generate_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selectedReportType == ReportType.REPLAY) MC.StatusOnline else MC.AccentPrimary
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (reportState.isLoading && !reportState.isCacheHit) {
                        CircularProgressIndicator(color = MC.TextPrimary, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = if (selectedReportType == ReportType.REPLAY) Icons.Default.PlayArrow else Icons.Default.Assessment,
                            contentDescription = null,
                            tint = MC.TextPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                selectedReportType == ReportType.REPLAY -> "Open Route Replay"
                                isMonthly -> "Show Monthly ${selectedReportType.title} Report"
                                isCustom -> "Load All Custom Reports"
                                else -> "Generate $reportTimeframeType Report"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MC.TextPrimary
                        )
                    }
                }
            }
        }

        if (reportState.isLoading && !reportState.isCacheHit) {
            Spacer(modifier = Modifier.height(16.dp))
            ReportSkeletonLoader(
                modifier = Modifier.fillMaxWidth(),
                statusMessage = when {
                    isMonthly -> "Querying Monthly ${selectedReportType.title}..."
                    isCustom -> "Loading all reports for $customRangeDisplay..."
                    else -> null
                }
            )
        }

        var anomalyDismissed by remember(selectedAssetForReport, reportTimeframeType) { mutableStateOf(false) }

        val currentDev = devices.find { it.id == selectedAssetForReport }
        val isMonthlySectionReady = isMonthly && reportState.isReportTypeLoaded(selectedReportType, "Monthly")
        val isCustomSectionReady = isCustom &&
            reportState.hasLoadedCustomReport &&
            reportState.currentDeviceId == selectedAssetForReport &&
            reportState.currentTimeframe == "Custom"
        val isEagerSectionReady = !isMonthly && !isCustom &&
            selectedAssetForReport != null &&
            (reportState.summaries.isNotEmpty() || reportState.trips.isNotEmpty() || reportState.route.isNotEmpty() || reportState.periodReport != null || reportState.isReportTypeLoaded(selectedReportType, reportTimeframeType))

        if (isMonthly && currentDev != null && !reportState.isLoading && (!isMonthlySectionReady || selectedReportType == ReportType.REPLAY)) {
            Spacer(modifier = Modifier.height(16.dp))
            MonthlyReportModeChooserCard(
                deviceName = currentDev.name,
                selectedType = selectedReportType,
                loadedTypes = reportState.loadedReportTypes,
                isLoading = reportState.isLoading,
                onShowSelectedReport = {
                    reportState.loadMonthlyReportType(currentDev.id, selectedReportType) {
                        viewModel.triggerFeedback("Loaded Monthly ${selectedReportType.title} for ${currentDev.name}")
                    }
                },
                onOpenReplay = { onViewPlayback(currentDev.id) }
            )
        } else if ((!reportState.isLoading || reportState.isCacheHit) && currentDev != null && (isMonthlySectionReady || isCustomSectionReady || isEagerSectionReady)) {
            val speedingViolationsCount = reportState.speedingViolationsCount
            val geofenceBreaksCount = reportState.geofenceBreaksCount

            val totalDistKm = reportState.totalDistanceKm
            val avgSpd = reportState.averageSpeedKmh
            val maxSpd = reportState.maxSpeedKmh
            val fuelLiters = reportState.spentFuelLiters
            val engineRuntime = reportState.engineRuntimeFormatted

            Spacer(modifier = Modifier.height(16.dp))

            if (isMonthly) {
                MonthlyStatusHeaderBar(
                    selectedType = selectedReportType,
                    loadedTypes = reportState.loadedReportTypes,
                    isLoading = reportState.isLoading,
                    onRefreshActiveType = {
                        reportState.loadMonthlyReportType(
                            deviceId = currentDev.id,
                            reportType = selectedReportType,
                            forceRefresh = true
                        )
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            // ANOMALY PROMINENT WARNING BANNER
            if (!anomalyDismissed && (speedingViolationsCount > 0 || geofenceBreaksCount > 0)) {
                ReportAnomalyBanner(
                    speedingViolationsCount = speedingViolationsCount,
                    geofenceBreaksCount = geofenceBreaksCount,
                    onViewSafetyTab = {
                        selectedReportType = ReportType.EVENTS
                        reportState.selectedReportType = ReportType.EVENTS
                        if (isMonthly) {
                            reportState.loadMonthlyReportType(currentDev.id, ReportType.EVENTS)
                        }
                    },
                    onDismiss = { anomalyDismissed = true }
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "COMPILED REPORT: ${currentDev.name}",
                        color = MC.AccentPrimary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Mode: ${selectedReportType.title} • Timeframe: $effectiveTimeframeLabel",
                        color = MC.TextSecondary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val isMetric = viewModel.sessionManager.unitSystem == "metric"

            val showAggregateKpis = !isMonthly ||
                selectedReportType == ReportType.SUMMARY ||
                selectedReportType == ReportType.COMBINED ||
                selectedReportType == ReportType.CHART ||
                ReportType.SUMMARY in reportState.loadedReportTypes

            if (showAggregateKpis) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricBox(
                        title = "Distance",
                        value = UnitFormatter.distance(totalDistKm, isMetric),
                        color = MC.AccentPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        title = "Fuel Spent",
                        value = String.format(Locale.US, "%.1f L", fuelLiters),
                        color = MC.StatusOnline,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        title = "Avg Velocity",
                        value = UnitFormatter.speed(avgSpd, isMetric),
                        color = MC.StatusIdle,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricBox(
                        title = "Peak Velocity",
                        value = UnitFormatter.speed(maxSpd, isMetric),
                        color = if (maxSpd > 80.0) MC.StatusOffline else MC.StatusOnline,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        title = "Engine Runtime",
                        value = engineRuntime,
                        color = MC.AccentPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        title = "Trips / Stops",
                        value = "${reportState.trips.size} / ${reportState.stops.size}",
                        color = MC.StatusOnline,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // Action Buttons (Share & Export PDF)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val formattedTotalDist = UnitFormatter.distance(totalDistKm, isMetric)
                val formattedAvgSpd = UnitFormatter.speed(avgSpd, isMetric)
                val formattedMaxSpd = UnitFormatter.speed(maxSpd, isMetric)

                Button(
                    onClick = {
                        val reportText = buildString {
                            appendLine("=========================================")
                            appendLine("       FLEET TELEMATICS REPORT           ")
                            appendLine("=========================================")
                            appendLine("Device Name : ${currentDev.name}")
                            appendLine("IMEI        : ${currentDev.uniqueId}")
                            appendLine("Timeframe   : $effectiveTimeframeLabel (${selectedReportType.title})")
                            appendLine("Generated   : ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())}")
                            appendLine("-----------------------------------------")
                            appendLine("Distance    : $formattedTotalDist")
                            appendLine("Avg Speed   : $formattedAvgSpd")
                            appendLine("Max Speed   : $formattedMaxSpd")
                            appendLine("Fuel Spent  : ${String.format(Locale.US, "%.1f L", fuelLiters)}")
                            appendLine("Engine Hours: $engineRuntime")
                            appendLine("Trips Count : ${reportState.trips.size}")
                            appendLine("Stops Count : ${reportState.stops.size}")
                            appendLine("-----------------------------------------")
                            if (reportState.trips.isNotEmpty()) {
                                appendLine("TRIP BREAKDOWNS:")
                                reportState.trips.forEachIndexed { i, trip ->
                                    appendLine(" Trip #${i + 1} (${trip.timeRangeFormatted}): ${trip.startAddress ?: "Origin"} -> ${trip.endAddress ?: "Destination"}")
                                    appendLine("   Duration: ${trip.durationFormatted} | Distance: ${UnitFormatter.distance(trip.distanceKm, isMetric)} | Driver: ${trip.driverName ?: "N/A"}")
                                }
                            }
                            appendLine("=========================================")
                        }
                        val sendIntent = Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TITLE, "Report - ${currentDev.name}")
                            putExtra(Intent.EXTRA_TEXT, reportText)
                            type = "text/plain"
                        }
                        context.startActivity(Intent.createChooser(sendIntent, "Export Report Text"))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MC.Surface2),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, tint = MC.TextPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share Text", style = MaterialTheme.typography.labelSmall, color = MC.TextPrimary, fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = {
                        scope.launch {
                            val pdfFile = withContext(Dispatchers.Default) {
                                generatePdfReport(
                                    context = context,
                                    device = currentDev,
                                    reportTimeframe = if (isMonthly) "${reportTimeframeType}_${selectedReportType.shortTitle}" else effectiveTimeframeLabel,
                                    totalDistance = formattedTotalDist,
                                    avgSpeed = formattedAvgSpd,
                                    maxSpeed = formattedMaxSpd,
                                    spentFuel = String.format(Locale.US, "%.1f L", fuelLiters),
                                    engineHours = engineRuntime,
                                    speedingViolations = reportState.events.count { it.type == "alarm" || it.attributes.containsKey("alarm") }.toString(),
                                    geofenceBreaks = reportState.events.count { it.type.contains("geofence", ignoreCase = true) }.toString(),
                                    trips = reportState.trips,
                                    stops = reportState.stops,
                                    events = reportState.events
                                )
                            }
                            if (pdfFile != null) {
                                sharePdfReport(context, pdfFile, currentDev.name)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MC.StatusOnline),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.List, contentDescription = null, tint = MC.TextPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export PDF", style = MaterialTheme.typography.labelSmall, color = MC.TextPrimary, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            when (selectedReportType) {
                ReportType.TRIPS -> {
                    TripsReportSection(
                        trips = reportState.trips,
                        isMetric = isMetric,
                        timeframeLabel = effectiveTimeframeLabel
                    )
                }
                ReportType.STOPS -> {
                    StopsReportSection(
                        stops = reportState.stops,
                        timeframeLabel = effectiveTimeframeLabel
                    )
                }
                ReportType.EVENTS -> {
                    EventsReportSection(
                        events = reportState.events,
                        timeframeLabel = effectiveTimeframeLabel
                    )
                }
                ReportType.GEOFENCES -> {
                    GeofencesReportSection(
                        events = reportState.events,
                        geofences = geofences,
                        timeframeLabel = effectiveTimeframeLabel
                    )
                }
                ReportType.POSITIONS -> {
                    PositionsReportSection(
                        positions = reportState.route,
                        isMetric = isMetric,
                        timeframeLabel = effectiveTimeframeLabel
                    )
                }
                ReportType.CHART -> {
                    TelemetryChartReportSection(
                        dailyBreakdown = reportState.periodReport?.dailyBreakdown.orEmpty(),
                        positions = reportState.route,
                        isMetric = isMetric,
                        timeframeLabel = effectiveTimeframeLabel
                    )
                }
                ReportType.COMBINED -> {
                    CombinedReportSection(
                        reportState = reportState,
                        deviceName = currentDev.name,
                        isMetric = isMetric,
                        timeframeLabel = effectiveTimeframeLabel
                    )
                }
                else -> {
                    if (reportState.periodReport != null && reportState.periodReport!!.dailyBreakdown.isNotEmpty()) {
                        DailyTrendBarChart(
                            dailyBreakdown = reportState.periodReport!!.dailyBreakdown,
                            isMetric = isMetric
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    Text("Executive Telematics Summary", color = MC.TextPrimary, style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(6.dp))

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Fleet Asset", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                                Text(currentDev.name, color = MC.TextPrimary, style = MaterialTheme.typography.titleSmall)
                            }
                            HorizontalDivider(color = MC.Surface3)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Logged Trips", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = if (isMonthly && ReportType.TRIPS !in reportState.loadedReportTypes) "Tap Trips to query" else "${reportState.trips.size} completed",
                                    color = MC.AccentPrimary,
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            HorizontalDivider(color = MC.Surface3)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Stops & Parked Periods", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = if (isMonthly && ReportType.STOPS !in reportState.loadedReportTypes) "Tap Stops to query" else "${reportState.stops.size} logged",
                                    color = MC.StatusOnline,
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            HorizontalDivider(color = MC.Surface3)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Safety Alerts & Geofences", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = if (isMonthly && ReportType.EVENTS !in reportState.loadedReportTypes) "Tap Events to query" else "${reportState.events.size} alerts",
                                    color = if (reportState.events.isNotEmpty()) MC.StatusOffline else MC.StatusOnline,
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                        }
                    }

                    if (reportState.periodReport != null && reportState.periodReport!!.dailyBreakdown.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        DailyBreakdownTable(
                            dailyBreakdown = reportState.periodReport!!.dailyBreakdown,
                            isMetric = isMetric
                        )
                    }

                    if (reportState.trips.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Latest Trip Highlight", color = MC.TextPrimary, style = MaterialTheme.typography.titleSmall)
                        val latestTrip = reportState.trips.first()
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MC.Surface2),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${latestTrip.startAddress ?: "Origin"} -> ${latestTrip.endAddress ?: "Destination"}", color = MC.TextPrimary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    Text(latestTrip.durationFormatted, color = MC.StatusOnline, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                                Text("Distance: ${UnitFormatter.distance(latestTrip.distanceKm, isMetric)} • Avg Speed: ${UnitFormatter.speed(latestTrip.averageSpeedKmh, isMetric)}", color = MC.TextSecondary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        } else if (selectedAssetForReport != null && !reportState.isLoading) {
            EmptyStateView(
                icon = Icons.Default.Assessment,
                title = if (isCustom) "Select Custom Date & Time" else "No report generated",
                subtitle = if (isCustom) {
                    "Pick a Start and End date & time above, then tap 'Load All Custom Reports' to view Summary, Trips, Stops, Events, Geofences, Positions, Chart, and Combined reports."
                } else if (appLanguage == "am") {
                    "ለተመረጠው የጊዜ ገደብ የተመዘገበ መረጃ አልተገኘም። ሪፖርቱን ለማምጣት 'ሪፖርት አውጣ' የሚለውን ይጫኑ።"
                } else {
                    "No telematics data or route records found for the selected timeframe. Tap Generate to fetch."
                },
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}
