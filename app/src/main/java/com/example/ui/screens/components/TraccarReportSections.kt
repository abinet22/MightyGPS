package com.example.ui.screens.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import com.example.data.model.DailySummary
import com.example.data.model.Event
import com.example.data.model.Position
import com.example.data.model.ReportStop
import com.example.data.model.ReportTrip
import com.example.ui.theme.MC
import com.example.ui.viewmodel.TraccarViewModel
import com.example.util.ReportStateHolder
import com.example.util.ReportType
import com.example.util.TelemetrySanitizerService
import com.example.util.UnitFormatter
import java.util.Locale

fun reportTypeIcon(reportType: ReportType): ImageVector = when (reportType) {
    ReportType.SUMMARY -> Icons.Default.Assessment
    ReportType.TRIPS -> Icons.Default.DirectionsCar
    ReportType.STOPS -> Icons.Default.Place
    ReportType.EVENTS -> Icons.Default.Warning
    ReportType.GEOFENCES -> Icons.Default.TrackChanges
    ReportType.POSITIONS -> Icons.Default.GpsFixed
    ReportType.CHART -> Icons.Default.ShowChart
    ReportType.COMBINED -> Icons.Default.Layers
    ReportType.REPLAY -> Icons.Default.PlayArrow
}

@Composable
fun ReportTypeSelectorBar(
    selectedType: ReportType,
    isMonthlyMode: Boolean,
    loadedTypes: Set<ReportType>,
    reportState: ReportStateHolder,
    onSelectType: (ReportType) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ReportType.entries.forEach { type ->
            val active = selectedType == type
            val isLoaded = isMonthlyMode && type in loadedTypes && type != ReportType.REPLAY
            val countSuffix = when (type) {
                ReportType.TRIPS -> if (reportState.trips.isNotEmpty()) " (${reportState.trips.size})" else ""
                ReportType.STOPS -> if (reportState.stops.isNotEmpty()) " (${reportState.stops.size})" else ""
                ReportType.EVENTS -> if (reportState.events.isNotEmpty()) " (${reportState.events.size})" else ""
                ReportType.GEOFENCES -> if (reportState.geofenceEvents.isNotEmpty()) " (${reportState.geofenceEvents.size})" else ""
                ReportType.POSITIONS -> if (reportState.route.isNotEmpty()) " (${reportState.route.size})" else ""
                else -> ""
            }

            FilterChip(
                selected = active,
                onClick = { onSelectType(type) },
                leadingIcon = {
                    Icon(
                        imageVector = reportTypeIcon(type),
                        contentDescription = "${type.title} report",
                        tint = if (active) MC.TextPrimary else if (isLoaded) MC.StatusOnline else MC.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                },
                trailingIcon = if (isLoaded) {
                    {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(MC.StatusOnline, CircleShape)
                        )
                    }
                } else null,
                label = {
                    Text(
                        text = "${type.shortTitle}$countSuffix",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = if (type == ReportType.REPLAY) MC.StatusOnline else MC.AccentPrimary,
                    selectedLabelColor = MC.TextPrimary,
                    containerColor = MC.Surface2,
                    labelColor = MC.TextSecondary
                ),
                border = if (isLoaded && !active) {
                    FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = false,
                        borderColor = MC.StatusOnline.copy(alpha = 0.45f)
                    )
                } else null,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("report_type_chip_${type.name.lowercase(Locale.US)}")
            )
        }
    }
}

@Composable
fun MonthlyReportModeChooserCard(
    deviceName: String,
    selectedType: ReportType,
    loadedTypes: Set<ReportType>,
    isLoading: Boolean,
    onShowSelectedReport: () -> Unit,
    onOpenReplay: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isAlreadyLoaded = selectedType in loadedTypes && selectedType != ReportType.REPLAY
    Card(
        colors = CardDefaults.cardColors(containerColor = MC.Surface1),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MC.AccentPrimary.copy(alpha = 0.35f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(MC.AccentPrimary.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = reportTypeIcon(selectedType),
                        contentDescription = selectedType.title,
                        tint = MC.AccentPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Monthly Report Mode • ${selectedType.title}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MC.TextPrimary
                    )
                    Text(
                        text = selectedType.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MC.TextSecondary
                    )
                }
            }

            Surface(
                color = MC.Surface2,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (selectedType == ReportType.COMBINED) {
                        "Combined merges Summary, Trips, Stops, and Events for $deviceName over 30 days. For faster loading, choose a single report type above."
                    } else if (selectedType == ReportType.REPLAY) {
                        "Launch step-by-step animated route replay on the map for $deviceName."
                    } else {
                        "Targeted 30-day query: only fetches ${selectedType.title} records for $deviceName instead of loading the entire database."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MC.TextSecondary,
                    modifier = Modifier.padding(10.dp)
                )
            }

            Button(
                onClick = {
                    if (selectedType == ReportType.REPLAY) {
                        onOpenReplay()
                    } else {
                        onShowSelectedReport()
                    }
                },
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedType == ReportType.REPLAY) MC.StatusOnline else MC.AccentPrimary
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("monthly_show_report_button")
            ) {
                Icon(
                    imageVector = if (selectedType == ReportType.REPLAY) Icons.Default.PlayArrow else if (isAlreadyLoaded) Icons.Default.Refresh else Icons.Default.Assessment,
                    contentDescription = null,
                    tint = MC.TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        selectedType == ReportType.REPLAY -> "Open Map Replay"
                        isAlreadyLoaded -> "Refresh Monthly ${selectedType.title}"
                        else -> "Show Monthly ${selectedType.title} Report"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MC.TextPrimary
                )
            }
        }
    }
}

@Composable
fun MonthlyStatusHeaderBar(
    selectedType: ReportType,
    loadedTypes: Set<ReportType>,
    isLoading: Boolean,
    onRefreshActiveType: () -> Unit,
    modifier: Modifier = Modifier
) {
    val loadedLabels = loadedTypes
        .filter { it != ReportType.REPLAY }
        .joinToString(", ") { it.shortTitle }
    Surface(
        color = MC.Surface1,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MC.Surface3),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Selective Monthly Mode • ${selectedType.title}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MC.StatusOnline
                )
                Text(
                    text = if (loadedLabels.isNotEmpty()) "Loaded: $loadedLabels" else "Tap a report type & Show to query",
                    style = MaterialTheme.typography.labelSmall,
                    color = MC.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selectedType != ReportType.REPLAY) {
                IconButton(
                    onClick = onRefreshActiveType,
                    enabled = !isLoading,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("monthly_refresh_active_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh ${selectedType.title} report",
                        tint = MC.AccentPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun CustomDateTimeRangeCard(
    startMillis: Long,
    endMillis: Long,
    onStartMillisChanged: (Long) -> Unit,
    onEndMillisChanged: (Long) -> Unit,
    isLoading: Boolean,
    hasLoaded: Boolean,
    onLoadReports: () -> Unit,
    showActionButton: Boolean = true,
    actionLabel: String = "Load Custom Reports",
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val dateFmt = remember { SimpleDateFormat("MMM dd, yyyy", Locale.US) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val isRangeValid = TelemetrySanitizerService.isValidCustomRange(startMillis, endMillis)

    val openDatePicker: (Boolean) -> Unit = { isStart ->
        val cal = Calendar.getInstance().apply {
            timeInMillis = if (isStart) startMillis else endMillis
        }
        DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                val updated = Calendar.getInstance().apply {
                    timeInMillis = cal.timeInMillis
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, dayOfMonth)
                }
                if (isStart) {
                    onStartMillisChanged(updated.timeInMillis)
                } else {
                    onEndMillisChanged(updated.timeInMillis)
                }
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    val openTimePicker: (Boolean) -> Unit = { isStart ->
        val cal = Calendar.getInstance().apply {
            timeInMillis = if (isStart) startMillis else endMillis
        }
        TimePickerDialog(
            context,
            { _, hourOfDay, minute ->
                val updated = Calendar.getInstance().apply {
                    timeInMillis = cal.timeInMillis
                    set(Calendar.HOUR_OF_DAY, hourOfDay)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (isStart) {
                    onStartMillisChanged(updated.timeInMillis)
                } else {
                    onEndMillisChanged(updated.timeInMillis)
                }
            },
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            true
        ).show()
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MC.Surface1),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (isRangeValid) MC.AccentPrimary.copy(alpha = 0.35f) else MC.StatusOffline.copy(alpha = 0.65f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DateRange,
                        contentDescription = "Custom date and time range",
                        tint = MC.AccentPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Custom Date & Time",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MC.TextPrimary
                    )
                }
                if (isRangeValid) {
                    val diffHours = ((endMillis - startMillis) / 3_600_000L).coerceAtLeast(1L)
                    val spanText = if (diffHours >= 24L) {
                        val days = diffHours / 24L
                        val remHours = diffHours % 24L
                        if (remHours > 0L) "${days}d ${remHours}h" else "${days}d"
                    } else {
                        "${diffHours}h"
                    }
                    Surface(
                        color = MC.AccentPrimary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = spanText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MC.AccentPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Start Date & Time
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Start Date & Time",
                    style = MaterialTheme.typography.labelSmall,
                    color = MC.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { openDatePicker(true) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MC.Surface3),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("custom_start_date_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DateRange,
                            contentDescription = "Select start date",
                            tint = MC.AccentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = dateFmt.format(Date(startMillis)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MC.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { openTimePicker(true) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MC.Surface3),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("custom_start_time_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = "Select start time",
                            tint = MC.AccentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = timeFmt.format(Date(startMillis)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MC.TextPrimary,
                            maxLines = 1
                        )
                    }
                }
            }

            // End Date & Time
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "End Date & Time",
                    style = MaterialTheme.typography.labelSmall,
                    color = MC.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { openDatePicker(false) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MC.Surface3),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("custom_end_date_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DateRange,
                            contentDescription = "Select end date",
                            tint = MC.StatusOnline,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = dateFmt.format(Date(endMillis)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MC.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { openTimePicker(false) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MC.Surface3),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("custom_end_time_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = "Select end time",
                            tint = MC.StatusOnline,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = timeFmt.format(Date(endMillis)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MC.TextPrimary,
                            maxLines = 1
                        )
                    }
                }
            }

            if (!isRangeValid) {
                Surface(
                    color = MC.StatusOffline.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Invalid range warning",
                            tint = MC.StatusOffline,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "End date and time must be after start date and time.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MC.StatusOffline
                        )
                    }
                }
            }

            if (showActionButton) {
                Button(
                    onClick = onLoadReports,
                    enabled = isRangeValid && !isLoading,
                    colors = ButtonDefaults.buttonColors(containerColor = MC.AccentPrimary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("custom_load_report_button")
                ) {
                    Icon(
                        imageVector = if (hasLoaded) Icons.Default.Refresh else Icons.Default.Assessment,
                        contentDescription = null,
                        tint = MC.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (hasLoaded) "Refresh Custom Reports" else actionLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MC.TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun TripsReportSection(
    trips: List<ReportTrip>,
    isMetric: Boolean,
    timeframeLabel: String
) {
    var visibleLimit by remember(trips) { mutableIntStateOf(15) }
    val displayTrips = remember(trips, visibleLimit) { trips.take(visibleLimit) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Trips Log (${trips.size} Total)",
                color = MC.TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (trips.size > displayTrips.size) {
                Text(
                    text = "Showing ${displayTrips.size} of ${trips.size}",
                    color = MC.AccentPrimary,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (trips.isEmpty()) {
            EmptyStateView(
                icon = Icons.Default.DirectionsCar,
                title = "No trips logged",
                subtitle = "No completed driving intervals recorded for $timeframeLabel.",
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            displayTrips.forEachIndexed { idx, trip ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                    shape = RoundedCornerShape(10.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Trip #${idx + 1} • ${trip.durationFormatted}",
                                color = MC.AccentPrimary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${UnitFormatter.distance(trip.distanceKm, isMetric)} (${UnitFormatter.speed(trip.averageSpeedKmh, isMetric)})",
                                color = MC.StatusOnline,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "From: ${trip.startAddress ?: "Origin Terminal"} (${trip.startTimeFormatted})",
                            color = MC.TextPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "To: ${trip.endAddress ?: "Destination Facility"} (${trip.endTimeFormatted})",
                            color = MC.TextPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Top: ${UnitFormatter.speed(trip.maxSpeedKmh, isMetric)}",
                                color = MC.TextSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                            trip.driverName?.let {
                                Text(
                                    text = "Driver: $it",
                                    color = MC.StatusIdle,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }

            if (trips.size > displayTrips.size) {
                OutlinedButton(
                    onClick = { visibleLimit += 25 },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = "Show More Trips (${trips.size - displayTrips.size} remaining)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MC.AccentPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun StopsReportSection(
    stops: List<ReportStop>,
    timeframeLabel: String
) {
    var visibleLimit by remember(stops) { mutableIntStateOf(15) }
    val displayStops = remember(stops, visibleLimit) { stops.take(visibleLimit) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Stops & Idling Log (${stops.size} Total)",
                color = MC.TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (stops.size > displayStops.size) {
                Text(
                    text = "Showing ${displayStops.size} of ${stops.size}",
                    color = MC.AccentPrimary,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (stops.isEmpty()) {
            EmptyStateView(
                icon = Icons.Default.Place,
                title = "No stops recorded",
                subtitle = "No parking or engine idling intervals logged for $timeframeLabel.",
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            displayStops.forEachIndexed { idx, stop ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                    shape = RoundedCornerShape(10.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (stop.wasIdling) "Engine Idling" else "Parked",
                                    color = if (stop.wasIdling) MC.StatusIdle else MC.StatusOnline,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Stop #${idx + 1}",
                                    color = MC.TextSecondary,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Text(
                                text = stop.durationFormatted,
                                color = MC.StatusIdle,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = stop.address ?: "Facility Staging Area",
                            color = MC.TextPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stop.timeRangeFormatted,
                            color = MC.TextTertiary,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            if (stops.size > displayStops.size) {
                OutlinedButton(
                    onClick = { visibleLimit += 25 },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = "Show More Stops (${stops.size - displayStops.size} remaining)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MC.AccentPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun EventsReportSection(
    events: List<Event>,
    timeframeLabel: String
) {
    var visibleLimit by remember(events) { mutableIntStateOf(20) }
    val displayEvents = remember(events, visibleLimit) { events.take(visibleLimit) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Events & Safety Log (${events.size} Total)",
                color = MC.TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (events.size > displayEvents.size) {
                Text(
                    text = "Showing ${displayEvents.size} of ${events.size}",
                    color = MC.AccentPrimary,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (events.isEmpty()) {
            EmptyStateView(
                icon = Icons.Default.CheckCircle,
                title = "Clean Safety Record",
                subtitle = "No ignition, speeding, or alarm events recorded for $timeframeLabel.",
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            displayEvents.forEach { evt ->
                val isCritical = evt.type == "alarm" || evt.type.contains("speed", ignoreCase = true)
                val accentColor = when {
                    isCritical -> MC.StatusOffline
                    evt.type.contains("geofence", ignoreCase = true) -> MC.StatusIdle
                    else -> MC.AccentPrimary
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                    shape = RoundedCornerShape(10.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isCritical) Icons.Default.Warning else Icons.Default.Notifications,
                            contentDescription = evt.type,
                            tint = accentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            val detail = evt.attributes["alarm"]?.toString()?.let { " • $it" }
                                ?: evt.attributes["geofence"]?.toString()?.let { " • $it" }
                                ?: ""
                            Text(
                                text = "${evt.type}$detail",
                                color = MC.TextPrimary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = evt.eventTimeFormatted,
                                color = MC.TextTertiary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            if (events.size > displayEvents.size) {
                OutlinedButton(
                    onClick = { visibleLimit += 30 },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = "Show More Events (${events.size - displayEvents.size} remaining)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MC.AccentPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun GeofencesReportSection(
    events: List<Event>,
    geofences: List<TraccarViewModel.CustomGeofence>,
    timeframeLabel: String
) {
    val gfEvents = remember(events) {
        events.filter { it.type.contains("geofence", ignoreCase = true) || it.geofenceId > 0L }
    }
    val enterCount = remember(gfEvents) {
        gfEvents.count { it.type.equals("geofenceEnter", ignoreCase = true) }
    }
    val exitCount = remember(gfEvents) {
        gfEvents.count { it.type.equals("geofenceExit", ignoreCase = true) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricBox(
                title = "Zone Entries",
                value = enterCount.toString(),
                color = MC.StatusOnline,
                modifier = Modifier.weight(1f)
            )
            MetricBox(
                title = "Zone Exits",
                value = exitCount.toString(),
                color = MC.StatusIdle,
                modifier = Modifier.weight(1f)
            )
            MetricBox(
                title = "Total Events",
                value = gfEvents.size.toString(),
                color = MC.AccentPrimary,
                modifier = Modifier.weight(1f)
            )
        }

        if (gfEvents.isEmpty()) {
            EmptyStateView(
                icon = Icons.Default.TrackChanges,
                title = "No geofence crossings",
                subtitle = "No geofence entry or exit timestamps recorded for $timeframeLabel.",
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            gfEvents.take(40).forEach { evt ->
                val isEntry = evt.type.equals("geofenceEnter", ignoreCase = true)
                val zoneName = geofences.find { it.id == evt.geofenceId.toString() }?.name
                    ?: evt.attributes["geofence"]?.toString()
                    ?: if (evt.geofenceId > 0L) "Geofence #${evt.geofenceId}" else "Boundary Zone"
                Card(
                    colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = zoneName,
                                color = MC.TextPrimary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = evt.eventTimeFormatted,
                                color = MC.TextTertiary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        StatusBadge(
                            text = if (isEntry) "ENTERED" else "EXITED",
                            color = if (isEntry) MC.StatusOnline else MC.StatusIdle
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PositionsReportSection(
    positions: List<Position>,
    isMetric: Boolean,
    timeframeLabel: String
) {
    var visibleLimit by remember(positions) { mutableIntStateOf(25) }
    val ordered = remember(positions) { positions.asReversed() }
    val displayed = remember(ordered, visibleLimit) { ordered.take(visibleLimit) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "GPS Positions (${positions.size} Fixes)",
                color = MC.TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (positions.size > displayed.size) {
                Text(
                    text = "Latest ${displayed.size}",
                    color = MC.AccentPrimary,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (positions.isEmpty()) {
            EmptyStateView(
                icon = Icons.Default.GpsFixed,
                title = "No raw positions found",
                subtitle = "No GPS coordinate fixes returned for $timeframeLabel.",
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            displayed.forEach { pos ->
                val ignRaw = pos.attributes["ignition"] ?: pos.attributes["ign"]
                val ignitionOn = ignRaw == true || (ignRaw as? Number)?.toInt() == 1 || ignRaw == "true" || ignRaw == "1"
                val battery = (pos.attributes["batteryLevel"] as? Number)?.toInt()
                val voltage = (pos.attributes["power"] as? Number)?.toDouble()
                    ?: (pos.attributes["voltage"] as? Number)?.toDouble()
                val sats = (pos.attributes["sat"] as? Number)?.toInt()
                val timeLabel = TelemetrySanitizerService.formatIsoToLocalDisplay(pos.fixTime ?: pos.deviceTime)

                Card(
                    colors = CardDefaults.cardColors(containerColor = MC.Surface1),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = timeLabel,
                                color = MC.AccentPrimary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = UnitFormatter.speed(pos.speedKmh, isMetric),
                                color = if (pos.speedKmh > 1.0) MC.StatusOnline else MC.TextSecondary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = String.format(Locale.US, "Lat %.5f, Lng %.5f • Alt %.0fm", pos.latitude, pos.longitude, pos.altitude),
                            color = MC.TextPrimary,
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (!pos.address.isNullOrBlank()) {
                            Text(
                                text = pos.address,
                                color = MC.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusBadge(
                                text = if (ignitionOn) "IGN ON" else "IGN OFF",
                                color = if (ignitionOn) MC.StatusOnline else MC.TextTertiary
                            )
                            if (battery != null) {
                                StatusBadge(text = "BAT $battery%", color = MC.AccentPrimary)
                            } else if (voltage != null) {
                                StatusBadge(text = String.format(Locale.US, "%.1fV", voltage), color = MC.AccentPrimary)
                            }
                            if (sats != null) {
                                StatusBadge(text = "$sats SAT", color = MC.StatusIdle)
                            }
                        }
                    }
                }
            }

            if (positions.size > displayed.size) {
                OutlinedButton(
                    onClick = { visibleLimit += 30 },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("positions_show_more_button")
                ) {
                    Text(
                        text = "Load More Positions (${positions.size - displayed.size} remaining)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MC.AccentPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun TelemetryChartReportSection(
    dailyBreakdown: List<DailySummary>,
    positions: List<Position>,
    isMetric: Boolean,
    timeframeLabel: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (dailyBreakdown.isNotEmpty()) {
            DailyTrendBarChart(dailyBreakdown = dailyBreakdown, isMetric = isMetric)
            SpeedTimelineCard(dailyBreakdown = dailyBreakdown, isMetric = isMetric)
        } else if (positions.size >= 2) {
            PositionSpeedChartCard(positions = positions, isMetric = isMetric)
        } else {
            EmptyStateView(
                icon = Icons.Default.ShowChart,
                title = "No chart timeline points",
                subtitle = "No daily summary or telemetry samples recorded for $timeframeLabel.",
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
    }
}

@Composable
private fun SpeedTimelineCard(
    dailyBreakdown: List<DailySummary>,
    isMetric: Boolean
) {
    val peakKmh = remember(dailyBreakdown) {
        dailyBreakdown.maxOfOrNull { it.maxSpeedKmh }?.takeIf { it > 1.0 } ?: 100.0
    }
    val avgLineColor = MC.AccentPrimary
    val peakLineColor = MC.StatusIdle
    val gridColor = MC.Surface3

    Card(
        colors = CardDefaults.cardColors(containerColor = MC.Surface1),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MC.Surface3),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = MC.StatusIdle, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Speed Timeline (Avg vs Peak)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MC.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Max ${UnitFormatter.speed(peakKmh, isMetric)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MC.StatusIdle,
                    fontWeight = FontWeight.Bold
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
            ) {
                if (dailyBreakdown.size < 2) return@Canvas
                val w = size.width
                val h = size.height - 12f
                drawLine(color = gridColor, start = Offset(0f, h), end = Offset(w, h), strokeWidth = 1.5f)
                drawLine(color = gridColor.copy(alpha = 0.5f), start = Offset(0f, h * 0.5f), end = Offset(w, h * 0.5f), strokeWidth = 1f)

                val avgPath = Path()
                val peakPath = Path()
                val stepX = w / (dailyBreakdown.size - 1).coerceAtLeast(1)

                dailyBreakdown.forEachIndexed { idx, day ->
                    val x = idx * stepX
                    val yAvg = h - ((day.calculatedAvgSpeedKmh / peakKmh).toFloat().coerceIn(0f, 1f) * (h - 8f))
                    val yPeak = h - ((day.maxSpeedKmh / peakKmh).toFloat().coerceIn(0f, 1f) * (h - 8f))
                    if (idx == 0) {
                        avgPath.moveTo(x, yAvg)
                        peakPath.moveTo(x, yPeak)
                    } else {
                        avgPath.lineTo(x, yAvg)
                        peakPath.lineTo(x, yPeak)
                    }
                    drawCircle(color = avgLineColor, radius = 4f, center = Offset(x, yAvg))
                    drawCircle(color = peakLineColor, radius = 4f, center = Offset(x, yPeak))
                }
                drawPath(path = peakPath, color = peakLineColor, style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path = avgPath, color = avgLineColor, style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.size(10.dp).background(MC.AccentPrimary, CircleShape))
                    Text("Avg Speed", style = MaterialTheme.typography.labelSmall, color = MC.TextSecondary)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.size(10.dp).background(MC.StatusIdle, CircleShape))
                    Text("Peak Speed", style = MaterialTheme.typography.labelSmall, color = MC.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun PositionSpeedChartCard(
    positions: List<Position>,
    isMetric: Boolean
) {
    val sampled = remember(positions) {
        if (positions.size <= 40) positions
        else {
            val step = positions.size / 40.0
            List(40) { idx -> positions[(idx * step).toInt().coerceAtMost(positions.lastIndex)] }
        }
    }
    val peakKmh = remember(sampled) {
        sampled.maxOfOrNull { it.speedKmh }?.takeIf { it > 1.0 } ?: 100.0
    }
    val lineColor = MC.AccentPrimary
    val gridColor = MC.Surface3

    Card(
        colors = CardDefaults.cardColors(containerColor = MC.Surface1),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MC.Surface3),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Speed Profile (${positions.size} fixes)", style = MaterialTheme.typography.titleSmall, color = MC.TextPrimary, fontWeight = FontWeight.Bold)
                Text("Peak ${UnitFormatter.speed(peakKmh, isMetric)}", style = MaterialTheme.typography.labelSmall, color = MC.AccentPrimary, fontWeight = FontWeight.Bold)
            }
            Canvas(modifier = Modifier.fillMaxWidth().height(96.dp)) {
                val w = size.width
                val h = size.height - 10f
                drawLine(color = gridColor, start = Offset(0f, h), end = Offset(w, h), strokeWidth = 1.5f)
                val path = Path()
                val stepX = w / (sampled.size - 1).coerceAtLeast(1)
                sampled.forEachIndexed { idx, p ->
                    val x = idx * stepX
                    val y = h - ((p.speedKmh / peakKmh).toFloat().coerceIn(0f, 1f) * (h - 6f))
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path = path, color = lineColor, style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
fun CombinedReportSection(
    reportState: ReportStateHolder,
    deviceName: String,
    isMetric: Boolean,
    timeframeLabel: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MC.Surface1),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Dashboard, contentDescription = null, tint = MC.AccentPrimary, modifier = Modifier.size(18.dp))
                    Text("Combined Report • $deviceName", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MC.TextPrimary)
                }
                HorizontalDivider(color = MC.Surface3)
                Text(
                    text = "Distance: ${reportState.formattedTotalDistance(isMetric)} • Trips: ${reportState.trips.size} • Stops: ${reportState.stops.size} • Events: ${reportState.events.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MC.TextSecondary
                )
            }
        }

        val daily = reportState.periodReport?.dailyBreakdown.orEmpty()
        if (daily.isNotEmpty()) {
            DailyTrendBarChart(dailyBreakdown = daily, isMetric = isMetric)
        }
        TripsReportSection(trips = reportState.trips.take(5), isMetric = isMetric, timeframeLabel = timeframeLabel)
        StopsReportSection(stops = reportState.stops.take(5), timeframeLabel = timeframeLabel)
        EventsReportSection(events = reportState.events.take(5), timeframeLabel = timeframeLabel)
    }
}
