package com.example.ui.screens.components

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.Device
import com.example.data.model.Position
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
fun DeviceReportPage(
    viewModel: TraccarViewModel,
    device: Device,
    position: Position?,
    appLanguage: String,
    onBack: () -> Unit,
    onViewOnMap: () -> Unit,
    onViewPlayback: () -> Unit,
    onViewCustomPlayback: ((Long, Long) -> Unit)? = null
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isMetric = viewModel.sessionManager.unitSystem == "metric"
    val geofences by viewModel.geofences.collectAsState()

    var reportTimeframe by remember { mutableStateOf("Today") }
    var selectedReportType by remember { mutableStateOf(ReportType.SUMMARY) }
    val reportState = rememberReportState(viewModel, coroutineScope)
    var anomalyDismissed by remember(device.id, reportTimeframe) { mutableStateOf(false) }

    val isMonthly = reportTimeframe == "Monthly"
    val isCustom = reportTimeframe == "Custom"
    val customRangeDisplay = TelemetrySanitizerService.formatCustomRangeLabel(
        reportState.customStartMillis,
        reportState.customEndMillis
    )
    val effectiveTimeframeLabel = if (isCustom) "Custom ($customRangeDisplay)" else reportTimeframe

    // Fetch eagerly for Today & Weekly; switch cleanly to selective report-mode chooser for Monthly or date/time picker for Custom
    LaunchedEffect(device.id, reportTimeframe) {
        when (reportTimeframe) {
            "Monthly" -> reportState.prepareMonthlyMode(device.id)
            "Custom" -> reportState.prepareCustomMode(device.id)
            else -> reportState.load(device.id, reportTimeframe)
        }
    }

    // Keep Positions lazy-loaded on demand when user selects Positions tab in Today/Weekly or after Custom is loaded
    LaunchedEffect(device.id, reportTimeframe, selectedReportType, reportState.hasLoadedCustomReport) {
        if (!isMonthly &&
            (!isCustom || reportState.hasLoadedCustomReport) &&
            selectedReportType == ReportType.POSITIONS &&
            !reportState.isReportTypeLoaded(ReportType.POSITIONS, reportTimeframe)
        ) {
            reportState.loadPositionsIfNeeded(device.id, reportTimeframe)
        }
    }

    val isActiveSectionLoaded = reportState.isReportTypeLoaded(selectedReportType, reportTimeframe)
    val showPendingMonthlyChooser = isMonthly && !isActiveSectionLoaded && !(reportState.isLoading && !reportState.isCacheHit)
    val showPendingCustomPrompt = isCustom && !reportState.hasLoadedCustomReport && !(reportState.isLoading && !reportState.isCacheHit)

    val totalDistance = if (reportState.isLoading && !reportState.isCacheHit) "--" else reportState.formattedTotalDistance(isMetric)
    val avgSpeed = if (reportState.isLoading && !reportState.isCacheHit) "--" else reportState.formattedAverageSpeed(isMetric)
    val maxSpeed = if (reportState.isLoading && !reportState.isCacheHit) "--" else reportState.formattedMaxSpeed(isMetric)
    val spentFuelLiters = if (reportState.isLoading && !reportState.isCacheHit) 0.0 else reportState.spentFuelLiters
    val engineRuntime = if (reportState.isLoading && !reportState.isCacheHit) "--" else reportState.engineRuntimeFormatted
    val speedingViolations = if (reportState.isLoading && !reportState.isCacheHit) "--" else reportState.speedingViolationsCount.toString()
    val geofenceBreaks = if (reportState.isLoading && !reportState.isCacheHit) "--" else reportState.geofenceBreaksCount.toString()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // DEVICE PROFILE SUMMARY CARD WITH EMBEDDED BACK NAVIGATION
        Card(
            colors = CardDefaults.cardColors(containerColor = MC.Surface1),
            shape = RoundedCornerShape(12.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(MC.Surface2, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (device.category?.lowercase() == "truck") Icons.Default.Place else Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = if (device.status == "online") MC.StatusOnline else MC.StatusOffline
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(device.name, color = MC.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("IMEI / ID: ${device.uniqueId}", color = MC.TextSecondary, style = MaterialTheme.typography.labelSmall)
                    StatusBadge(
                        text = if (device.status == "online") "Active Live" else "Offline Sleep",
                        color = if (device.status == "online") MC.StatusOnline else MC.StatusOffline,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .background(MC.Surface2, CircleShape)
                        .testTag("report_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Fleet",
                        tint = MC.TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // AUTOMATED ENGINE MAINTENANCE ALERT CARD
        val odoRaw = position?.attributes?.get("odometer") ?: position?.attributes?.get("totalDistance") ?: device.attributes["odometer"] ?: device.attributes["totalDistance"]
        val odoValue = when (odoRaw) {
            is Number -> odoRaw.toDouble()
            is String -> odoRaw.toDoubleOrNull()
            else -> null
        }
        val (isDue, isOverdue, odoKm) = getMaintenanceStatus(device.id, odoValue)

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isOverdue) MC.StatusOffline.copy(alpha = 0.15f) else if (isDue) MC.StatusIdle.copy(alpha = 0.15f) else MC.StatusOnline.copy(alpha = 0.1f)
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Build,
                    contentDescription = "Maintenance reminder",
                    tint = if (isOverdue) MC.StatusOffline else if (isDue) MC.StatusIdle else MC.StatusOnline,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = if (isOverdue) "Engine Maintenance Overdue" else if (isDue) "Engine Maintenance Required Soon" else "Engine System Optimal",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isOverdue) MC.StatusOffline else if (isDue) MC.StatusIdle else MC.StatusOnline
                    )
                    Text(
                        text = "Current Odometer: ${String.format(Locale.US, "%.1f", odoKm)} km (Limit: 5,000 km interval)",
                        color = MC.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }

        // NAVIGATION QUICK PORTALS
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onViewOnMap,
                colors = ButtonDefaults.buttonColors(containerColor = MC.AccentPrimary),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("report_live_map_button"),
                shape = RoundedCornerShape(8.dp)
            ) {
                Icon(Icons.Default.LocationOn, contentDescription = null, tint = MC.TextPrimary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (appLanguage == "am") "ካርታ ላይ አሳይ" else if (appLanguage == "om") "Kaartaa Irra Agarsiisi" else "Live Map",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MC.TextPrimary
                )
            }

            Button(
                onClick = {
                    if (isCustom && onViewCustomPlayback != null) {
                        onViewCustomPlayback(reportState.customStartMillis, reportState.customEndMillis)
                    } else {
                        onViewPlayback()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = MC.Surface2),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("report_playback_button"),
                shape = RoundedCornerShape(8.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = MC.TextPrimary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (appLanguage == "am") "ታሪክ አጫውት" else if (appLanguage == "om") "Seenaa Taphadhu" else "Playback",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MC.TextPrimary
                )
            }
        }

        // TIMEFRAME SELECTOR CHIP SEGMENTS (Today, Weekly, Monthly, Custom)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MC.Surface1, RoundedCornerShape(10.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val options = listOf("Today", "Weekly", "Monthly", "Custom")
            options.forEach { opt ->
                val isSelected = reportTimeframe == opt
                val amLabel = when (opt) {
                    "Weekly" -> "ሳምንታዊ"
                    "Monthly" -> "ወርሃዊ"
                    "Custom" -> "ብጁ"
                    else -> "ዛሬ"
                }
                val omLabel = when (opt) {
                    "Weekly" -> "Torbee"
                    "Monthly" -> "Ji'a"
                    "Custom" -> "Filannoo"
                    else -> "Har'a"
                }
                val displayLabel = if (appLanguage == "am") amLabel else if (appLanguage == "om") omLabel else opt

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .background(
                            if (isSelected) MC.AccentPrimary else Color.Transparent,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable {
                            if (reportTimeframe != opt) {
                                reportTimeframe = opt
                            }
                        }
                        .testTag("timeframe_tab_${opt.lowercase(Locale.US)}")
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = displayLabel,
                        color = if (isSelected) MC.TextPrimary else MC.TextSecondary,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        // TRACCAR REPORT TYPES BAR (9 Report Views: Summary, Trips, Stops, Events, Geofences, Positions, Chart, Combined, Replay)
        ReportTypeSelectorBar(
            selectedType = selectedReportType,
            isMonthlyMode = isMonthly,
            loadedTypes = reportState.loadedReportTypes,
            reportState = reportState,
            onSelectType = { type ->
                selectedReportType = type
                reportState.selectedReportType = type
                if (!isMonthly && type == ReportType.REPLAY) {
                    if (isCustom && onViewCustomPlayback != null) {
                        onViewCustomPlayback(reportState.customStartMillis, reportState.customEndMillis)
                    } else {
                        onViewPlayback()
                    }
                }
            }
        )

        // SCROLLABLE METRICS & EVENT RECORDS
        if (reportState.isLoading && !reportState.isCacheHit) {
            ReportSkeletonLoader(
                modifier = Modifier.weight(1f),
                statusMessage = when {
                    isMonthly -> "Querying Monthly ${selectedReportType.title}..."
                    isCustom -> "Loading all reports for $customRangeDisplay..."
                    else -> null
                }
            )
        } else if (showPendingMonthlyChooser || (isMonthly && selectedReportType == ReportType.REPLAY)) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    MonthlyReportModeChooserCard(
                        deviceName = device.name,
                        selectedType = selectedReportType,
                        loadedTypes = reportState.loadedReportTypes,
                        isLoading = reportState.isLoading,
                        onShowSelectedReport = {
                            reportState.loadMonthlyReportType(device.id, selectedReportType) {
                                viewModel.triggerFeedback("Loaded Monthly ${selectedReportType.title} for ${device.name}")
                            }
                        },
                        onOpenReplay = onViewPlayback
                    )
                }
            }
        } else if (showPendingCustomPrompt) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    CustomDateTimeRangeCard(
                        startMillis = reportState.customStartMillis,
                        endMillis = reportState.customEndMillis,
                        onStartMillisChanged = { reportState.customStartMillis = it },
                        onEndMillisChanged = { reportState.customEndMillis = it },
                        isLoading = reportState.isLoading,
                        hasLoaded = false,
                        onLoadReports = {
                            reportState.loadCustomRange(device.id) {
                                viewModel.triggerFeedback("Loaded all reports for $customRangeDisplay")
                            }
                        }
                    )
                }
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MC.Surface2),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, tint = MC.AccentPrimary, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Choose a specific Start and End date & time above, then tap 'Load Custom Reports' to fetch Summary, Trips, Stops, Events, Geofences, Chart, Combined, and Positions.",
                                color = MC.TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isCustom) {
                    item {
                        CustomDateTimeRangeCard(
                            startMillis = reportState.customStartMillis,
                            endMillis = reportState.customEndMillis,
                            onStartMillisChanged = { reportState.customStartMillis = it },
                            onEndMillisChanged = { reportState.customEndMillis = it },
                            isLoading = reportState.isLoading,
                            hasLoaded = true,
                            onLoadReports = {
                                reportState.loadCustomRange(device.id) {
                                    viewModel.triggerFeedback("Refreshed all reports for $customRangeDisplay")
                                }
                            }
                        )
                    }
                }

                if (isMonthly) {
                    item {
                        MonthlyStatusHeaderBar(
                            selectedType = selectedReportType,
                            loadedTypes = reportState.loadedReportTypes,
                            isLoading = reportState.isLoading,
                            onRefreshActiveType = {
                                reportState.loadMonthlyReportType(
                                    deviceId = device.id,
                                    reportType = selectedReportType,
                                    forceRefresh = true
                                )
                            }
                        )
                    }
                }

                // Anomaly Banner at top of report (shown once relevant trip/event metrics exist)
                val speedingCountNum = speedingViolations.toIntOrNull() ?: 0
                val geofenceCountNum = geofenceBreaks.toIntOrNull() ?: 0
                if (!anomalyDismissed && (speedingCountNum > 0 || geofenceCountNum > 0)) {
                    item {
                        ReportAnomalyBanner(
                            speedingViolationsCount = speedingCountNum,
                            geofenceBreaksCount = geofenceCountNum,
                            onViewSafetyTab = {
                                selectedReportType = ReportType.EVENTS
                                reportState.selectedReportType = ReportType.EVENTS
                                if (isMonthly) {
                                    reportState.loadMonthlyReportType(device.id, ReportType.EVENTS)
                                }
                            },
                            onDismiss = { anomalyDismissed = true }
                        )
                    }
                }

                val showAggregateKpis = !isMonthly ||
                    selectedReportType == ReportType.SUMMARY ||
                    selectedReportType == ReportType.COMBINED ||
                    selectedReportType == ReportType.CHART ||
                    ReportType.SUMMARY in reportState.loadedReportTypes

                if (showAggregateKpis) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricBox(
                                title = if (appLanguage == "am") "ጠቅላላ ርቀት" else "Total Distance",
                                value = totalDistance,
                                color = MC.AccentPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            MetricBox(
                                title = if (appLanguage == "am") "የተቃጠለ ነዳጅ" else "Fuel Spent",
                                value = String.format(Locale.US, "%.1f L", spentFuelLiters),
                                color = MC.StatusOnline,
                                modifier = Modifier.weight(1f)
                            )
                            MetricBox(
                                title = if (appLanguage == "am") "የሞተር ሰዓት" else "Engine Runtime",
                                value = engineRuntime,
                                color = MC.AccentPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricBox(
                                title = if (appLanguage == "am") "አማካይ ፍጥነት" else "Avg Speed",
                                value = avgSpeed,
                                color = MC.StatusIdle,
                                modifier = Modifier.weight(1f)
                            )
                            MetricBox(
                                title = if (appLanguage == "am") "ከፍተኛ ፍጥነት" else "Max Speed",
                                value = maxSpeed,
                                color = MC.StatusIdle,
                                modifier = Modifier.weight(1f)
                            )
                            MetricBox(
                                title = if (appLanguage == "am") "ፍጥነት ማለፍ" else "Violations",
                                value = speedingViolations,
                                color = if ((speedingViolations.toIntOrNull() ?: 0) > 0) MC.StatusOffline else MC.StatusOnline,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val activeLabel = if (isMonthly) "$effectiveTimeframeLabel (${selectedReportType.title})" else effectiveTimeframeLabel
                                val reportText = buildString {
                                    appendLine("=========================================")
                                    appendLine("       FLEET TELEMATICS REPORT           ")
                                    appendLine("=========================================")
                                    appendLine("Device Name : ${device.name}")
                                    appendLine("IMEI        : ${device.uniqueId}")
                                    appendLine("Report Type : $activeLabel")
                                    appendLine("Generated   : ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())}")
                                    appendLine("-----------------------------------------")
                                    appendLine("TELEMETRICS SUMMARY:")
                                    appendLine(" • Distance: $totalDistance")
                                    appendLine(" • Fuel Spent: ${String.format(Locale.US, "%.1f L", spentFuelLiters)}")
                                    appendLine(" • Engine Hours: $engineRuntime")
                                    appendLine(" • Avg Velocity: $avgSpeed")
                                    appendLine(" • Peak Speed: $maxSpeed")
                                    appendLine(" • Speeding Violations: $speedingViolations")
                                    appendLine(" • Geofence Breaks: $geofenceBreaks")
                                    appendLine(" • Completed Trips: ${reportState.trips.size}")
                                    appendLine(" • Logged Stops: ${reportState.stops.size}")
                                    appendLine("-----------------------------------------")
                                    if (reportState.trips.isNotEmpty()) {
                                        appendLine("TRIP BREAKDOWNS:")
                                        reportState.trips.forEachIndexed { i, trip ->
                                            appendLine(" Trip #${i + 1} (${trip.timeRangeFormatted}): ${trip.startAddress ?: "Origin"} -> ${trip.endAddress ?: "Destination"}")
                                            appendLine("   Duration: ${trip.durationFormatted} | Distance: ${String.format(Locale.US, "%.1f km", trip.distanceKm)} | Driver: ${trip.driverName ?: "N/A"}")
                                        }
                                    }
                                    appendLine("=========================================")
                                }

                                val sendIntent = Intent().apply {
                                    action = Intent.ACTION_SEND
                                    putExtra(Intent.EXTRA_TITLE, "Asset Telematics - ${device.name}")
                                    putExtra(Intent.EXTRA_SUBJECT, "Asset Telematics - ${device.name}")
                                    putExtra(Intent.EXTRA_TEXT, reportText)
                                    type = "text/plain"
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Export Telematic Report"))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MC.Surface2),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("report_share_text_button"),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = "Share text report",
                                tint = MC.TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (appLanguage == "am") "ጽሑፍ አጋራ" else if (appLanguage == "om") "Barreeffama Qoodi" else "Share Text",
                                color = MC.TextPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = {
                                coroutineScope.launch {
                                    val pdfFile = withContext(Dispatchers.Default) {
                                        generatePdfReport(
                                            context = context,
                                            device = device,
                                            reportTimeframe = if (isMonthly) "${reportTimeframe}_${selectedReportType.shortTitle}" else effectiveTimeframeLabel,
                                            totalDistance = totalDistance,
                                            avgSpeed = avgSpeed,
                                            maxSpeed = maxSpeed,
                                            spentFuel = String.format(Locale.US, "%.1f L", spentFuelLiters),
                                            engineHours = engineRuntime,
                                            speedingViolations = speedingViolations,
                                            geofenceBreaks = geofenceBreaks,
                                            trips = reportState.trips,
                                            stops = reportState.stops,
                                            events = reportState.events
                                        )
                                    }
                                    if (pdfFile != null) {
                                        sharePdfReport(context, pdfFile, device.name)
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MC.StatusOnline),
                            modifier = Modifier
                                .weight(1.2f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("report_export_pdf_button"),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Default.List,
                                contentDescription = "Export PDF report",
                                tint = MC.TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (appLanguage == "am") "PDF አውርድ" else if (appLanguage == "om") "PDF Buusi" else "Export PDF",
                                color = MC.TextPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                when (selectedReportType) {
                    ReportType.TRIPS -> {
                        item {
                            TripsReportSection(
                                trips = reportState.trips,
                                isMetric = isMetric,
                                timeframeLabel = effectiveTimeframeLabel
                            )
                        }
                    }
                    ReportType.STOPS -> {
                        item {
                            StopsReportSection(
                                stops = reportState.stops,
                                timeframeLabel = effectiveTimeframeLabel
                            )
                        }
                    }
                    ReportType.EVENTS -> {
                        item {
                            EventsReportSection(
                                events = reportState.events,
                                timeframeLabel = effectiveTimeframeLabel
                            )
                        }
                    }
                    ReportType.GEOFENCES -> {
                        item {
                            GeofencesReportSection(
                                events = reportState.events,
                                geofences = geofences,
                                timeframeLabel = effectiveTimeframeLabel
                            )
                        }
                    }
                    ReportType.POSITIONS -> {
                        item {
                            PositionsReportSection(
                                positions = reportState.route,
                                isMetric = isMetric,
                                timeframeLabel = effectiveTimeframeLabel
                            )
                        }
                    }
                    ReportType.CHART -> {
                        item {
                            TelemetryChartReportSection(
                                dailyBreakdown = reportState.periodReport?.dailyBreakdown.orEmpty(),
                                positions = reportState.route,
                                isMetric = isMetric,
                                timeframeLabel = effectiveTimeframeLabel
                            )
                        }
                    }
                    ReportType.COMBINED -> {
                        item {
                            CombinedReportSection(
                                reportState = reportState,
                                deviceName = device.name,
                                isMetric = isMetric,
                                timeframeLabel = effectiveTimeframeLabel
                            )
                        }
                    }
                    else -> {
                        // SUMMARY (Default Overview)
                        val periodRep = reportState.periodReport
                        if (periodRep != null && periodRep.dailyBreakdown.isNotEmpty()) {
                            item {
                                DailyTrendBarChart(
                                    dailyBreakdown = periodRep.dailyBreakdown,
                                    isMetric = isMetric
                                )
                            }
                        }

                        item {
                            Text(
                                text = if (appLanguage == "am") "አጠቃላይ የቴሌማቲክስ ማጠቃለያ" else if (appLanguage == "om") "Cuunfaa Teessuma Telematics" else "Executive Telematics Summary",
                                color = MC.TextPrimary,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }

                        item {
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
                                        Text(device.name, color = MC.TextPrimary, style = MaterialTheme.typography.titleSmall)
                                    }
                                    HorizontalDivider(color = MC.Surface3)

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Logged Trips", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            text = if (isMonthly && ReportType.TRIPS !in reportState.loadedReportTypes) "Select Trips to load" else "${reportState.trips.size} completed",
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
                                            text = if (isMonthly && ReportType.STOPS !in reportState.loadedReportTypes) "Select Stops to load" else "${reportState.stops.size} logged",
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
                                            text = if (isMonthly && ReportType.EVENTS !in reportState.loadedReportTypes) "Select Events to load" else "${reportState.events.size} alerts",
                                            color = if (reportState.events.isNotEmpty()) MC.StatusOffline else MC.StatusOnline,
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                    }
                                }
                            }
                        }

                        if (periodRep != null && periodRep.dailyBreakdown.isNotEmpty()) {
                            item {
                                DailyBreakdownTable(
                                    dailyBreakdown = periodRep.dailyBreakdown,
                                    isMetric = isMetric
                                )
                            }
                        }

                        if (reportState.trips.isNotEmpty()) {
                            item {
                                Text(
                                    text = if (appLanguage == "am") "የቅርብ ጊዜ ጉዞ ማጠቃለያ" else "Recent Trip Highlight",
                                    color = MC.TextPrimary,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            val latestTrip = reportState.trips.first()
                            item {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MC.Surface2),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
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

                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MC.Surface2),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Info, contentDescription = null, tint = MC.AccentPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (isMonthly) {
                                            "Monthly reports query each report type on demand so summary metrics load fast. Switch report types above to load Trips, Stops, Events, Geofences, or Positions."
                                        } else if (appLanguage == "am") {
                                            "ዝርዝር የጉዞ፣ የማቆሚያ እና የደህንነት መዛግብት ከላይ ባሉት ንዑስ ክፍሎች ይገኛሉ። ሙሉውን ሪፖርት በፒዲኤፍ ማውረድ ይችላሉ።"
                                        } else {
                                            "Detailed trips, idle stops, positions, geofences, and events are organized under the report types above. Tap 'Export PDF' to export."
                                        },
                                        color = MC.TextSecondary,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
