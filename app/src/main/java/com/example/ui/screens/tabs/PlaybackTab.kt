package com.example.ui.screens.tabs

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.db.CachedDevice
import com.example.data.model.Device
import com.example.data.model.Position
import com.example.ui.map.MapMarker
import com.example.ui.map.SlippyMap
import com.example.ui.screens.components.MapStyleControlLayer
import com.example.ui.theme.MC
import com.example.ui.viewmodel.TraccarViewModel
import com.example.util.TelemetrySanitizerService
import com.example.util.UnitFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun PlaybackTab(
    viewModel: TraccarViewModel,
    devices: List<Device>,
    cachedDevices: List<CachedDevice>,
    routeHistory: List<Position>,
    historyLoading: Boolean,
    selectedDeviceId: Long?,
    hasPendingCustomPlayback: Boolean = false,
    isPlaybackActive: Boolean,
    onSetPlaybackActive: (Boolean) -> Unit,
    playbackStepIndex: Int,
    onSetPlaybackStepIndex: (Int) -> Unit,
    playbackSpeedMultiplier: Int,
    onSetPlaybackSpeedMultiplier: (Int) -> Unit,
    playbackLoop: Boolean,
    onSetPlaybackLoop: (Boolean) -> Unit,
    animatedPlaybackLat: Double?,
    animatedPlaybackLng: Double?,
    animatedPlaybackCourse: Float?,
    isCameraFollowLocked: Boolean,
    onSetCameraFollowLocked: (Boolean) -> Unit,
    playbackRangeMode: String,
    onSetPlaybackRangeMode: (String) -> Unit,
    predefinedRange: String,
    onSetPredefinedRange: (String) -> Unit,
    customStartCalendar: Calendar,
    onSetCustomStartCalendar: (Calendar) -> Unit,
    customEndCalendar: Calendar,
    onSetCustomEndCalendar: (Calendar) -> Unit,
    mapProviderStyle: String,
    markerLabelStyle: String,
    markerIconStyle: String,
    customIconUri: String?,
    colorMoving: String,
    colorIdle: String,
    colorOffline: String,
    markerTriggerMode: String,
    infoCardFields: String,
    onNavigateBack: () -> Unit,
    onResetMapState: () -> Unit
) {
    DisposableEffect(Unit) {
        onDispose {
            onResetMapState()
        }
    }

    var playbackSelectedDeviceId by remember(selectedDeviceId) { mutableStateOf<Long?>(selectedDeviceId) }
    var isQueryConfigExpanded by remember(routeHistory.isEmpty()) { mutableStateOf(routeHistory.isEmpty()) }
    val context = LocalContext.current

    val activeDevicesList = remember(devices, cachedDevices) {
        if (devices.isNotEmpty()) devices else cachedDevices.map { cached ->
            Device(id = cached.id, name = cached.name, uniqueId = cached.uniqueId, status = cached.status, lastUpdate = cached.lastUpdate, category = cached.category)
        }
    }

    LaunchedEffect(selectedDeviceId, activeDevicesList) {
        if (playbackSelectedDeviceId == null && activeDevicesList.isNotEmpty()) {
            playbackSelectedDeviceId = activeDevicesList.first().id
        }
    }

    val fetchQuickRangeForDevice: (Long, String) -> Unit = { devId, rangeKey ->
        onSetPlaybackActive(false)
        onSetPlaybackStepIndex(0)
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
        viewModel.loadPlaybackHistoryRange(devId, fromTime, now)
    }

    var hasAutoFetchedOnOpen by remember(playbackSelectedDeviceId) { mutableStateOf(false) }
    LaunchedEffect(playbackSelectedDeviceId, hasPendingCustomPlayback) {
        val devId = playbackSelectedDeviceId ?: return@LaunchedEffect
        if (!hasAutoFetchedOnOpen && !hasPendingCustomPlayback && playbackRangeMode == "Predefined" && routeHistory.isEmpty() && !historyLoading) {
            hasAutoFetchedOnOpen = true
            fetchQuickRangeForDevice(devId, predefinedRange)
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

    val calculateCumulativeDistance: (List<Position>, Int) -> Double = { trail, endIndex ->
        if (trail.isEmpty()) {
            0.0
        } else {
            val limit = endIndex.coerceIn(0, trail.size - 1)
            routeMetrics.cumulativeDistanceKm.getOrElse(limit) { 0.0 }
        }
    }

    // Date and Time picker triggers
    val selectDate = { isStart: Boolean ->
        val currentCal = if (isStart) customStartCalendar else customEndCalendar
        val datePickerDialog = DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                val newCal = Calendar.getInstance().apply {
                    time = currentCal.time
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, dayOfMonth)
                }
                if (isStart) {
                    onSetCustomStartCalendar(newCal)
                } else {
                    onSetCustomEndCalendar(newCal)
                }
                onSetPlaybackActive(false)
                onSetPlaybackStepIndex(0)
            },
            currentCal.get(Calendar.YEAR),
            currentCal.get(Calendar.MONTH),
            currentCal.get(Calendar.DAY_OF_MONTH)
        )
        datePickerDialog.show()
    }

    val selectTime = { isStart: Boolean ->
        val currentCal = if (isStart) customStartCalendar else customEndCalendar
        val timePickerDialog = TimePickerDialog(
            context,
            { _, hourOfDay, minute ->
                val newCal = Calendar.getInstance().apply {
                    time = currentCal.time
                    set(Calendar.HOUR_OF_DAY, hourOfDay)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                }
                if (isStart) {
                    onSetCustomStartCalendar(newCal)
                } else {
                    onSetCustomEndCalendar(newCal)
                }
                onSetPlaybackActive(false)
                onSetPlaybackStepIndex(0)
            },
            currentCal.get(Calendar.HOUR_OF_DAY),
            currentCal.get(Calendar.MINUTE),
            true // 24-hour format
        )
        timePickerDialog.show()
    }

    val realtimePositions by viewModel.realtimePositions.collectAsState()
    val selectedLivePosition = playbackSelectedDeviceId?.let { realtimePositions[it] }
        ?.takeIf { !it.latitude.isNaN() && !it.longitude.isNaN() && it.latitude != 0.0 && it.longitude != 0.0 }

    var playbackMapLat by remember { mutableStateOf(selectedLivePosition?.latitude ?: 8.7832) }
    var playbackMapLng by remember { mutableStateOf(selectedLivePosition?.longitude ?: 38.7405) }
    var playbackMapZoom by remember { mutableStateOf(if (selectedLivePosition != null) 15.5f else 6f) }
    var playbackFocusTrigger by remember { mutableStateOf(0) }
    var playbackFitRouteTrigger by remember { mutableStateOf(0) }

    // Center on live vehicle coordinate while waiting for route history to load
    LaunchedEffect(playbackSelectedDeviceId, selectedLivePosition?.latitude, selectedLivePosition?.longitude, routeHistory.isEmpty()) {
        if (routeHistory.isEmpty() && selectedLivePosition != null) {
            playbackMapLat = selectedLivePosition.latitude
            playbackMapLng = selectedLivePosition.longitude
            if (playbackMapZoom < 12f) {
                playbackMapZoom = 15.5f
            }
        }
    }

    // Auto-fit camera bounds when route history is fetched
    LaunchedEffect(routeHistory) {
        if (routeHistory.isNotEmpty()) {
            val bounds = com.example.ui.map.calculatePositionBoundsFit(routeHistory)
            if (bounds != null) {
                playbackMapLat = bounds.first
                playbackMapLng = bounds.second
                playbackMapZoom = bounds.third
                onSetCameraFollowLocked(false)
            }
            isQueryConfigExpanded = false // Collapse query box for maximum map space
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Top Bar Navigation for Playback Screen
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                val currentDeviceName = devices.find { it.id == playbackSelectedDeviceId }?.name
                    ?: cachedDevices.find { it.id == playbackSelectedDeviceId }?.name
                    ?: "Select Device"
                Column {
                    Text("Route Playback", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (playbackSelectedDeviceId != null) {
                        Text(currentDeviceName, color = Color(0xFF60A5FA), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (routeHistory.isNotEmpty()) {
                Button(
                    onClick = { isQueryConfigExpanded = !isQueryConfigExpanded },
                    colors = ButtonDefaults.buttonColors(containerColor = if (isQueryConfigExpanded) Color(0xFF334155) else Color(0xFF2563EB)),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(28.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isQueryConfigExpanded) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isQueryConfigExpanded) "Close" else "Filter", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 1. Sleek Query Configuration Deck (Expanded or Collapsed Banner)
        if (!isQueryConfigExpanded && routeHistory.isNotEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0x990F172A)),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val rangeLabel = if (playbackRangeMode == "Predefined") {
                        "Period: $predefinedRange • ${routeHistory.size} crumbs"
                    } else {
                        "${TelemetrySanitizerService.formatCustomRangeLabel(customStartCalendar.timeInMillis, customEndCalendar.timeInMillis)} • ${routeHistory.size} crumbs"
                    }
                    Text(
                        text = rangeLabel,
                        color = MC.StatusOnline,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Button(
                        onClick = { isQueryConfigExpanded = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MC.AccentPrimary),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("playback_change_range_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Change", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            // Full Expanded Query Deck
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0x990F172A)),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color(0xFF3B82F6), modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Historical Playback Query", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        }
                        if (routeHistory.isNotEmpty()) {
                            IconButton(
                                onClick = { isQueryConfigExpanded = false },
                                modifier = Modifier.size(20.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close Query", tint = Color.Gray, modifier = Modifier.size(14.dp))
                            }
                        }
                    }

                    // Asset Unit Picker - Compact list with Search
                    val activeDevices = if (devices.isNotEmpty()) devices else cachedDevices.map { cached ->
                        Device(id = cached.id, name = cached.name, uniqueId = cached.uniqueId, status = cached.status, lastUpdate = cached.lastUpdate, category = cached.category)
                    }

                    if (activeDevices.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            var playbackDeviceSearch by remember { mutableStateOf("") }
                            OutlinedTextField(
                                value = playbackDeviceSearch,
                                onValueChange = { playbackDeviceSearch = it },
                                placeholder = { Text("Filter devices...", style = MaterialTheme.typography.labelSmall, color = Color.Gray) },
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF3B82F6), modifier = Modifier.size(14.dp)) },
                                trailingIcon = {
                                    if (playbackDeviceSearch.isNotEmpty()) {
                                        IconButton(onClick = { playbackDeviceSearch = "" }, modifier = Modifier.size(18.dp)) {
                                            Icon(Icons.Default.Clear, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(12.dp))
                                        }
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedContainerColor = Color(0x441E293B),
                                    unfocusedContainerColor = Color(0x221E293B),
                                    focusedBorderColor = Color(0xFF3B82F6),
                                    unfocusedBorderColor = Color(0xFF334155)
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth().height(40.dp)
                            )

                            val filteredPlaybackDevices = activeDevices.filter { dev ->
                                if (playbackDeviceSearch.isBlank()) true else {
                                    dev.name.contains(playbackDeviceSearch, ignoreCase = true) ||
                                    dev.uniqueId.contains(playbackDeviceSearch, ignoreCase = true) ||
                                    dev.model?.contains(playbackDeviceSearch, ignoreCase = true) == true ||
                                    dev.phone?.contains(playbackDeviceSearch, ignoreCase = true) == true ||
                                    dev.attributes["plate"]?.toString()?.contains(playbackDeviceSearch, ignoreCase = true) == true ||
                                    dev.attributes["license_plate"]?.toString()?.contains(playbackDeviceSearch, ignoreCase = true) == true ||
                                    dev.attributes["reg"]?.toString()?.contains(playbackDeviceSearch, ignoreCase = true) == true ||
                                    dev.attributes["customName"]?.toString()?.contains(playbackDeviceSearch, ignoreCase = true) == true ||
                                    dev.attributes["vehicleName"]?.toString()?.contains(playbackDeviceSearch, ignoreCase = true) == true
                                }
                            }

                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(filteredPlaybackDevices) { dev ->
                                    val isSelected = playbackSelectedDeviceId == dev.id
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isSelected) Color(0xCC2563EB) else Color(0x661E293B)
                                        ),
                                        border = BorderStroke(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) Color(0xFF60A5FA) else Color(0xFF334155)
                                        ),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .clickable {
                                                if (playbackSelectedDeviceId != dev.id) {
                                                    playbackSelectedDeviceId = dev.id
                                                    onSetPlaybackActive(false)
                                                    onSetPlaybackStepIndex(0)
                                                    viewModel.clearRouteHistory()
                                                }
                                            }
                                            .widthIn(min = 100.dp, max = 135.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(if (dev.status == "online") Color(0xFF10B981) else Color(0xFF94A3B8))
                                            )
                                             Column {
                                                Text(
                                                    text = dev.name,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Bold,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                val plateOrModel = dev.attributes["plate"]?.toString() ?: dev.attributes["license_plate"]?.toString() ?: dev.attributes["reg"]?.toString() ?: dev.model ?: dev.attributes["customName"]?.toString()
                                                if (!plateOrModel.isNullOrBlank()) {
                                                    Text(
                                                        text = plateOrModel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (isSelected) Color(0xFFE0F2FE) else Color(0xFF60A5FA),
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0xFF1E293B))

                    // Time Selection Mode Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Period Mode:", color = MC.TextSecondary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier
                                .background(MC.Surface2, RoundedCornerShape(12.dp))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 68.dp, minHeight = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (playbackRangeMode == "Predefined") MC.AccentPrimary else Color.Transparent)
                                    .clickable { onSetPlaybackRangeMode("Predefined") }
                                    .testTag("playback_mode_quick")
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Quick", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 68.dp, minHeight = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (playbackRangeMode == "Custom") MC.AccentPrimary else Color.Transparent)
                                    .clickable { onSetPlaybackRangeMode("Custom") }
                                    .testTag("playback_mode_custom")
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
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
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("1h", "6h", "12h", "24h", "Today", "Yesterday").forEach { range ->
                                val isRangeSelected = predefinedRange == range
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .background(
                                            color = if (isRangeSelected) MC.AccentPrimary else MC.Surface2,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable(enabled = !historyLoading) {
                                            onSetPredefinedRange(range)
                                            playbackSelectedDeviceId?.let { devId ->
                                                fetchQuickRangeForDevice(devId, range)
                                            }
                                        }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(range, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                        }
                    } else {
                        val dateDisplayFmt = remember { SimpleDateFormat("MMM dd, yyyy", Locale.US) }
                        val timeDisplayFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }

                        // Custom Start Date & Time Pickers
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Start Date & Time", color = MC.TextSecondary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { selectDate(true) },
                                    border = BorderStroke(1.dp, MC.Surface3),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("playback_start_date_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Default.DateRange, contentDescription = "Select start date", tint = MC.AccentPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(dateDisplayFmt.format(customStartCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { selectTime(true) },
                                    border = BorderStroke(1.dp, MC.Surface3),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("playback_start_time_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Default.AccessTime, contentDescription = "Select start time", tint = MC.AccentPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(timeDisplayFmt.format(customStartCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                }
                            }
                        }

                        // Custom End Date & Time Pickers
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("End Date & Time", color = MC.TextSecondary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { selectDate(false) },
                                    border = BorderStroke(1.dp, MC.Surface3),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("playback_end_date_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Default.DateRange, contentDescription = "Select end date", tint = MC.StatusOnline, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(dateDisplayFmt.format(customEndCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { selectTime(false) },
                                    border = BorderStroke(1.dp, MC.Surface3),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("playback_end_time_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Default.AccessTime, contentDescription = "Select end time", tint = MC.StatusOnline, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(timeDisplayFmt.format(customEndCalendar.time), style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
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

                    // Fetch Action Button
                    Button(
                        onClick = {
                            playbackSelectedDeviceId?.let { id ->
                                if (playbackRangeMode == "Predefined") {
                                    fetchQuickRangeForDevice(id, predefinedRange)
                                } else {
                                    onSetPlaybackActive(false)
                                    onSetPlaybackStepIndex(0)
                                    viewModel.loadPlaybackHistoryRange(id, customStartCalendar.time, customEndCalendar.time)
                                }
                            }
                        },
                        enabled = playbackSelectedDeviceId != null && !historyLoading && isCustomRangeValid,
                        colors = ButtonDefaults.buttonColors(containerColor = MC.StatusOnline),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("playback_fetch_button")
                    ) {
                        if (historyLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Loading Historical Coordinates...", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Fetch & Stream Route History", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // 2. Main Interactive Map & Playback View (Always mount GoogleMap early so SDK initializes in parallel with API fetches)
        val activePlaybackDeviceId = playbackSelectedDeviceId
        val hasRoute = routeHistory.isNotEmpty() && activePlaybackDeviceId != null
        val currentPoint = routeHistory.getOrNull(playbackStepIndex) ?: routeHistory.firstOrNull()
        val playLat = if (hasRoute && currentPoint != null) {
            animatedPlaybackLat ?: currentPoint.latitude
        } else {
            selectedLivePosition?.latitude ?: playbackMapLat
        }
        val playLng = if (hasRoute && currentPoint != null) {
            animatedPlaybackLng ?: currentPoint.longitude
        } else {
            selectedLivePosition?.longitude ?: playbackMapLng
        }
        val playCourse = if (hasRoute && currentPoint != null) {
            animatedPlaybackCourse ?: currentPoint.course.toFloat()
        } else {
            selectedLivePosition?.course?.toFloat() ?: 0f
        }
        val deviceName = activePlaybackDeviceId?.let { devId ->
            devices.find { it.id == devId }?.name
                ?: cachedDevices.find { it.id == devId }?.name
        } ?: "Playback Unit"

        val mapMarkers = remember(hasRoute, activePlaybackDeviceId, currentPoint, selectedLivePosition, playLat, playLng, playCourse, deviceName) {
            when {
                hasRoute && currentPoint != null && activePlaybackDeviceId != null -> listOf(
                    MapMarker(
                        id = 99999 + activePlaybackDeviceId,
                        name = deviceName,
                        latitude = playLat,
                        longitude = playLng,
                        course = playCourse,
                        status = "online",
                        speedKmh = currentPoint.speedKmh,
                        altitude = currentPoint.altitude,
                        lastUpdate = currentPoint.deviceTime,
                        address = currentPoint.address,
                        accuracy = currentPoint.accuracy
                    )
                )
                !hasRoute && selectedLivePosition != null && activePlaybackDeviceId != null -> listOf(
                    MapMarker(
                        id = activePlaybackDeviceId,
                        name = deviceName,
                        latitude = selectedLivePosition.latitude,
                        longitude = selectedLivePosition.longitude,
                        course = selectedLivePosition.course.toFloat(),
                        status = if (selectedLivePosition.speedKmh > 1.0) "online" else "idle",
                        speedKmh = selectedLivePosition.speedKmh,
                        altitude = selectedLivePosition.altitude,
                        lastUpdate = selectedLivePosition.deviceTime,
                        address = selectedLivePosition.address,
                        accuracy = selectedLivePosition.accuracy
                    )
                )
                else -> emptyList()
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Upper portion: SlippyMap (Mounted immediately so Maps never cold-starts after coordinates arrive)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
            ) {
                LaunchedEffect(hasRoute, playbackStepIndex, isCameraFollowLocked, isPlaybackActive) {
                    if (hasRoute && (isCameraFollowLocked || isPlaybackActive)) {
                        playbackMapLat = playLat
                        playbackMapLng = playLng
                        if (playbackMapZoom < 15.5f) {
                            playbackMapZoom = 17.2f
                        }
                    }
                }

                SlippyMap(
                    modifier = Modifier.fillMaxSize(),
                    initialCenterLat = playbackMapLat,
                    initialCenterLng = playbackMapLng,
                    initialZoom = playbackMapZoom,
                    recenterTriggerKey = if (hasRoute && isCameraFollowLocked) playbackStepIndex else null,
                    focusZoom = playbackMapZoom,
                    forceFocusTrigger = playbackFocusTrigger,
                    fitRouteTrigger = playbackFitRouteTrigger,
                    isPlaybackPlaying = isPlaybackActive,
                    onViewportChanged = { lat, lng, zm ->
                        if (!isCameraFollowLocked && !isPlaybackActive) {
                            playbackMapLat = lat
                            playbackMapLng = lng
                            playbackMapZoom = zm
                        }
                    },
                    onUserInteraction = {
                        onSetCameraFollowLocked(false)
                    },
                    markers = mapMarkers,
                    routePath = routeHistory,
                    playbackStepIndex = if (hasRoute) playbackStepIndex else -1,
                    animatedPlaybackLat = if (hasRoute) animatedPlaybackLat else null,
                    animatedPlaybackLng = if (hasRoute) animatedPlaybackLng else null,
                    animatedPlaybackCourse = if (hasRoute) animatedPlaybackCourse else null,
                    selectedMarkerId = if (hasRoute && activePlaybackDeviceId != null) 99999 + activePlaybackDeviceId else activePlaybackDeviceId,
                    isDarkMode = true,
                    mapStyle = mapProviderStyle,
                    markerLabelType = markerLabelStyle,
                    markerIconStyle = markerIconStyle,
                    customIconUri = customIconUri,
                    geofences = emptyList(),
                    colorMoving = colorMoving,
                    colorIdle = colorIdle,
                    colorOffline = colorOffline,
                    markerTriggerMode = markerTriggerMode,
                    infoCardFields = infoCardFields
                )

                MapStyleControlLayer(
                    mapProviderStyle = mapProviderStyle,
                    onStyleSelected = { viewModel.setMapProviderStyle(it) },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                )

                if (hasRoute) {
                    // Camera & Location HUD overlay
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Max Tracking Zoom Button
                        Box(
                            modifier = Modifier
                                .background(if (playbackMapZoom >= 17.5f) Color(0xFF10B981) else Color(0xCC0F172A), RoundedCornerShape(6.dp))
                                .clickable {
                                    playbackMapLat = playLat
                                    playbackMapLng = playLng
                                    playbackMapZoom = 18.0f
                                    onSetCameraFollowLocked(true)
                                    playbackFocusTrigger++
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.ZoomIn, contentDescription = "Max Zoom", tint = Color.White, modifier = Modifier.size(11.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Max Zoom", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }

                        // Fit Route Bounds Button
                        Box(
                            modifier = Modifier
                                .background(Color(0xCC0F172A), RoundedCornerShape(6.dp))
                                .clickable {
                                    onSetCameraFollowLocked(false)
                                    playbackFitRouteTrigger++
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.ZoomOutMap, contentDescription = "Fit Route", tint = Color(0xFF60A5FA), modifier = Modifier.size(11.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Fit Trail", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }

                        // Follow Lock Toggle
                        Box(
                            modifier = Modifier
                                .background(if (isCameraFollowLocked) Color(0xCC2563EB) else Color(0xCC0F172A), RoundedCornerShape(6.dp))
                                .clickable {
                                    val nextLock = !isCameraFollowLocked
                                    onSetCameraFollowLocked(nextLock)
                                    if (nextLock) {
                                        playbackMapLat = playLat
                                        playbackMapLng = playLng
                                        if (playbackMapZoom < 15.5f) playbackMapZoom = 17.2f
                                        playbackFocusTrigger++
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (isCameraFollowLocked) "Cam Locked" else "Cam Free",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Vertical Floating Zoom Controls on Bottom-Right of map
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(Color(0xDD0F172A), RoundedCornerShape(6.dp))
                                .border(1.dp, Color(0xFF334155), RoundedCornerShape(6.dp))
                                .clickable {
                                    playbackMapLat = playLat
                                    playbackMapLng = playLng
                                    playbackMapZoom = (playbackMapZoom + 1f).coerceAtMost(19.0f)
                                    onSetCameraFollowLocked(true)
                                    playbackFocusTrigger++
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Zoom In", tint = Color.White, modifier = Modifier.size(16.dp))
                        }

                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(Color(0xDD0F172A), RoundedCornerShape(6.dp))
                                .border(1.dp, Color(0xFF334155), RoundedCornerShape(6.dp))
                                .clickable {
                                    playbackMapLat = playLat
                                    playbackMapLng = playLng
                                    playbackMapZoom = (playbackMapZoom - 1f).coerceAtLeast(4.0f)
                                    onSetCameraFollowLocked(true)
                                    playbackFocusTrigger++
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "Zoom Out", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                } else {
                    // Non-blocking route query status banner at bottom of map
                    Surface(
                        color = Color(0xE60F172A),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFF334155)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(10.dp)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (historyLoading) {
                                    CircularProgressIndicator(
                                        color = MC.StatusOnline,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Route,
                                        contentDescription = null,
                                        tint = MC.AccentPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = when {
                                        historyLoading -> "Streaming historical route coordinates..."
                                        !isQueryConfigExpanded -> "No telemetry history loaded. Tap 'Filter' above."
                                        playbackRangeMode == "Custom" -> "Pick your Start & End date/time above, then tap 'Fetch & Stream Route History'."
                                        else -> "Choose a vehicle and time range above to play back its historical route."
                                    },
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (historyLoading) {
                                LinearProgressIndicator(
                                    color = MC.StatusOnline,
                                    trackColor = Color(0xFF1E293B),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                )
                            }
                        }
                    }
                }
            }

            if (hasRoute && currentPoint != null) {
                // Lower portion: Player Scrubbing Controller Deck
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0x990F172A)),
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        // Telemetry Status Badge Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                val formattedTime = TelemetrySanitizerService.formatIsoToLocalDisplay(
                                    currentPoint.fixTime ?: currentPoint.deviceTime,
                                    "yyyy-MM-dd HH:mm:ss"
                                )
                                Text(
                                    text = if (formattedTime == "N/A") "No Timestamp" else formattedTime,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.ExtraBold
                                )

                                val isMetric = viewModel.sessionManager.unitSystem == "metric"
                                val totalDist = calculateCumulativeDistance(routeHistory, playbackStepIndex)
                                Text(
                                    text = "Crumb ${playbackStepIndex + 1}/${routeHistory.size} • Distance: ${UnitFormatter.distance(totalDist, isMetric)}",
                                    color = Color.Gray,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }

                            val isMetric = viewModel.sessionManager.unitSystem == "metric"
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                                ) {
                                    Text(
                                        text = UnitFormatter.speed(currentPoint.speedKmh, isMetric),
                                        color = Color(0xFF10B981),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                                ) {
                                    Text(
                                        text = UnitFormatter.altitude(currentPoint.altitude, isMetric),
                                        color = Color(0xFF3B82F6),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        // Slider Scrubber Bar
                        Slider(
                            value = playbackStepIndex.toFloat(),
                            onValueChange = {
                                onSetPlaybackActive(false)
                                onSetPlaybackStepIndex(it.toInt())
                            },
                            valueRange = 0f..(routeHistory.size - 1).toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF10B981),
                                activeTrackColor = Color(0xFF10B981),
                                inactiveTrackColor = Color(0xFF1E293B)
                            ),
                            modifier = Modifier.fillMaxWidth().height(20.dp)
                        )

                        // Media Controls & Speed Multipliers
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                // Reset / Stop
                                IconButton(
                                    onClick = {
                                        onSetPlaybackActive(false)
                                        onSetPlaybackStepIndex(0)
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Reset Playback", tint = Color.Gray, modifier = Modifier.size(15.dp))
                                }

                                // Step Backward
                                IconButton(
                                    onClick = {
                                        onSetPlaybackActive(false)
                                        if (playbackStepIndex > 0) onSetPlaybackStepIndex(playbackStepIndex - 1)
                                    },
                                    enabled = playbackStepIndex > 0,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.ArrowBack, contentDescription = "Step Back", tint = if (playbackStepIndex > 0) Color.LightGray else Color.DarkGray, modifier = Modifier.size(15.dp))
                                }

                                // Play / Pause Action
                                IconButton(
                                    onClick = {
                                        if (!isPlaybackActive && routeHistory.isNotEmpty() && playbackStepIndex >= routeHistory.size - 1) {
                                            onSetPlaybackStepIndex(0)
                                        }
                                        val willPlay = !isPlaybackActive
                                        if (willPlay) {
                                            onSetCameraFollowLocked(true)
                                            playbackMapLat = playLat
                                            playbackMapLng = playLng
                                            playbackMapZoom = 17.5f
                                        }
                                        onSetPlaybackActive(willPlay)
                                    },
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (isPlaybackActive) Color(0xFF10B981) else Color(0xFF2563EB))
                                        .size(34.dp)
                                ) {
                                    if (isPlaybackActive) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            modifier = Modifier.size(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(modifier = Modifier.fillMaxHeight().width(3.dp).background(Color.White))
                                            Box(modifier = Modifier.fillMaxHeight().width(3.dp).background(Color.White))
                                        }
                                    } else {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                }

                                // Step Forward
                                IconButton(
                                    onClick = {
                                        onSetPlaybackActive(false)
                                        if (playbackStepIndex < routeHistory.size - 1) onSetPlaybackStepIndex(playbackStepIndex + 1)
                                    },
                                    enabled = playbackStepIndex < routeHistory.size - 1,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.ArrowForward, contentDescription = "Step Forward", tint = if (playbackStepIndex < routeHistory.size - 1) Color.LightGray else Color.DarkGray, modifier = Modifier.size(15.dp))
                                }

                                // Loop Toggle
                                IconButton(
                                    onClick = { onSetPlaybackLoop(!playbackLoop) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Loop repeat", tint = if (playbackLoop) Color(0xFF10B981) else Color.Gray, modifier = Modifier.size(15.dp))
                                }
                            }

                            // Speed Multipliers
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                listOf(1, 2, 5, 10, 20, 50).forEach { s ->
                                    val active = playbackSpeedMultiplier == s
                                    Box(
                                        modifier = Modifier
                                            .background(
                                                color = if (active) Color(0xFF10B981) else Color(0xFF1E293B),
                                                shape = RoundedCornerShape(4.dp)
                                            )
                                            .clickable { onSetPlaybackSpeedMultiplier(s) }
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text("${s}x", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                // Speed Profile Analytics Card
                val maxSpd = routeMetrics.maxSpeedKmh
                val avgSpd = routeMetrics.avgSpeedKmh
                val stoppedCount = routeMetrics.stopCount
                val highSpeedCount = routeMetrics.highSpeedCount

                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0x990F172A)),
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Info, contentDescription = null, tint = Color(0xFF3B82F6), modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Speed Profile", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            }
                            Text("${routeHistory.size} telemetry crumbs", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)), modifier = Modifier.weight(1f)) {
                                Column(modifier = Modifier.padding(6.dp)) {
                                    Text("MAX SPEED", color = Color.Gray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    Text("${String.format("%.1f", maxSpd)} km/h", color = Color(0xFFEF4444), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)), modifier = Modifier.weight(1f)) {
                                Column(modifier = Modifier.padding(6.dp)) {
                                    Text("AVG SPEED", color = Color.Gray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    Text("${String.format("%.1f", avgSpd)} km/h", color = Color(0xFF10B981), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)), modifier = Modifier.weight(1f)) {
                                Column(modifier = Modifier.padding(6.dp)) {
                                    Text("IDLE / STOPPED", color = Color.Gray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    Text("$stoppedCount pts", color = Color(0xFFF59E0B), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }

                        if (highSpeedCount > 0) {
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF451A1A)), modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Speeding events detected (>80 km/h): $highSpeedCount crumbs recorded.", color = Color(0xFFFCA5A5), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
