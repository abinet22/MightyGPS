package com.example.ui.screens.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.Device
import com.example.data.model.Position
import com.example.ui.theme.MC
import com.example.util.TelemetrySanitizerService
import com.example.util.UnitFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun RoutePlaybackPanel(
    modifier: Modifier = Modifier,
    device: Device?,
    routeHistory: List<Position>,
    historyLoading: Boolean,
    isPlaybackActive: Boolean,
    onTogglePlayback: () -> Unit,
    playbackStepIndex: Int,
    onUpdatePlaybackStepIndex: (Int) -> Unit,
    playbackSpeedMultiplier: Int,
    onSetPlaybackSpeedMultiplier: (Int) -> Unit,
    playbackLoop: Boolean,
    onTogglePlaybackLoop: () -> Unit,
    isCameraFollowLocked: Boolean,
    onToggleCameraFollowLock: () -> Unit,
    playbackRangeMode: String,
    onSetPlaybackRangeMode: (String) -> Unit,
    predefinedRange: String,
    onSetPredefinedRange: (String) -> Unit,
    customStartCalendar: Calendar,
    onSetCustomStartCalendar: (Calendar) -> Unit,
    customEndCalendar: Calendar,
    onSetCustomEndCalendar: (Calendar) -> Unit,
    onFetchHistory: (Long, Date, Date) -> Unit,
    onClosePlayback: () -> Unit,
    isMetric: Boolean = true
) {
    var isExpanded by remember { mutableStateOf(true) }
    var showRangeFilter by remember(routeHistory.isEmpty()) { mutableStateOf(routeHistory.isEmpty()) }
    val context = LocalContext.current

    // Date & Time picker helpers
    val openDatePicker = { isStart: Boolean ->
        val currentCal = if (isStart) customStartCalendar else customEndCalendar
        DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                val newCal = Calendar.getInstance().apply {
                    time = currentCal.time
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, dayOfMonth)
                }
                if (isStart) onSetCustomStartCalendar(newCal) else onSetCustomEndCalendar(newCal)
            },
            currentCal.get(Calendar.YEAR),
            currentCal.get(Calendar.MONTH),
            currentCal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    val openTimePicker = { isStart: Boolean ->
        val currentCal = if (isStart) customStartCalendar else customEndCalendar
        TimePickerDialog(
            context,
            { _, hourOfDay, minute ->
                val newCal = Calendar.getInstance().apply {
                    time = currentCal.time
                    set(Calendar.HOUR_OF_DAY, hourOfDay)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                }
                if (isStart) onSetCustomStartCalendar(newCal) else onSetCustomEndCalendar(newCal)
            },
            currentCal.get(Calendar.HOUR_OF_DAY),
            currentCal.get(Calendar.MINUTE),
            true
        ).show()
    }

    val fetchPredefinedRange: (String) -> Unit = { rangeKey ->
        if (device != null) {
            val now = Date()
            val fromTime = when (rangeKey) {
                "1h" -> Date(now.time - 1 * 60 * 60 * 1000L)
                "6h" -> Date(now.time - 6 * 60 * 60 * 1000L)
                "12h" -> Date(now.time - 12 * 60 * 60 * 1000L)
                "24h" -> Date(now.time - 24 * 60 * 60 * 1000L)
                "Today" -> Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.time
                "Yesterday" -> Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_YEAR, -1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.time
                else -> Date(now.time - 12 * 60 * 60 * 1000L)
            }
            onFetchHistory(device.id, fromTime, now)
        }
    }

    // Offload O(n) distance & speed metric calculations off the main UI thread
    val routeMetrics by produceState(initialValue = TelemetrySanitizerService.RouteMetrics(), routeHistory) {
        value = if (routeHistory.isEmpty()) {
            TelemetrySanitizerService.RouteMetrics()
        } else {
            withContext(Dispatchers.Default) {
                TelemetrySanitizerService.computeRouteMetrics(routeHistory)
            }
        }
    }

    val totalDistanceKm = routeMetrics.totalDistanceKm
    val currentDistanceKm = if (routeHistory.isEmpty()) {
        0.0
    } else {
        routeMetrics.cumulativeDistanceKm.getOrElse(playbackStepIndex.coerceIn(0, routeHistory.size - 1)) { 0.0 }
    }
    val currentPoint = routeHistory.getOrNull(playbackStepIndex) ?: routeHistory.firstOrNull()

    val maxSpeed = routeMetrics.maxSpeedKmh
    val avgSpeed = routeMetrics.avgSpeedKmh
    val stopCount = routeMetrics.stopCount

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xF2070D1E)),
        border = BorderStroke(1.5.dp, Color(0xFF2563EB).copy(alpha = 0.8f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 14.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header: Device Info, Status & Collapse / Close buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(if (isPlaybackActive) MC.StatusOnline.copy(alpha = 0.2f) else MC.AccentPrimary.copy(alpha = 0.2f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaybackActive) Icons.Default.DirectionsCar else Icons.Default.Route,
                            contentDescription = null,
                            tint = if (isPlaybackActive) MC.StatusOnline else MC.AccentPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = device?.name ?: "Route Playback",
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (routeHistory.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isPlaybackActive) MC.StatusOnline.copy(alpha = 0.2f) else Color(0xFF1E293B),
                                    border = BorderStroke(1.dp, if (isPlaybackActive) MC.StatusOnline else Color(0xFF475569))
                                ) {
                                    Text(
                                        text = if (isPlaybackActive) "STREAMING" else "PAUSED",
                                        color = if (isPlaybackActive) MC.StatusOnline else Color(0xFF94A3B8),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        val plate = device?.attributes?.get("plate")?.toString()
                            ?: device?.attributes?.get("license_plate")?.toString()
                            ?: device?.uniqueId ?: ""
                        val rangeSummary = if (playbackRangeMode == "Custom") {
                            TelemetrySanitizerService.formatCustomRangeLabel(
                                customStartCalendar.timeInMillis,
                                customEndCalendar.timeInMillis
                            )
                        } else {
                            predefinedRange
                        }
                        Text(
                            text = if (routeHistory.isNotEmpty()) "${routeHistory.size} crumbs • $rangeSummary" else "Select date & time to replay ($plate)",
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Range Filter Toggle Button
                    IconButton(
                        onClick = { showRangeFilter = !showRangeFilter },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DateRange,
                            contentDescription = "Time Filter",
                            tint = if (showRangeFilter) MC.AccentPrimary else Color.LightGray,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Minimize / Expand Toggle Button
                    IconButton(
                        onClick = { isExpanded = !isExpanded },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "Toggle Expand",
                            tint = Color.LightGray,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Close Button
                    IconButton(
                        onClick = onClosePlayback,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Playback",
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Expandable Range Query Configuration
            AnimatedVisibility(visible = showRangeFilter || routeHistory.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF0F172A),
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Historical Range Selection",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier
                                    .background(Color(0xFF1E293B), RoundedCornerShape(10.dp))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (playbackRangeMode == "Predefined") MC.AccentPrimary else Color.Transparent)
                                        .clickable { onSetPlaybackRangeMode("Predefined") }
                                        .testTag("panel_mode_quick")
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Quick", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (playbackRangeMode == "Custom") MC.AccentPrimary else Color.Transparent)
                                        .clickable { onSetPlaybackRangeMode("Custom") }
                                        .testTag("panel_mode_custom")
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Custom", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        val isCustomRangeValid = playbackRangeMode != "Custom" ||
                            TelemetrySanitizerService.isValidCustomRange(
                                customStartCalendar.timeInMillis,
                                customEndCalendar.timeInMillis
                            )

                        if (playbackRangeMode == "Predefined") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf("1h", "6h", "12h", "24h", "Today", "Yesterday").forEach { range ->
                                    val isSelected = predefinedRange == range
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .background(
                                                color = if (isSelected) MC.AccentPrimary else Color(0xFF1E293B),
                                                shape = RoundedCornerShape(8.dp)
                                            )
                                            .clickable(enabled = device != null && !historyLoading) {
                                                onSetPredefinedRange(range)
                                                fetchPredefinedRange(range)
                                            }
                                            .padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = range,
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        } else {
                            val dateFmt = remember { SimpleDateFormat("MMM dd, yyyy", Locale.US) }
                            val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }

                            // Custom Start Date & Time
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Start Date & Time", color = MC.TextSecondary, style = MaterialTheme.typography.labelSmall)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { openDatePicker(true) },
                                        border = BorderStroke(1.dp, MC.Surface3),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .weight(1.4f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("panel_start_date_button"),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.Default.DateRange, contentDescription = "Select start date", tint = MC.AccentPrimary, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(dateFmt.format(customStartCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { openTimePicker(true) },
                                        border = BorderStroke(1.dp, MC.Surface3),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("panel_start_time_button"),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.Default.AccessTime, contentDescription = "Select start time", tint = MC.AccentPrimary, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(timeFmt.format(customStartCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                    }
                                }
                            }

                            // Custom End Date & Time
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("End Date & Time", color = MC.TextSecondary, style = MaterialTheme.typography.labelSmall)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { openDatePicker(false) },
                                        border = BorderStroke(1.dp, MC.Surface3),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .weight(1.4f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("panel_end_date_button"),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.Default.DateRange, contentDescription = "Select end date", tint = MC.StatusOnline, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(dateFmt.format(customEndCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { openTimePicker(false) },
                                        border = BorderStroke(1.dp, MC.Surface3),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("panel_end_time_button"),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.Default.AccessTime, contentDescription = "Select end time", tint = MC.StatusOnline, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(timeFmt.format(customEndCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                    }
                                }
                            }

                            if (!isCustomRangeValid) {
                                Surface(
                                    color = MC.StatusOffline.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Default.Warning, contentDescription = "Invalid range warning", tint = MC.StatusOffline, modifier = Modifier.size(15.dp))
                                        Text(
                                            text = "End date and time must be after start date and time.",
                                            color = MC.StatusOffline,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = {
                                if (device != null) {
                                    if (playbackRangeMode == "Predefined") {
                                        fetchPredefinedRange(predefinedRange)
                                    } else {
                                        onFetchHistory(device.id, customStartCalendar.time, customEndCalendar.time)
                                    }
                                    showRangeFilter = false
                                }
                            },
                            enabled = device != null && !historyLoading && isCustomRangeValid,
                            colors = ButtonDefaults.buttonColors(containerColor = MC.StatusOnline),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("panel_load_history_button")
                        ) {
                            if (historyLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Fetching from Traccar API...", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Load Historical Coordinates", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (routeHistory.isEmpty() && !historyLoading) {
                            Text(
                                text = "Select a preset or custom date/time range to stream coordinates.",
                                color = Color(0xFF94A3B8),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            // Main Playback Controls Section (when route history is loaded and expanded)
            if (routeHistory.isNotEmpty() && isExpanded) {
                // Telemetry Readout Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        val timeStr = TelemetrySanitizerService.formatIsoToLocalDisplay(
                            currentPoint?.fixTime ?: currentPoint?.deviceTime,
                            "yyyy-MM-dd HH:mm:ss"
                        )
                        Text(
                            text = if (timeStr == "N/A") "--:--:--" else timeStr,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Crumb ${playbackStepIndex + 1}/${routeHistory.size} • ${UnitFormatter.distance(currentDistanceKm, isMetric)} of ${UnitFormatter.distance(totalDistanceKm, isMetric)}",
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF0F172A),
                            border = BorderStroke(1.dp, MC.StatusOnline.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Speed, contentDescription = null, tint = MC.StatusOnline, modifier = Modifier.size(14.dp))
                                Text(
                                    text = UnitFormatter.speed(currentPoint?.speedKmh ?: 0.0, isMetric),
                                    color = MC.StatusOnline,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF0F172A),
                            border = BorderStroke(1.dp, MC.AccentPrimary.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Navigation, contentDescription = null, tint = MC.AccentPrimary, modifier = Modifier.size(13.dp))
                                Text(
                                    text = "${currentPoint?.course?.toInt() ?: 0}°",
                                    color = MC.AccentPrimary,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Interactive Timeline Scrubbing Slider
                Slider(
                    value = playbackStepIndex.toFloat(),
                    onValueChange = {
                        onUpdatePlaybackStepIndex(it.toInt())
                    },
                    valueRange = 0f..(routeHistory.size - 1).toFloat().coerceAtLeast(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = MC.StatusOnline,
                        activeTrackColor = MC.StatusOnline,
                        inactiveTrackColor = Color(0xFF1E293B)
                    ),
                    modifier = Modifier.fillMaxWidth().height(24.dp)
                )

                // Media Action Buttons & Speed Multipliers
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Playback Transport Buttons
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Rewind to 0
                        IconButton(
                            onClick = { onUpdatePlaybackStepIndex(0) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Rewind", tint = Color.LightGray, modifier = Modifier.size(18.dp))
                        }

                        // Step Back 1 crumb
                        IconButton(
                            onClick = {
                                if (playbackStepIndex > 0) onUpdatePlaybackStepIndex(playbackStepIndex - 1)
                            },
                            enabled = playbackStepIndex > 0,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.FastRewind,
                                contentDescription = "Step Back",
                                tint = if (playbackStepIndex > 0) Color.LightGray else Color(0xFF475569),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Play / Pause Button
                        IconButton(
                            onClick = onTogglePlayback,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isPlaybackActive) MC.StatusOnline else MC.AccentPrimary)
                                .size(38.dp)
                        ) {
                            Icon(
                                imageVector = if (isPlaybackActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaybackActive) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        // Step Forward 1 crumb
                        IconButton(
                            onClick = {
                                if (playbackStepIndex < routeHistory.size - 1) onUpdatePlaybackStepIndex(playbackStepIndex + 1)
                            },
                            enabled = playbackStepIndex < routeHistory.size - 1,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.FastForward,
                                contentDescription = "Step Forward",
                                tint = if (playbackStepIndex < routeHistory.size - 1) Color.LightGray else Color(0xFF475569),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Loop Toggle
                        IconButton(
                            onClick = onTogglePlaybackLoop,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.Repeat,
                                contentDescription = "Loop Playback",
                                tint = if (playbackLoop) MC.StatusOnline else Color(0xFF64748B),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        // Camera Follow Lock Toggle
                        IconButton(
                            onClick = onToggleCameraFollowLock,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = if (isCameraFollowLocked) Icons.Default.CenterFocusStrong else Icons.Default.CenterFocusWeak,
                                contentDescription = "Lock Camera",
                                tint = if (isCameraFollowLocked) Color(0xFF38BDF8) else Color(0xFF64748B),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    // Speed Multiplier Chips
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        listOf(1, 2, 5, 10, 20, 50).forEach { speed ->
                            val isSelected = playbackSpeedMultiplier == speed
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isSelected) MC.StatusOnline else Color(0xFF1E293B))
                                    .clickable { onSetPlaybackSpeedMultiplier(speed) }
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "${speed}x",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }

                // Route Telemetry Summary Row
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0x990F172A),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Total Dist", color = Color.Gray, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                            Text(UnitFormatter.distance(totalDistanceKm, isMetric), color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        Box(modifier = Modifier.height(18.dp).width(1.dp).background(Color(0xFF334155)))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Max Speed", color = Color.Gray, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                            Text(UnitFormatter.speed(maxSpeed, isMetric), color = Color(0xFFFBBF24), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        Box(modifier = Modifier.height(18.dp).width(1.dp).background(Color(0xFF334155)))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Avg Speed", color = Color.Gray, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                            Text(UnitFormatter.speed(avgSpeed, isMetric), color = Color(0xFF34D399), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        Box(modifier = Modifier.height(18.dp).width(1.dp).background(Color(0xFF334155)))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Stops", color = Color.Gray, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                            Text("$stopCount", color = Color(0xFFF87171), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
