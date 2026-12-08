package com.example.ui.map

import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import com.example.data.model.Position
import com.example.ui.theme.MC
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.*
import java.util.Locale
import kotlin.math.*

/**
 * Clean data model for a custom Map Marker
 */
data class MapMarker(
    val id: Long,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val info: String = "",
    val course: Float = 0f,
    val status: String = "online",
    val speedKmh: Double = 0.0,
    val category: String? = "car",
    val altitude: Double = 0.0,
    val lastUpdate: String? = null,
    val address: String? = null,
    val accuracy: Double = 0.0,
    val driverName: String? = "Assigned Driver",
    val batteryLevel: Int? = 94,
    val odometerKm: Double? = 14820.5,
    val ignition: Boolean? = true
)

/**
 * Data model for clustering map markers
 */
data class MapCluster(
    val id: Long,
    val centerLat: Double,
    val centerLng: Double,
    val markers: List<MapMarker>,
    val isCluster: Boolean
)

@Stable
data class StableGeofenceList(val list: List<com.example.ui.viewmodel.TraccarViewModel.CustomGeofence>)

@Stable
data class StablePositionList(val list: List<Position>)

@Stable
data class StableClusterList(val list: List<MapCluster>)

@Stable
data class StablePointList(val list: List<Pair<Double, Double>>)

private fun formatLastUpdate(rawTime: String?): String {
    if (rawTime.isNullOrBlank()) return "Just now"
    return try {
        val isoFormat = if (rawTime.contains(".")) {
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
        } else {
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
        }
        val date = isoFormat.parse(rawTime)
        if (date != null) {
            val diffMs = System.currentTimeMillis() - date.time
            val diffSec = diffMs / 1000
            when {
                diffSec < 60 -> "${diffSec.coerceAtLeast(1)}s ago"
                diffSec < 3600 -> "${diffSec / 60}m ago"
                diffSec < 86400 -> "${diffSec / 3600}h ago"
                else -> "${diffSec / 86400}d ago"
            }
        } else "Just now"
    } catch (e: Exception) {
        "Just now"
    }
}

private fun decimateLatLngs(points: List<LatLng>, maxPoints: Int): List<LatLng> {
    if (points.size <= maxPoints || maxPoints < 2) return points
    val result = ArrayList<LatLng>(maxPoints)
    val step = (points.size - 1).toDouble() / (maxPoints - 1).toDouble()
    for (i in 0 until maxPoints - 1) {
        result.add(points[(i * step).toInt()])
    }
    result.add(points.last())
    return result
}

private fun parseHexColor(hex: String, fallback: Color = MC.AccentPrimary): Color {
    return try {
        val clean = hex.removePrefix("#").trim()
        if (clean.length == 6 || clean.length == 8) {
            Color(android.graphics.Color.parseColor("#$clean"))
        } else {
            fallback
        }
    } catch (e: Exception) {
        fallback
    }
}

fun getPixelCoords(lat: Double, lng: Double, z: Int): Pair<Double, Double> {
    return getPixelCoordsCont(lat, lng, z.toDouble())
}

fun getPixelCoordsCont(lat: Double, lng: Double, z: Double): Pair<Double, Double> {
    val totalPixels = 256.0 * (2.0.pow(z))
    val x = ((lng + 180.0) / 360.0) * totalPixels
    val sinLat = sin(lat * PI / 180.0).coerceIn(-0.9999, 0.9999)
    val y = (0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)) * totalPixels
    return Pair(x, y)
}

fun getCoordsFromPixels(px: Double, py: Double, z: Int): Pair<Double, Double> {
    return getCoordsFromPixelsCont(px, py, z.toDouble())
}

fun getCoordsFromPixelsCont(px: Double, py: Double, z: Double): Pair<Double, Double> {
    val totalPixels = 256.0 * (2.0.pow(z))
    val normLng = if (totalPixels > 0) ((px / totalPixels) * 360.0 - 180.0) else 0.0
    val lng = if (normLng < -180.0) normLng + 360.0 else if (normLng > 180.0) normLng - 360.0 else normLng
    val valueForLn = exp(PI * (1.0 - 2.0 * (py / totalPixels).coerceIn(0.0, 1.0)))
    val latRad = 2.0 * atan(valueForLn) - PI / 2.0
    val lat = Math.toDegrees(latRad).coerceIn(-85.0511, 85.0511)
    return Pair(lat, lng)
}

fun calculateBoundsFit(
    markers: List<MapMarker>,
    viewportWidth: Int,
    viewportHeight: Int,
    paddingPx: Int = 100
): Triple<Double, Double, Float>? {
    val validMarkers = markers.filter { it.latitude != 0.0 && it.longitude != 0.0 }
    if (validMarkers.isEmpty()) return null
    if (validMarkers.size == 1) {
        val single = validMarkers.first()
        return Triple(single.latitude, single.longitude, 15f)
    }

    var minX = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE

    for (m in validMarkers) {
        val (x, y) = getPixelCoords(m.latitude, m.longitude, 0)
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }

    val centerX = (minX + maxX) / 2.0
    val centerY = (minY + maxY) / 2.0
    val (centerLat, centerLng) = getCoordsFromPixels(centerX, centerY, 0)

    val deltaX = maxX - minX
    val deltaY = maxY - minY

    val usableWidth = (viewportWidth - 2 * paddingPx).coerceAtLeast(10)
    val usableHeight = (viewportHeight - 2 * paddingPx).coerceAtLeast(10)

    val zoomX = if (deltaX > 1e-6) (ln(usableWidth.toDouble() / deltaX) / ln(2.0)).toFloat() else 21f
    val zoomY = if (deltaY > 1e-6) (ln(usableHeight.toDouble() / deltaY) / ln(2.0)).toFloat() else 21f

    val calculatedZoom = minOf(zoomX, zoomY).coerceIn(2.5f, 18.0f)
    return Triple(centerLat, centerLng, calculatedZoom)
}

fun calculatePositionBoundsFit(
    positions: List<Position>,
    viewportWidth: Int,
    viewportHeight: Int,
    paddingPx: Int = 100
): Triple<Double, Double, Float>? {
    val valid = positions.filter { it.latitude != 0.0 && it.longitude != 0.0 }
    if (valid.isEmpty()) return null
    if (valid.size == 1) return Triple(valid[0].latitude, valid[0].longitude, 16f)

    var minX = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE

    for (p in valid) {
        val (x, y) = getPixelCoords(p.latitude, p.longitude, 0)
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }

    val centerX = (minX + maxX) / 2.0
    val centerY = (minY + maxY) / 2.0
    val (centerLat, centerLng) = getCoordsFromPixels(centerX, centerY, 0)

    val deltaX = maxX - minX
    val deltaY = maxY - minY

    val usableWidth = (viewportWidth - 2 * paddingPx).coerceAtLeast(10)
    val usableHeight = (viewportHeight - 2 * paddingPx).coerceAtLeast(10)

    val zoomX = if (deltaX > 1e-6) (ln(usableWidth.toDouble() / deltaX) / ln(2.0)).toFloat() else 21f
    val zoomY = if (deltaY > 1e-6) (ln(usableHeight.toDouble() / deltaY) / ln(2.0)).toFloat() else 21f

    val calculatedZoom = minOf(zoomX, zoomY).coerceIn(2.5f, 18.0f)
    return Triple(centerLat, centerLng, calculatedZoom)
}

fun calculatePositionBoundsFit(points: List<Position>): Triple<Double, Double, Float>? {
    if (points.isEmpty()) return null
    var minLat = points.first().latitude
    var maxLat = points.first().latitude
    var minLng = points.first().longitude
    var maxLng = points.first().longitude

    for (p in points) {
        if (p.latitude < minLat) minLat = p.latitude
        if (p.latitude > maxLat) maxLat = p.latitude
        if (p.longitude < minLng) minLng = p.longitude
        if (p.longitude > maxLng) maxLng = p.longitude
    }

    val centerLat = (minLat + maxLat) / 2.0
    val centerLng = (minLng + maxLng) / 2.0
    val latDiff = abs(maxLat - minLat)
    val lngDiff = abs(maxLng - minLng)
    val maxDiff = maxOf(latDiff, lngDiff)

    val zoom = when {
        maxDiff > 10.0 -> 5f
        maxDiff > 5.0 -> 7f
        maxDiff > 2.0 -> 9f
        maxDiff > 0.5 -> 11f
        maxDiff > 0.1 -> 13f
        maxDiff > 0.02 -> 15f
        else -> 16f
    }

    return Triple(centerLat, centerLng, zoom)
}

@Composable
fun SlippyMap(
    modifier: Modifier = Modifier,
    initialCenterLat: Double = 8.7832,
    initialCenterLng: Double = 38.7405,
    initialZoom: Float = 6f,
    markers: List<MapMarker> = emptyList(),
    routePath: List<Position> = emptyList(),
    selectedMarkerId: Long? = null,
    onMarkerClick: (Long) -> Unit = {},
    isDarkMode: Boolean = true,
    mapStyle: String = "google_road",
    markerLabelType: String = "name",
    markerIconStyle: String = "car",
    customIconUri: String? = null,
    geofences: List<com.example.ui.viewmodel.TraccarViewModel.CustomGeofence> = emptyList(),
    isGeofenceLayerVisible: Boolean = true,
    highlightedGeofenceId: String? = null,
    onGeofenceClick: (com.example.ui.viewmodel.TraccarViewModel.CustomGeofence) -> Unit = {},
    drawMode: String = "none",
    drawnPoints: List<Pair<Double, Double>> = emptyList(),
    onDrawPointsChanged: (List<Pair<Double, Double>>) -> Unit = {},
    drawnCircleCenter: Pair<Double, Double>? = null,
    drawnCircleRadiusMeters: Double = 1000.0,
    onDrawCircleChanged: (Pair<Double, Double>, Double) -> Unit = { _, _ -> },
    onViewportChanged: (Double, Double, Float) -> Unit = { _, _, _ -> },
    onUserInteraction: () -> Unit = {},
    recenterTriggerKey: Any? = null,
    focusZoom: Float = 18.8f,
    forceFocusTrigger: Any? = null,
    fitRouteTrigger: Int = 0,
    playbackStepIndex: Int = -1,
    animatedPlaybackLat: Double? = null,
    animatedPlaybackLng: Double? = null,
    animatedPlaybackCourse: Float? = null,
    isPlaybackPlaying: Boolean = false,
    colorMoving: String = "#10B981",
    colorIdle: String = "#F59E0B",
    colorOffline: String = "#EF4444",
    markerTriggerMode: String = "click",
    infoCardFields: String = "name,speed,driver,lastUpdate,address,battery,odometer,ignition"
) {
    val googleMapType = remember(mapStyle) {
        when {
            mapStyle.contains("satellite", ignoreCase = true) || mapStyle.contains("hybrid", ignoreCase = true) -> MapType.HYBRID
            mapStyle.contains("terrain", ignoreCase = true) || mapStyle.contains("outdoors", ignoreCase = true) -> MapType.TERRAIN
            else -> MapType.NORMAL
        }
    }

    val mapProperties = remember(googleMapType) {
        MapProperties(
            mapType = googleMapType,
            isTrafficEnabled = false,
            isMyLocationEnabled = false
        )
    }

    val mapUiSettings = remember {
        MapUiSettings(
            zoomControlsEnabled = false,
            compassEnabled = true,
            myLocationButtonEnabled = false,
            mapToolbarEnabled = false,
            rotationGesturesEnabled = true,
            scrollGesturesEnabled = true,
            tiltGesturesEnabled = true,
            zoomGesturesEnabled = true
        )
    }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(initialCenterLat, initialCenterLng), initialZoom)
    }

    val context = LocalContext.current
    var mapInstanceKey by remember { mutableStateOf(0) }
    var isMapReady by remember { mutableStateOf(false) }
    var isTilesLoaded by remember { mutableStateOf(false) }
    var showTilesPill by remember { mutableStateOf(false) }
    var showRetryButton by remember { mutableStateOf(false) }
    var retryTrigger by remember { mutableStateOf(0) }

    LaunchedEffect(mapInstanceKey) {
        try {
            MapsInitializer.initialize(context.applicationContext, MapsInitializer.Renderer.LATEST) {}
        } catch (_: Exception) {
            // Safe fallback if already initialized or Play Services temporarily unavailable
        }
    }

    val targetMarker = remember(markers, selectedMarkerId) {
        selectedMarkerId?.let { id -> markers.find { it.id == id } }
    }

    // Handle camera fly-to animations for selecting, recentering, playback, or fleet fit
    var lastAnimatedSelectedId by remember { mutableStateOf<Long?>(null) }
    var lastHandledFocusTrigger by remember { mutableStateOf<Any?>(null) }
    var lastBoundsFitTrigger by remember { mutableStateOf<Any?>(null) }

    LaunchedEffect(
        isMapReady,
        recenterTriggerKey,
        forceFocusTrigger,
        selectedMarkerId,
        targetMarker?.latitude,
        targetMarker?.longitude,
        isPlaybackPlaying
    ) {
        if (!isMapReady) return@LaunchedEffect
        val isExplicitFocus = forceFocusTrigger != null && forceFocusTrigger != 0 && forceFocusTrigger != lastHandledFocusTrigger
        val hasRecenter = recenterTriggerKey != null
        if (!hasRecenter && !isExplicitFocus) return@LaunchedEffect

        try {
            if (selectedMarkerId != null && routePath.isEmpty()) {
                val targetLat = targetMarker?.latitude?.takeIf { it != 0.0 }
                    ?: initialCenterLat.takeIf { it != 0.0 && !(it == 8.7832 && initialCenterLng == 38.7405) }
                val targetLng = targetMarker?.longitude?.takeIf { it != 0.0 }
                    ?: initialCenterLng.takeIf { it != 0.0 && !(initialCenterLat == 8.7832 && it == 38.7405) }

                if (targetLat != null && targetLng != null) {
                    val isNewSelection = (lastAnimatedSelectedId != selectedMarkerId)
                    val targetLatLng = LatLng(targetLat, targetLng)
                    val currentZoom = cameraPositionState.position.zoom

                    val cameraUpdate = if (isExplicitFocus || isNewSelection || currentZoom < focusZoom - 0.3f) {
                        val desiredZoom = if (isNewSelection) {
                            focusZoom
                        } else {
                            maxOf(currentZoom, focusZoom)
                        }
                        CameraUpdateFactory.newLatLngZoom(targetLatLng, desiredZoom)
                    } else {
                        CameraUpdateFactory.newLatLng(targetLatLng)
                    }

                    val animDuration = if (isExplicitFocus || isNewSelection) 650 else 300
                    cameraPositionState.animate(cameraUpdate, animDuration)
                    lastAnimatedSelectedId = selectedMarkerId
                    lastBoundsFitTrigger = recenterTriggerKey
                    if (forceFocusTrigger != null) {
                        lastHandledFocusTrigger = forceFocusTrigger
                    }
                }
            } else if (routePath.isNotEmpty() && playbackStepIndex >= 0 && playbackStepIndex < routePath.size) {
                lastAnimatedSelectedId = null
                val activePos = routePath[playbackStepIndex]
                val targetLat = (animatedPlaybackLat ?: activePos.latitude).takeIf { it != 0.0 } ?: activePos.latitude
                val targetLng = (animatedPlaybackLng ?: activePos.longitude).takeIf { it != 0.0 } ?: activePos.longitude
                if (targetLat != 0.0 && targetLng != 0.0) {
                    val currentZoom = cameraPositionState.position.zoom
                    val desiredZoom = if (isExplicitFocus) {
                        focusZoom
                    } else if (currentZoom < 15.5f) {
                        17.2f
                    } else {
                        currentZoom
                    }
                    val animDuration = if (isExplicitFocus) 350 else if (isPlaybackPlaying) 140 else 260
                    cameraPositionState.animate(
                        CameraUpdateFactory.newLatLngZoom(LatLng(targetLat, targetLng), desiredZoom),
                        animDuration
                    )
                    lastBoundsFitTrigger = recenterTriggerKey
                    if (forceFocusTrigger != null) {
                        lastHandledFocusTrigger = forceFocusTrigger
                    }
                }
            } else if (selectedMarkerId == null) {
                if (lastAnimatedSelectedId != null) {
                    // Deselected by tapping empty map space: do not snap camera out to all fleet
                    lastAnimatedSelectedId = null
                    lastBoundsFitTrigger = recenterTriggerKey
                } else if (markers.isNotEmpty() && recenterTriggerKey != null && recenterTriggerKey != lastBoundsFitTrigger) {
                    lastBoundsFitTrigger = recenterTriggerKey
                    val fitResult = calculateBoundsFit(markers, 1080, 1920, 150)
                    if (fitResult != null) {
                        cameraPositionState.animate(
                            CameraUpdateFactory.newLatLngZoom(LatLng(fitResult.first, fitResult.second), fitResult.third),
                            450
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Map camera factory may not be ready during early composition/disposal
        }
    }

    // Automatically fit route when playback path is provided and map is ready (or fitRouteTrigger pressed)
    var lastFittedRouteHash by remember { mutableStateOf(0) }
    var lastHandledFitRouteTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(routePath, isMapReady, fitRouteTrigger) {
        if (routePath.isEmpty()) {
            lastFittedRouteHash = 0
            return@LaunchedEffect
        }
        if (!isMapReady) return@LaunchedEffect

        val validPoints = routePath.filter {
            !it.latitude.isNaN() && !it.longitude.isNaN() && it.latitude != 0.0 && it.longitude != 0.0
        }
        if (validPoints.isEmpty()) return@LaunchedEffect

        val currentHash = validPoints.size * 31 + validPoints.first().hashCode() * 17 + validPoints.last().hashCode()
        val isExplicitFit = fitRouteTrigger > 0 && fitRouteTrigger != lastHandledFitRouteTrigger
        if (currentHash == lastFittedRouteHash && !isExplicitFit) return@LaunchedEffect
        lastHandledFitRouteTrigger = fitRouteTrigger

        try {
            val minLat = validPoints.minOf { it.latitude }
            val maxLat = validPoints.maxOf { it.latitude }
            val minLng = validPoints.minOf { it.longitude }
            val maxLng = validPoints.maxOf { it.longitude }

            if (validPoints.size == 1 || (abs(maxLat - minLat) < 0.0003 && abs(maxLng - minLng) < 0.0003)) {
                val first = validPoints.first()
                cameraPositionState.animate(
                    CameraUpdateFactory.newLatLngZoom(LatLng(first.latitude, first.longitude), 16.0f),
                    450
                )
            } else {
                val boundsBuilder = LatLngBounds.Builder()
                validPoints.forEach { boundsBuilder.include(LatLng(it.latitude, it.longitude)) }
                val bounds = boundsBuilder.build()
                cameraPositionState.animate(
                    CameraUpdateFactory.newLatLngBounds(bounds, 120),
                    500
                )
            }
            lastFittedRouteHash = currentHash
        } catch (_: Exception) {
            try {
                val fitResult = calculatePositionBoundsFit(validPoints)
                if (fitResult != null) {
                    cameraPositionState.animate(
                        CameraUpdateFactory.newLatLngZoom(LatLng(fitResult.first, fitResult.second), fitResult.third),
                        450
                    )
                    lastFittedRouteHash = currentHash
                }
            } catch (_: Exception) {
                // Ignore if map view is not initialized yet
            }
        }
    }

    // Unlock camera follow on manual pan/zoom gestures and report viewport changes when settled
    LaunchedEffect(cameraPositionState.isMoving, cameraPositionState.cameraMoveStartedReason) {
        if (cameraPositionState.isMoving &&
            cameraPositionState.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE
        ) {
            onUserInteraction()
        }
        if (!cameraPositionState.isMoving) {
            val target = cameraPositionState.position.target
            val currentZoom = cameraPositionState.position.zoom
            onViewportChanged(target.latitude, target.longitude, currentZoom)
        }
    }

    LaunchedEffect(mapInstanceKey, retryTrigger) {
        showRetryButton = false
        kotlinx.coroutines.delay(6000)
        if (!isMapReady) {
            showRetryButton = true
        }
    }

    LaunchedEffect(isMapReady, isTilesLoaded) {
        if (isMapReady && !isTilesLoaded) {
            showTilesPill = true
            kotlinx.coroutines.delay(4000)
            showTilesPill = false
        } else {
            showTilesPill = false
        }
    }

    val customBitmapPainter = remember(customIconUri) {
        if (!customIconUri.isNullOrEmpty()) {
            try {
                Uri.parse(customIconUri)
            } catch (e: Exception) { null }
        } else null
    }

    Box(modifier = modifier.fillMaxSize()) {
        key(mapInstanceKey) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                properties = mapProperties,
                uiSettings = mapUiSettings,
                onMapLoaded = {
                    isMapReady = true
                    isTilesLoaded = true
                    showRetryButton = false
                },
                onMapClick = { latLng ->
                    onUserInteraction()
                    if (drawMode == "polygon") {
                        onDrawPointsChanged(drawnPoints + Pair(latLng.latitude, latLng.longitude))
                    } else if (drawMode == "circle") {
                        onDrawCircleChanged(Pair(latLng.latitude, latLng.longitude), drawnCircleRadiusMeters)
                    } else {
                        onMarkerClick(-1L)
                    }
                }
            ) {
                @OptIn(MapsComposeExperimentalApi::class)
                MapEffect(mapInstanceKey) { _ ->
                    isMapReady = true
                    showRetryButton = false
                }

                // 1. Geofences Layer (Polygons & Circles)
                if (isGeofenceLayerVisible && geofences.isNotEmpty()) {
                    val hasHighlightedGeofence = highlightedGeofenceId != null && geofences.any { it.id == highlightedGeofenceId }
                    var pulseStrokeWidth = 5f
                    var pulseAlpha = 0.35f
                    if (hasHighlightedGeofence) {
                        val infinitePulse = rememberInfiniteTransition(label = "pulseTransition")
                        val animatedWidth by infinitePulse.animateFloat(
                            initialValue = 5f,
                            targetValue = 15f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(600, easing = FastOutSlowInEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "strokePulse"
                        )
                        val animatedAlpha by infinitePulse.animateFloat(
                            initialValue = 0.25f,
                            targetValue = 0.65f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(600, easing = FastOutSlowInEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "alphaPulse"
                        )
                        pulseStrokeWidth = animatedWidth
                        pulseAlpha = animatedAlpha
                    }

                    geofences.forEach { gf ->
                        val isHighlighted = (gf.id == highlightedGeofenceId)
                        val baseColor = if (isHighlighted) MC.StatusOnline else parseHexColor(gf.colorHex, MC.AccentPrimary)
                        val fillColor = if (isHighlighted) MC.StatusOnline.copy(alpha = pulseAlpha) else baseColor.copy(alpha = 0.25f)
                        val strokeColor = if (isHighlighted) MC.StatusOnline else baseColor.copy(alpha = 0.95f)
                        val currentStrokeWidth = if (isHighlighted) pulseStrokeWidth else 4f

                    if (gf.type == "polygon" && gf.points.size >= 3) {
                        Polygon(
                            points = gf.points.map { LatLng(it.first, it.second) },
                            fillColor = fillColor,
                            strokeColor = strokeColor,
                            strokeWidth = currentStrokeWidth,
                            clickable = true,
                            onClick = { onGeofenceClick(gf) },
                            zIndex = if (isHighlighted) 30f else 10f
                        )

                        // Centroid label badge for polygon
                        if (gf.latitude != 0.0 && gf.longitude != 0.0) {
                            MarkerComposable(
                                state = rememberMarkerState(key = "gf_poly_label_${gf.id}", position = LatLng(gf.latitude, gf.longitude)),
                                zIndex = if (isHighlighted) 35f else 25f,
                                onClick = {
                                    onGeofenceClick(gf)
                                    true
                                }
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MC.Surface1.copy(alpha = 0.92f),
                                    border = BorderStroke(1.2.dp, baseColor.copy(alpha = 0.85f)),
                                    shadowElevation = 6.dp,
                                    modifier = Modifier.clickable { onGeofenceClick(gf) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(baseColor, CircleShape)
                                        )
                                        Text(
                                            text = gf.name,
                                            color = MC.TextPrimary,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    } else if (gf.type == "circle" || gf.type.isEmpty()) {
                        if (gf.latitude != 0.0 && gf.longitude != 0.0 && gf.radiusMeters > 0) {
                            Circle(
                                center = LatLng(gf.latitude, gf.longitude),
                                radius = gf.radiusMeters,
                                fillColor = fillColor,
                                strokeColor = strokeColor,
                                strokeWidth = currentStrokeWidth,
                                clickable = true,
                                onClick = { onGeofenceClick(gf) },
                                zIndex = if (isHighlighted) 30f else 10f
                            )

                            // Centroid label badge for circle
                            MarkerComposable(
                                state = rememberMarkerState(key = "gf_circ_label_${gf.id}", position = LatLng(gf.latitude, gf.longitude)),
                                zIndex = if (isHighlighted) 35f else 25f,
                                onClick = {
                                    onGeofenceClick(gf)
                                    true
                                }
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MC.Surface1.copy(alpha = 0.92f),
                                    border = BorderStroke(1.2.dp, baseColor.copy(alpha = 0.85f)),
                                    shadowElevation = 6.dp,
                                    modifier = Modifier.clickable { onGeofenceClick(gf) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(baseColor, CircleShape)
                                        )
                                        Text(
                                            text = gf.name,
                                            color = MC.TextPrimary,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Drawing Mode Overlays
            if (drawnPoints.isNotEmpty()) {
                val latLngs = drawnPoints.map { LatLng(it.first, it.second) }
                if (latLngs.size >= 3) {
                    Polygon(
                        points = latLngs,
                        fillColor = MC.StatusOnline.copy(alpha = 0.2f),
                        strokeColor = MC.StatusOnline,
                        strokeWidth = 4f
                    )
                } else if (latLngs.size == 2) {
                    Polyline(
                        points = latLngs,
                        color = MC.StatusOnline,
                        width = 6f
                    )
                }
                latLngs.forEachIndexed { idx, pt ->
                    MarkerComposable(
                        state = rememberMarkerState(key = "draw_pt_$idx", position = pt),
                        zIndex = 50f
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .background(MC.StatusOnline, CircleShape)
                                .border(2.dp, MC.TextPrimary, CircleShape)
                        )
                    }
                }
            }
            if (drawnCircleCenter != null) {
                Circle(
                    center = LatLng(drawnCircleCenter.first, drawnCircleCenter.second),
                    radius = drawnCircleRadiusMeters,
                    fillColor = MC.AccentPrimary.copy(alpha = 0.2f),
                    strokeColor = MC.AccentPrimary,
                    strokeWidth = 4f
                )
                MarkerComposable(
                    state = rememberMarkerState(key = "draw_circle_center", position = LatLng(drawnCircleCenter.first, drawnCircleCenter.second)),
                    zIndex = 50f
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(MC.AccentPrimary, CircleShape)
                            .border(2.dp, MC.TextPrimary, CircleShape)
                    )
                }

                // Draggable Radius Handle on Circle Perimeter (East heading 90 deg)
                val handlePair = remember(drawnCircleCenter, drawnCircleRadiusMeters) {
                    com.example.util.GeofenceUtils.computeOffset(
                        drawnCircleCenter.first,
                        drawnCircleCenter.second,
                        drawnCircleRadiusMeters,
                        90.0
                    )
                }
                val handleMarkerState = rememberMarkerState(
                    key = "draw_circle_handle_edge",
                    position = LatLng(handlePair.first, handlePair.second)
                )

                // Sync marker position when radius or center changes outside dragging
                LaunchedEffect(drawnCircleCenter, drawnCircleRadiusMeters) {
                    if (handleMarkerState.dragState != DragState.DRAG) {
                        handleMarkerState.position = LatLng(handlePair.first, handlePair.second)
                    }
                }

                // Handle drag events to update radius in real time
                LaunchedEffect(handleMarkerState.position, handleMarkerState.dragState) {
                    if (handleMarkerState.dragState == DragState.DRAG || handleMarkerState.dragState == DragState.END) {
                        val computedDist = com.example.util.GeofenceUtils.calculateDistanceMeters(
                            drawnCircleCenter.first,
                            drawnCircleCenter.second,
                            handleMarkerState.position.latitude,
                            handleMarkerState.position.longitude
                        )
                        val clamped = computedDist.coerceIn(50.0, 50000.0)
                        onDrawCircleChanged(drawnCircleCenter, clamped)
                    }
                }

                MarkerComposable(
                    state = handleMarkerState,
                    draggable = true,
                    zIndex = 65f
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MC.AccentPrimary,
                        border = BorderStroke(2.dp, MC.TextPrimary),
                        shadowElevation = 8.dp,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.OpenWith,
                                contentDescription = "Drag to resize geofence radius",
                                tint = MC.TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Live Radius Readout Badge at midpoint
                val badgePair = remember(drawnCircleCenter, drawnCircleRadiusMeters) {
                    com.example.util.GeofenceUtils.computeOffset(
                        drawnCircleCenter.first,
                        drawnCircleCenter.second,
                        drawnCircleRadiusMeters * 0.5,
                        90.0
                    )
                }
                MarkerComposable(
                    state = rememberMarkerState(key = "draw_circle_badge", position = LatLng(badgePair.first, badgePair.second)),
                    zIndex = 55f
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MC.Surface1.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MC.AccentPrimary.copy(alpha = 0.8f)),
                        shadowElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Straighten,
                                contentDescription = null,
                                tint = MC.AccentPrimary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = if (drawnCircleRadiusMeters >= 1000) String.format(Locale.US, "%.1f km", drawnCircleRadiusMeters / 1000.0) else "${drawnCircleRadiusMeters.roundToInt()} m",
                                color = MC.AccentPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 3. Route History Playback Polyline & Markers
            if (routePath.isNotEmpty()) {
                val fullRouteLatLngs = remember(routePath) {
                    routePath.filter { !it.latitude.isNaN() && !it.longitude.isNaN() && it.latitude != 0.0 && it.longitude != 0.0 }
                        .map { LatLng(it.latitude, it.longitude) }
                }
                val backgroundTrackLatLngs = remember(fullRouteLatLngs) {
                    if (fullRouteLatLngs.size > 350) decimateLatLngs(fullRouteLatLngs, 350) else fullRouteLatLngs
                }

                if (fullRouteLatLngs.isNotEmpty()) {
                    // Outer dark contrast track
                    Polyline(
                        points = backgroundTrackLatLngs,
                        color = Color(0x99070B19),
                        width = 15f,
                        zIndex = 1f
                    )
                    // Inactive future background track (sleek steel slate / primary accent)
                    Polyline(
                        points = backgroundTrackLatLngs,
                        color = MC.AccentPrimary.copy(alpha = 0.50f),
                        width = 8f,
                        zIndex = 2f
                    )

                    // Traveled active segment updates once per playback step (activeMarkerState handles smooth sub-frame interpolation)
                    if (playbackStepIndex >= 0 && playbackStepIndex < fullRouteLatLngs.size) {
                        val baseTraveled = remember(fullRouteLatLngs, playbackStepIndex) {
                            fullRouteLatLngs.take((playbackStepIndex + 1).coerceIn(0, fullRouteLatLngs.size))
                        }

                        if (baseTraveled.isNotEmpty()) {
                            // Static emerald glow backing (no 60fps Binder IPC animation churn)
                            Polyline(
                                points = baseTraveled,
                                color = MC.StatusOnline.copy(alpha = 0.28f),
                                width = 18f,
                                zIndex = 3f
                            )
                            // Solid active progress polyline
                            Polyline(
                                points = baseTraveled,
                                color = MC.StatusOnline,
                                width = 10f,
                                zIndex = 4f
                            )
                        }
                    }

                    // Directional Chevron Arrows along the route (every ~12 points)
                    val directionalPoints = remember(routePath) {
                        val arrows = mutableListOf<Triple<LatLng, Float, Int>>()
                        if (routePath.size > 8) {
                            val step = (routePath.size / 12).coerceIn(4, 25)
                            for (i in 2 until routePath.size - 2 step step) {
                                val p = routePath[i]
                                if (p.latitude != 0.0 && p.longitude != 0.0) {
                                    arrows.add(Triple(LatLng(p.latitude, p.longitude), p.course.toFloat(), i))
                                }
                            }
                        }
                        arrows
                    }
                    directionalPoints.forEach { (latLng, course, crumbIdx) ->
                        val isPassed = playbackStepIndex >= crumbIdx
                        MarkerComposable(
                            keys = arrayOf<Any>(crumbIdx, isPassed),
                            state = rememberMarkerState(key = "arrow_$crumbIdx", position = latLng),
                            zIndex = 5f
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(16.dp)
                                    .rotate(course)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Navigation,
                                    contentDescription = null,
                                    tint = if (isPassed) MC.StatusOnline.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.5f),
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }

                    // Start Route Badge
                    val startPos = fullRouteLatLngs.first()
                    val startPointModel = routePath.firstOrNull()
                    val startTimeFormatted = (startPointModel?.fixTime ?: startPointModel?.deviceTime)?.let {
                        val local = com.example.util.TelemetrySanitizerService.formatIsoToLocalTime(it)
                        if (local != "N/A" && local.length >= 5) local.substring(0, 5) else null
                    }

                    MarkerComposable(
                        keys = arrayOf<Any>(startPos.latitude, startPos.longitude, startTimeFormatted ?: ""),
                        state = rememberMarkerState(key = "route_start", position = startPos),
                        title = "Route Start",
                        zIndex = 20f
                    ) {
                        Surface(
                            color = Color(0xFA059669),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(2.dp, Color.White),
                            shadowElevation = 6.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Flag,
                                    contentDescription = "Start",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                                Column {
                                    Text("START", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold)
                                    if (startTimeFormatted != null) {
                                        Text(startTimeFormatted, color = Color(0xFFD1FAE5), style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                    }

                    // End Route Badge
                    if (fullRouteLatLngs.size > 1) {
                        val endPos = fullRouteLatLngs.last()
                        val endPointModel = routePath.lastOrNull()
                        val endTimeFormatted = (endPointModel?.fixTime ?: endPointModel?.deviceTime)?.let {
                            val local = com.example.util.TelemetrySanitizerService.formatIsoToLocalTime(it)
                            if (local != "N/A" && local.length >= 5) local.substring(0, 5) else null
                        }

                        MarkerComposable(
                            keys = arrayOf<Any>(endPos.latitude, endPos.longitude, endTimeFormatted ?: ""),
                            state = rememberMarkerState(key = "route_end", position = endPos),
                            title = "Route Finish",
                            zIndex = 20f
                        ) {
                            Surface(
                                color = Color(0xFAE11D48),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(2.dp, Color.White),
                                shadowElevation = 6.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Place,
                                        contentDescription = "Finish",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Column {
                                        Text("FINISH", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold)
                                        if (endTimeFormatted != null) {
                                            Text(endTimeFormatted, color = Color(0xFFFFE4E6), style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Sampled Stop / Event Waypoints along the route
                    val stopPoints = remember(routePath) {
                        val stops = mutableListOf<Pair<Int, Position>>()
                        if (routePath.size > 4) {
                            for (i in 1 until routePath.size - 1) {
                                val curr = routePath[i]
                                // Stationary stops: speed under 2 km/h
                                if (curr.speedKmh < 2.0) {
                                    if (stops.isEmpty() || (i - stops.last().first) >= 8) {
                                        stops.add(i to curr)
                                    }
                                }
                            }
                        }
                        stops.take(10)
                    }
                    stopPoints.forEach { (idx, pos) ->
                        if (pos.latitude != 0.0 && pos.longitude != 0.0) {
                            val isVisited = playbackStepIndex >= idx
                            val stopTime = (pos.fixTime ?: pos.deviceTime)?.let {
                                val local = com.example.util.TelemetrySanitizerService.formatIsoToLocalTime(it)
                                if (local != "N/A" && local.length >= 5) local.substring(0, 5) else null
                            } ?: "Stop"
                            MarkerComposable(
                                keys = arrayOf<Any>(idx, isVisited, stopTime),
                                state = rememberMarkerState(key = "stop_evt_$idx", position = LatLng(pos.latitude, pos.longitude)),
                                zIndex = 8f
                            ) {
                                Surface(
                                    color = if (isVisited) Color(0xFFF59E0B) else Color(0xFF475569),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.2.dp, Color.White),
                                    shadowElevation = 3.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PauseCircle,
                                            contentDescription = "Stop",
                                            tint = Color.White,
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(stopTime, color = Color.White, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    // Active Moving Playback Vehicle Marker with Bearing Rotation & Live HUD Callout
                    if (playbackStepIndex >= 0 && playbackStepIndex < routePath.size) {
                        val activePos = routePath[playbackStepIndex]
                        val curLat = (animatedPlaybackLat ?: activePos.latitude).takeIf { it != 0.0 } ?: activePos.latitude
                        val curLng = (animatedPlaybackLng ?: activePos.longitude).takeIf { it != 0.0 } ?: activePos.longitude
                        val curCourse = animatedPlaybackCourse ?: activePos.course.toFloat()

                        if (curLat != 0.0 && curLng != 0.0) {
                            val activeMarkerState = rememberMarkerState(key = "active_playback_vehicle", position = LatLng(curLat, curLng))
                            LaunchedEffect(curLat, curLng) {
                                activeMarkerState.position = LatLng(curLat, curLng)
                            }

                            val quantizedCourse = (((curCourse % 360f) + 360f) % 360f).let { (it / 5f).roundToInt() * 5 }
                            val speedInt = activePos.speedKmh.roundToInt()
                            val tStr = (activePos.fixTime ?: activePos.deviceTime)?.let {
                                com.example.util.TelemetrySanitizerService.formatIsoToLocalTime(it).takeIf { s -> s != "N/A" }
                            }

                            MarkerComposable(
                                keys = arrayOf<Any>(playbackStepIndex, quantizedCourse, speedInt, tStr ?: "", markerIconStyle),
                                state = activeMarkerState,
                                zIndex = 120f
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.offset(y = (-4).dp)
                                ) {
                                    // Floating Live Speed & Time Callout
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFA0B132B),
                                        border = BorderStroke(1.5.dp, MC.StatusOnline),
                                        shadowElevation = 8.dp,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .background(MC.StatusOnline, CircleShape)
                                            )
                                            Text(
                                                text = "$speedInt km/h",
                                                color = Color.White,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Black
                                            )
                                            if (tStr != null) {
                                                Text(
                                                    text = "• $tStr",
                                                    color = Color(0xFF6EE7B7),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontSize = 9.sp
                                                )
                                            }
                                        }
                                    }

                                    // Rotated Vehicle Marker with Radar Halo Ring
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.size(54.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .border(
                                                    width = 2.dp,
                                                    color = MC.StatusOnline.copy(alpha = 0.55f),
                                                    shape = CircleShape
                                                )
                                        )

                                        // Primary vehicle icon housing, rotated towards vehicle course
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(42.dp)
                                                .rotate(curCourse)
                                                .background(MC.AccentPrimary, CircleShape)
                                                .border(2.5.dp, Color.White, CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = when (markerIconStyle) {
                                                    "truck" -> Icons.Default.LocalShipping
                                                    "bike" -> Icons.Default.TwoWheeler
                                                    "arrow" -> Icons.Default.Navigation
                                                    else -> Icons.Default.DirectionsCar
                                                },
                                                contentDescription = "Playback vehicle",
                                                tint = Color.White,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Vehicle Markers (hide static pin for the device currently playing back its route)
            val isPlaybackOverlayActive = routePath.isNotEmpty() && playbackStepIndex >= 0
            markers.forEach { m ->
                val isHiddenForPlayback = isPlaybackOverlayActive && (m.id == selectedMarkerId || m.id >= 99999L)
                if (!isHiddenForPlayback && m.latitude != 0.0 && m.longitude != 0.0) {
                    key(m.id) {
                        val targetLatLng = LatLng(m.latitude, m.longitude)
                        val markerState = rememberMarkerState(
                            key = "marker_${m.id}",
                            position = targetLatLng
                        )
                        var effectiveCourse by remember { mutableStateOf(m.course) }

                        LaunchedEffect(m.latitude, m.longitude, m.course) {
                            val prev = markerState.position
                            val distMeters = com.example.util.GeofenceUtils.calculateDistanceMeters(
                                prev.latitude, prev.longitude,
                                m.latitude, m.longitude
                            )
                            if (m.course > 0f) {
                                effectiveCourse = m.course
                            } else if (distMeters > 2.0) {
                                effectiveCourse = com.example.util.GeofenceUtils.calculateBearing(
                                    prev.latitude, prev.longitude,
                                    m.latitude, m.longitude
                                ).toFloat()
                            }

                            if (distMeters in 0.5..5000.0) {
                                val startLat = prev.latitude
                                val startLng = prev.longitude
                                val anim = Animatable(0f)
                                anim.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 320, easing = LinearEasing)
                                ) {
                                    val fraction = value.toDouble()
                                    markerState.position = LatLng(
                                        startLat + (m.latitude - startLat) * fraction,
                                        startLng + (m.longitude - startLng) * fraction
                                    )
                                }
                            } else {
                                markerState.position = targetLatLng
                            }
                        }

                        val isSelected = m.id == selectedMarkerId
                        val showDetailedCallout = (markerTriggerMode.equals("always", ignoreCase = true) || isSelected)
                        val statusColor = when (m.status.lowercase()) {
                            "online", "moving" -> parseHexColor(colorMoving, MC.StatusOnline)
                            "idle", "parked" -> parseHexColor(colorIdle, MC.StatusIdle)
                            else -> parseHexColor(colorOffline, MC.StatusOffline)
                        }
                        val markerIcon: ImageVector = when (markerIconStyle) {
                            "car" -> Icons.Default.DirectionsCar
                            "truck" -> Icons.Default.LocalShipping
                            "bike" -> Icons.Default.TwoWheeler
                            "pin" -> Icons.Default.Place
                            "arrow" -> Icons.Default.Navigation
                            else -> when (m.category?.lowercase()) {
                                "truck" -> Icons.Default.LocalShipping
                                "bus" -> Icons.Default.DirectionsBus
                                "van" -> Icons.Default.AirportShuttle
                                "person" -> Icons.Default.Person
                                "motorcycle", "bike" -> Icons.Default.TwoWheeler
                                "arrow" -> Icons.Default.Navigation
                                "pin" -> Icons.Default.Place
                                else -> Icons.Default.DirectionsCar
                            }
                        }
                        val labelText = when (markerLabelType) {
                            "name" -> m.name
                            "coordinates" -> String.format(Locale.US, "%.4f, %.4f", m.latitude, m.longitude)
                            "plate" -> if (m.info.contains("Plate: ")) m.info.substringAfter("Plate: ").substringBefore(" •") else m.name
                            else -> ""
                        }

                        val activeFieldsList = remember(infoCardFields) {
                            infoCardFields.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                        }

                        val normalizedCourse = ((effectiveCourse % 360f) + 360f) % 360f
                        val quantizedCourse = (normalizedCourse / 5f).roundToInt()

                        MarkerComposable(
                            keys = arrayOf<Any>(
                                m.id,
                                m.name,
                                m.info,
                                m.status,
                                m.category ?: "",
                                m.speedKmh.roundToInt(),
                                m.ignition ?: false,
                                m.batteryLevel ?: -1,
                                quantizedCourse,
                                isSelected,
                                showDetailedCallout,
                                infoCardFields,
                                markerTriggerMode,
                                labelText,
                                markerIconStyle,
                                markerLabelType,
                                statusColor.value,
                                customBitmapPainter?.toString() ?: ""
                            ),
                            state = markerState,
                            title = m.name,
                            snippet = m.info,
                            onClick = { _ ->
                                onMarkerClick(m.id)
                                true
                            },
                            zIndex = if (isSelected) 100f else if (showDetailedCallout) 25f else 10f
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(4.dp)
                            ) {
                                if (showDetailedCallout) {
                                    Surface(
                                        color = MC.Surface1.copy(alpha = 0.95f),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.5.dp, if (isSelected) MC.AccentPrimary else statusColor),
                                        shadowElevation = 6.dp,
                                        modifier = Modifier.padding(bottom = 3.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = if (activeFieldsList.contains("name")) labelText.ifEmpty { m.name } else m.name,
                                                color = Color.White,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )

                                            // Telemetry chips summary based on configured infoCardFields
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                if (activeFieldsList.contains("speed")) {
                                                    Text(
                                                        text = String.format(Locale.US, "%.0f km/h", m.speedKmh),
                                                        color = MC.StatusOnline,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                if (activeFieldsList.contains("ignition")) {
                                                    Text(
                                                        text = if (m.ignition == true) "IGN ON" else "OFF",
                                                        color = if (m.ignition == true) MC.StatusOnline else MC.StatusOffline,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                                if (activeFieldsList.contains("battery")) {
                                                    Text(
                                                        text = "${m.batteryLevel ?: 94}%",
                                                        color = MC.StatusIdle,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else if (labelText.isNotEmpty()) {
                                    Surface(
                                        color = MC.Surface1.copy(alpha = 0.95f),
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, if (isSelected) MC.AccentPrimary else statusColor),
                                        shadowElevation = 3.dp,
                                        modifier = Modifier.padding(bottom = 2.dp)
                                    ) {
                                        Text(
                                            text = labelText,
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                val isArrowMarker = markerIconStyle == "arrow" || (markerIconStyle == "auto" && m.category.equals("arrow", ignoreCase = true))
                                val showHeadingPointer = !isArrowMarker && markerIconStyle != "pin" && (m.speedKmh > 1.0 || normalizedCourse > 0f)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.size(if (isSelected) 54.dp else 44.dp)
                                ) {
                                    if (showHeadingPointer) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .rotate(normalizedCourse),
                                            contentAlignment = Alignment.TopCenter
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Navigation,
                                                contentDescription = null,
                                                tint = if (isSelected) MC.AccentPrimary else statusColor,
                                                modifier = Modifier.size(if (isSelected) 12.dp else 10.dp)
                                            )
                                        }
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(if (isSelected) 42.dp else 34.dp)
                                            .then(if (isArrowMarker) Modifier.rotate(normalizedCourse) else Modifier)
                                            .background(statusColor.copy(alpha = 0.25f), CircleShape)
                                            .border(if (isSelected) 3.dp else 2.dp, if (isSelected) MC.AccentPrimary else statusColor, CircleShape)
                                            .padding(3.dp)
                                            .background(if (isSelected) MC.AccentPrimary else statusColor, CircleShape)
                                    ) {
                                        if (customBitmapPainter != null) {
                                            androidx.compose.foundation.Image(
                                                painter = rememberAsyncImagePainter(customBitmapPainter),
                                                contentDescription = "Custom Icon",
                                                modifier = Modifier.size(if (isSelected) 24.dp else 18.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = markerIcon,
                                                contentDescription = m.name,
                                                tint = Color.White,
                                                modifier = Modifier.size(if (isSelected) 22.dp else 18.dp)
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
        }

        // Non-blocking tile loading indicator once GoogleMap is mounted and ready
        AnimatedVisibility(
            visible = isMapReady && showTilesPill && !isTilesLoaded,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
        ) {
            Surface(
                color = MC.Surface1.copy(alpha = 0.92f),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MC.Surface3),
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = MC.AccentPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Loading map tiles...",
                        color = MC.TextPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Loading Overlay & Retry Logic (only blocks while native GoogleMap instance is not yet attached)
        AnimatedVisibility(
            visible = !isMapReady,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MC.Surface0.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .background(MC.Surface1, RoundedCornerShape(20.dp))
                        .border(1.dp, MC.Surface3, RoundedCornerShape(20.dp))
                        .padding(32.dp)
                ) {
                    CircularProgressIndicator(color = MC.AccentPrimary, strokeWidth = 3.dp)
                    Text(
                        "Loading Google Maps...",
                        color = MC.TextPrimary,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Initializing map rendering engine",
                        color = MC.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                    if (showRetryButton) {
                        Button(
                            onClick = {
                                isMapReady = false
                                isTilesLoaded = false
                                showRetryButton = false
                                mapInstanceKey++
                                retryTrigger++
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MC.AccentPrimary),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Retry", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Retry Connection", color = MC.TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

    }
}
