package com.example.data.repo

import android.content.Context
import android.util.Log
import android.util.LruCache
import com.example.data.api.TraccarApi
import com.example.data.api.TraccarWebSocket
import com.example.data.db.AppDatabase
import com.example.data.db.CachedAlert
import com.example.data.db.CachedDevice
import com.example.data.db.CachedReportSummary
import com.example.data.model.*
import com.example.data.pref.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.SimpleDateFormat
import java.util.*

class TraccarRepository(private val context: Context) {
    private val TAG = "TraccarRepository"
    val sessionManager = SessionManager(context)
    private val database = AppDatabase.getDatabase(context)

    // Dynamic API and Socket holds
    private var traccarApi: TraccarApi? = null
    private var traccarSocket: TraccarWebSocket? = null

    // Real-time tracking data flows
    private val _realtimePositions = MutableStateFlow<Map<Long, Position>>(emptyMap())
    val realtimePositions: StateFlow<Map<Long, Position>> = _realtimePositions.asStateFlow()

    private val _realtimeDevices = MutableStateFlow<List<Device>>(emptyList())
    val realtimeDevices: StateFlow<List<Device>> = _realtimeDevices.asStateFlow()

    private val _isSocketConnected = MutableStateFlow(false)
    val isSocketConnected: StateFlow<Boolean> = _isSocketConnected.asStateFlow()

    // Database Flows
    val cachedDevices: Flow<List<CachedDevice>> = database.deviceDao().getAllDevicesFlow()
    val cachedAlerts: Flow<List<CachedAlert>> = database.alertDao().getAllAlertsFlow()

    suspend fun saveAlert(alert: CachedAlert) {
        database.alertDao().insertAlert(alert)
    }

    // Lightweight In-Memory Caches for Reports & Route Histories
    private val routeCache = LruCache<String, List<Position>>(30)
    private val summaryCache = LruCache<String, List<ReportSummary>>(30)
    private val tripsCache = LruCache<String, List<ReportTrip>>(30)
    private val stopsCache = LruCache<String, List<ReportStop>>(30)
    private val eventsCache = LruCache<String, List<Event>>(30)

    // Remembers whether /api/reports/route is unavailable for the current session,
    // so we don't pay a full request+timeout penalty on every subsequent call before falling back.
    @Volatile
    private var routeReportEndpointUnavailable = false

    fun clearReportCaches() {
        routeCache.evictAll()
        summaryCache.evictAll()
        tripsCache.evictAll()
        stopsCache.evictAll()
        eventsCache.evictAll()
    }

    fun hasReportCache(deviceId: Long?, from: String, to: String): Boolean {
        val cacheKey = "${deviceId ?: "all"}:$from:$to"
        return summaryCache.get(cacheKey) != null || tripsCache.get(cacheKey) != null
    }

    // Real-time sync & lifecycle state
    private val sessionRefreshMutex = Mutex()
    private val liveRefreshMutex = Mutex()
    private var liveSyncLoopJob: Job? = null
    private var dbFlushJob: Job? = null

    @Volatile
    private var isForegroundLiveActive = true

    @Volatile
    private var lastSessionVerifiedAt = 0L

    @Volatile
    private var lastDeviceMetadataRefreshAt = 0L

    // Sandbox Simulation helpers
    private var isSimulating = false
    private val simulatedPositions = mutableMapOf<Long, Position>()
    private val simulatedDevices = mutableListOf<Device>()
    private val scope = CoroutineScope(Dispatchers.IO)

    init {
        com.example.data.api.TraccarCookieJar.init(context)
        initializeServices()
    }

    private fun isDemo(): Boolean {
        return sessionManager.serverUrl.equals("DEMO", ignoreCase = true) || sessionManager.serverUrl.isBlank()
    }

    @Volatile
    private var pendingCredentials: Pair<String, String>? = null

    private fun activeCredentials(): Pair<String, String>? {
        pendingCredentials?.let { return it }
        val email = sessionManager.email
        val password = sessionManager.password
        return if (email.isNotBlank() && password.isNotEmpty()) Pair(email, password) else null
    }

    fun initializeServices(overrideServerUrl: String? = null) {
        try {
            val serverUrl = overrideServerUrl ?: sessionManager.serverUrl
            routeReportEndpointUnavailable = false
            val isDemoMode = serverUrl.equals("DEMO", ignoreCase = true) || serverUrl.isBlank()
            if (isDemoMode) {
                Log.d(TAG, "Configuring Sandbox Demo Simulation Mode...")
                liveSyncLoopJob?.cancel()
                traccarApi = null
                traccarSocket = null
                _isSocketConnected.value = true
                startSandboxSimulation()
            } else {
                stopSandboxSimulation()
                Log.d(TAG, "Configuring REST & WebSocket API clients for: $serverUrl")
                traccarApi = TraccarApi.create(serverUrl, sessionManager) {
                    activeCredentials()
                }
                traccarSocket = TraccarWebSocket(
                    serverUrl = serverUrl,
                    credentialsProvider = { activeCredentials() },
                    onBeforeConnect = {
                        ensureValidSession()
                    }
                )

                // Connect socket & adaptive live sync if user is logged in
                if (sessionManager.isLoggedIn) {
                    traccarSocket?.connect()
                    traccarSocket?.startStalenessWatchdog()
                    startLiveSyncLoop()
                }
            }
            observeWebSocketUpdates()
        } catch (e: Exception) {
            Log.e(TAG, "Failed initializing API / WebSocket services: ${e.message}", e)
            traccarApi = null
            traccarSocket = null
            _isSocketConnected.value = false
        }
    }

    suspend fun ensureValidSession() {
        if (isDemo()) return
        val api = traccarApi ?: return
        val email = sessionManager.email
        val password = sessionManager.password
        if (email.isBlank() || password.isEmpty()) return

        sessionRefreshMutex.withLock {
            val serverUrl = sessionManager.serverUrl.trim()
            val normalized = if (serverUrl.endsWith("/")) serverUrl else "$serverUrl/"
            val httpUrl = normalized.toHttpUrlOrNull()
            val hasCookie = httpUrl != null && com.example.data.api.TraccarCookieJar.loadForRequest(httpUrl).isNotEmpty()
            val now = System.currentTimeMillis()
            if (hasCookie && (now - lastSessionVerifiedAt < 10_000L)) {
                return
            }

            if (hasCookie) {
                try {
                    api.getCurrentSession()
                    lastSessionVerifiedAt = System.currentTimeMillis()
                    return
                } catch (_: Exception) {
                    // Cookie expired on server; re-authenticate below
                }
            }

            try {
                api.login(email, password)
                lastSessionVerifiedAt = System.currentTimeMillis()
            } catch (_: Exception) {
                try {
                    val basicAuth = okhttp3.Credentials.basic(email, password, java.nio.charset.StandardCharsets.UTF_8)
                    api.loginWithBasicAuth(basicAuth)
                    lastSessionVerifiedAt = System.currentTimeMillis()
                } catch (e2: Exception) {
                    Log.w(TAG, "Session refresh before WebSocket connect failed: ${e2.message}")
                }
            }
        }
    }

    private var webSocketCollectJob: Job? = null

    private fun observeWebSocketUpdates() {
        webSocketCollectJob?.cancel()
        val socket = traccarSocket
        if (socket == null) {
            _isSocketConnected.value = isDemo()
            return
        }

        webSocketCollectJob = scope.launch {
            // Track socket updates dynamically without leaking coroutines
            launch {
                socket.updates.collect { update ->
                    handleSocketUpdate(update)
                }
            }
            launch {
                socket.connectionState.collect { connected ->
                    val wasConnected = _isSocketConnected.value
                    _isSocketConnected.value = connected
                    if (wasConnected && !connected && sessionManager.isLoggedIn && !isDemo()) {
                        // Immediately pull a REST snapshot on unexpected disconnect so live view doesn't stall
                        refreshLivePositions(includeDevices = false)
                    }
                }
            }
        }
    }

    private fun handleSocketUpdate(update: SocketUpdate) {
        update.positions?.let { positions ->
            applyIncomingPositions(positions, fromLiveSocket = true)
        }

        update.devices?.let { devices ->
            val currentDevices = _realtimeDevices.value.associateBy { it.id }.toMutableMap()
            var anyDeviceChanged = false
            devices.forEach { dev ->
                val existing = currentDevices[dev.id]
                if (existing != null) {
                    val mergedAttrs = existing.attributes.toMutableMap().apply { putAll(dev.attributes) }
                    val updated = dev.copy(attributes = mergedAttrs)
                    if (updated != existing) {
                        currentDevices[dev.id] = updated
                        anyDeviceChanged = true
                    }
                } else {
                    currentDevices[dev.id] = dev
                    anyDeviceChanged = true
                }
            }
            if (anyDeviceChanged) {
                _realtimeDevices.value = currentDevices.values.toList()
                scheduleDatabaseFlush()
            }
        }

        update.events?.let { events ->
            scope.launch(Dispatchers.IO) {
                events.forEach { event ->
                    val deviceName = _realtimeDevices.value.find { it.id == event.deviceId }?.name ?: "Device ${event.deviceId}"
                    val lastPos = _realtimePositions.value[event.deviceId]
                    val lat = lastPos?.latitude ?: 0.0
                    val lng = lastPos?.longitude ?: 0.0

                    val alert = CachedAlert(
                        deviceId = event.deviceId,
                        deviceName = deviceName,
                        type = "event",
                        alarmType = event.type,
                        latitude = lat,
                        longitude = lng,
                        message = "Alert triggered: ${event.type} for $deviceName"
                    )
                    database.alertDao().insertAlert(alert)
                }
            }
        }
    }

    private fun applyIncomingPositions(
        incomingPositions: List<Position>,
        fromLiveSocket: Boolean
    ): Boolean {
        if (incomingPositions.isEmpty()) return false
        val current = _realtimePositions.value.toMutableMap()
        val updatedDeviceIds = mutableSetOf<Long>()

        for (pos in incomingPositions) {
            if (pos.deviceId <= 0L) continue
            val existing = current[pos.deviceId]
            if (shouldAcceptPosition(existing, pos)) {
                current[pos.deviceId] = pos
                updatedDeviceIds.add(pos.deviceId)
            }
        }

        if (updatedDeviceIds.isEmpty()) return false

        // Publish updated coordinates immediately for zero-lag map rendering
        _realtimePositions.value = current

        val mergedDevices = mergePositionsIntoDevices(
            devices = _realtimeDevices.value,
            positions = current,
            liveUpdatedIds = if (fromLiveSocket) updatedDeviceIds else emptySet()
        )
        if (mergedDevices != _realtimeDevices.value) {
            _realtimeDevices.value = mergedDevices
        }

        // Coalesce Room DB persistence so high-frequency streams do not trigger UI recomposition storms
        scheduleDatabaseFlush()
        return true
    }

    private fun mergePositionsIntoDevices(
        devices: List<Device>,
        positions: Map<Long, Position>,
        liveUpdatedIds: Set<Long> = emptySet()
    ): List<Device> {
        if (devices.isEmpty()) return devices
        val nowMs = System.currentTimeMillis()
        return devices.map { dev ->
            val pos = positions[dev.id]
            if (pos != null) {
                val mergedAttrs = dev.attributes.toMutableMap()
                pos.attributes.forEach { (k, v) ->
                    if (k == "ignition" || k == "batteryLevel" || k == "battery" || k == "power" || k == "motion") {
                        mergedAttrs[k] = v
                    }
                }
                val isMoving = pos.speedKmh > 1.0
                val isIgnitionOn = (pos.attributes["ignition"] as? Boolean) == true
                val isFresh = dev.id in liveUpdatedIds || isRecentPosition(pos, nowMs)
                val derivedStatus = if (isMoving || isIgnitionOn || isFresh || dev.status == "online") {
                    "online"
                } else {
                    dev.status
                }
                dev.copy(
                    status = derivedStatus,
                    lastUpdate = pos.fixTime ?: pos.deviceTime ?: dev.lastUpdate,
                    positionId = if (pos.id > 0) pos.id else dev.positionId,
                    attributes = mergedAttrs
                )
            } else dev
        }
    }

    private fun scheduleDatabaseFlush() {
        dbFlushJob?.cancel()
        dbFlushJob = scope.launch(Dispatchers.IO) {
            delay(1_500L)
            val devicesSnapshot = _realtimeDevices.value
            val positionsSnapshot = _realtimePositions.value
            if (devicesSnapshot.isNotEmpty()) {
                updateDevicesDatabase(devices = devicesSnapshot, lastPositions = positionsSnapshot)
            }
        }
    }

    suspend fun refreshLivePositions(includeDevices: Boolean = false) {
        if (isDemo() || !sessionManager.isLoggedIn) return
        val api = traccarApi ?: return

        liveRefreshMutex.withLock {
            try {
                if (includeDevices) {
                    val devices = try {
                        api.getDevices(all = true)
                    } catch (_: Exception) {
                        api.getDevices(all = null)
                    }
                    lastDeviceMetadataRefreshAt = System.currentTimeMillis()
                    if (devices.isNotEmpty()) {
                        val merged = mergePositionsIntoDevices(devices, _realtimePositions.value)
                        if (merged != _realtimeDevices.value) {
                            _realtimeDevices.value = merged
                        }
                    }
                }
                val latestPositions = api.getLatestPositions()
                if (latestPositions.isNotEmpty()) {
                    applyIncomingPositions(latestPositions, fromLiveSocket = false)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Live REST sync notice: ${e.message}")
            }
        }
    }

    private fun startLiveSyncLoop() {
        liveSyncLoopJob?.cancel()
        liveSyncLoopJob = scope.launch {
            while (isActive && sessionManager.isLoggedIn && !isDemo()) {
                val foreground = isForegroundLiveActive
                val socketConnected = _isSocketConnected.value
                val lastDataAt = traccarSocket?.lastDataMessageAt ?: 0L
                val now = System.currentTimeMillis()

                val shouldPollPositions = when {
                    !socketConnected -> true
                    foreground && (lastDataAt == 0L || (now - lastDataAt > 6_000L)) -> true
                    else -> false
                }
                val shouldRefreshDevices = foreground && (now - lastDeviceMetadataRefreshAt > 20_000L)

                if (shouldPollPositions || shouldRefreshDevices) {
                    refreshLivePositions(includeDevices = shouldRefreshDevices)
                }

                val delayMs = when {
                    foreground && !socketConnected -> 2_000L
                    foreground && socketConnected -> 2_500L
                    else -> 15_000L
                }
                delay(delayMs)
            }
        }
    }

    fun setLiveForegroundActive(active: Boolean) {
        isForegroundLiveActive = active
        if (active && sessionManager.isLoggedIn && !isDemo()) {
            if (liveSyncLoopJob == null || liveSyncLoopJob?.isActive != true) {
                startLiveSyncLoop()
            }
        }
    }

    suspend fun syncLiveNow() {
        if (isDemo() || !sessionManager.isLoggedIn) return
        if (!_isSocketConnected.value) {
            traccarSocket?.connect()
        }
        refreshLivePositions(includeDevices = true)
    }

    private suspend fun updateDevicesDatabase(devices: List<Device>, lastPositions: Map<Long, Position>) {
        val cached = devices.map { device ->
            val pos = lastPositions[device.id]
            CachedDevice(
                id = device.id,
                name = device.name ?: "Unknown Device",
                uniqueId = device.uniqueId ?: "",
                status = device.status ?: "unknown",
                lastUpdate = device.lastUpdate,
                latitude = pos?.latitude ?: 0.0,
                longitude = pos?.longitude ?: 0.0,
                speed = pos?.speedKmh ?: 0.0,
                address = pos?.address,
                category = device.category
            )
        }
        database.deviceDao().insertDevices(cached)
    }

    private suspend fun resolveCanonicalBaseUrl(rawUrl: String): String = withContext(Dispatchers.IO) {
        val base = if (rawUrl.endsWith("/")) rawUrl else "$rawUrl/"
        if (!base.startsWith("http://", ignoreCase = true)) return@withContext base
        try {
            val probeClient = okhttp3.OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val req = okhttp3.Request.Builder()
                .url("${base}api/server")
                .get()
                .build()
            probeClient.newCall(req).execute().use { resp ->
                if (resp.code in listOf(301, 302, 303, 307, 308)) {
                    val location = resp.header("Location")
                    if (!location.isNullOrBlank()) {
                        val parsed = location.toHttpUrlOrNull()
                        if (parsed != null && parsed.scheme.equals("https", ignoreCase = true)) {
                            val portPart = if (parsed.port != okhttp3.HttpUrl.defaultPort(parsed.scheme)) ":${parsed.port}" else ""
                            val upgraded = "${parsed.scheme}://${parsed.host}$portPart/"
                            Log.d(TAG, "Upgraded server URL from HTTP redirect to HTTPS: $upgraded")
                            return@withContext upgraded
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "HTTP->HTTPS probe skipped (${e.message}), keeping $base")
        }
        base
    }

    private suspend fun authenticateAgainstServer(
        serverUrl: String,
        email: String,
        password: String
    ): User {
        initializeServices(overrideServerUrl = serverUrl)
        val api = traccarApi ?: throw IllegalStateException("Custom API client uninitialized")

        return try {
            api.login(email, password)
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 401 || e.code() == 400 || e.code() == 415) {
                Log.w(TAG, "POST /api/session returned ${e.code()} on $serverUrl. Trying Basic Auth on GET /api/session...")
                try {
                    val basicAuth = okhttp3.Credentials.basic(email, password, java.nio.charset.StandardCharsets.UTF_8)
                    api.loginWithBasicAuth(basicAuth)
                } catch (e2: Exception) {
                    Log.w(TAG, "GET /api/session Basic Auth failed: ${e2.message}. Trying username parameter...")
                    try {
                        api.loginWithUsername(email, password)
                    } catch (_: Exception) {
                        throw e
                    }
                }
            } else {
                throw e
            }
        }
    }

    // AUTH ACTIONS
    suspend fun login(server: String, email: String, pass: String): User {
        val cleanServer = server.trim()
        val cleanEmail = email.trim()
        // Never trim password: leading/trailing spaces may be intentional characters
        val rawPass = pass

        // Clear stale session cookies before authenticating a new session
        com.example.data.api.TraccarCookieJar.clear()

        return if (cleanServer.equals("DEMO", ignoreCase = true) || cleanServer.isBlank()) {
            sessionManager.serverUrl = cleanServer
            sessionManager.email = cleanEmail
            sessionManager.password = rawPass
            initializeServices(cleanServer)
            delay(600) // Simulated network
            val mockUser = User(
                id = 101L,
                name = "SaaS Admin Tenant",
                email = cleanEmail.ifBlank { "demo@saas.com" },
                administrator = true,
                deviceLimit = 50,
                userLimit = 10
            )
            sessionManager.isLoggedIn = true
            sessionManager.isAdmin = true
            sessionManager.userName = mockUser.name
            sessionManager.userId = mockUser.id
            mockUser
        } else {
            pendingCredentials = Pair(cleanEmail, rawPass)
            try {
                var activeServer = resolveCanonicalBaseUrl(cleanServer)
                val user = try {
                    authenticateAgainstServer(activeServer, cleanEmail, rawPass)
                } catch (e: retrofit2.HttpException) {
                    // If plain HTTP returned 401/403 (e.g. proxy redirected POST->GET to HTTPS), retry once on HTTPS
                    if ((e.code() == 401 || e.code() == 403) && activeServer.startsWith("http://", ignoreCase = true)) {
                        val httpsCandidate = activeServer.replaceFirst("http://", "https://", ignoreCase = true)
                        try {
                            val httpsUser = authenticateAgainstServer(httpsCandidate, cleanEmail, rawPass)
                            activeServer = httpsCandidate
                            httpsUser
                        } catch (_: Exception) {
                            initializeServices(overrideServerUrl = activeServer)
                            throw e
                        }
                    } else {
                        throw e
                    }
                }

                // Persist credentials & session ONLY after authentication succeeds
                sessionManager.serverUrl = activeServer
                sessionManager.email = cleanEmail
                sessionManager.password = rawPass
                sessionManager.isLoggedIn = true
                sessionManager.isAdmin = user.administrator
                sessionManager.userName = user.name
                sessionManager.userId = user.id
                lastSessionVerifiedAt = System.currentTimeMillis()

                // Rebind services to persisted session and start real-time stream & live sync
                initializeServices(overrideServerUrl = activeServer)
                traccarSocket?.connect()
                traccarSocket?.startStalenessWatchdog()
                startLiveSyncLoop()
                user
            } finally {
                pendingCredentials = null
            }
        }
    }

    fun logout() {
        liveSyncLoopJob?.cancel()
        dbFlushJob?.cancel()
        lastSessionVerifiedAt = 0L
        lastDeviceMetadataRefreshAt = 0L
        traccarSocket?.disconnect()
        sessionManager.logout()
        com.example.data.api.TraccarCookieJar.clear()
        clearReportCaches()
        routeReportEndpointUnavailable = false
        initializeServices()
        _realtimePositions.value = emptyMap()
        _realtimeDevices.value = emptyList()
        scope.launch {
            database.deviceDao().clearDevices()
        }
    }

    // CRUD: DEVICES
    suspend fun getDevices(): List<Device> {
        if (isDemo()) {
            delay(500)
            return simulatedDevices
        } else {
            val api = traccarApi ?: return loadCachedDevicesFallback()
            try {
                val devices = try {
                    api.getDevices(all = true)
                } catch (e: Exception) {
                    Log.w(TAG, "getDevices(all=true) returned: ${e.message}, falling back to all=null")
                    api.getDevices(all = null)
                }
                lastDeviceMetadataRefreshAt = System.currentTimeMillis()
                val mergedDevices = mergePositionsIntoDevices(devices, _realtimePositions.value)
                _realtimeDevices.value = mergedDevices

                // Pull initial positions if available without regressing newer WebSocket fixes
                try {
                    val positions = api.getLatestPositions()
                    applyIncomingPositions(positions, fromLiveSocket = false)
                } catch (e: Exception) {
                    Log.w(TAG, "Positions sync notice: ${e.message}")
                }
                return _realtimeDevices.value.ifEmpty { mergedDevices }
            } catch (e: Exception) {
                if (e is retrofit2.HttpException && e.code() == 401) {
                    Log.w(TAG, "Remote fetch devices (401 Unauthorized), retrieving from local cache...")
                } else {
                    Log.w(TAG, "Remote fetch devices (${e.message}), retrieving from local cache...")
                }
                return loadCachedDevicesFallback()
            }
        }
    }

    private suspend fun loadCachedDevicesFallback(): List<Device> {
        val cachedList = database.deviceDao().getAllDevicesDirect()
        if (cachedList.isNotEmpty()) {
            val fallbackDevices = cachedList.map { cd ->
                Device(
                    id = cd.id,
                    name = cd.name,
                    uniqueId = cd.uniqueId,
                    status = cd.status,
                    lastUpdate = cd.lastUpdate,
                    category = cd.category
                )
            }
            val fallbackPositions = cachedList.associate { cd ->
                val pos = Position(
                    id = cd.id,
                    deviceId = cd.id,
                    deviceTime = cd.lastUpdate,
                    fixTime = cd.lastUpdate,
                    latitude = cd.latitude,
                    longitude = cd.longitude,
                    speed = cd.speed / 1.852, // convert km/h back to knots
                    address = cd.address
                )
                cd.id to pos
            }
            _realtimeDevices.value = fallbackDevices
            _realtimePositions.value = fallbackPositions
            return fallbackDevices
        } else {
            return _realtimeDevices.value
        }
    }

    suspend fun addDevice(device: Device): Device {
        if (isDemo()) {
            val newDevice = device.copy(id = Math.abs(Random().nextLong()))
            simulatedDevices.add(newDevice)
            return newDevice
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            val result = api.createDevice(device)
            getDevices() // refresh
            return result
        }
    }

    suspend fun updateDevice(id: Long, device: Device): Device {
        if (isDemo()) {
            val index = simulatedDevices.indexOfFirst { it.id == id }
            if (index != -1) {
                simulatedDevices[index] = device
            }
            return device
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            val result = api.updateDevice(id, device)
            getDevices() // refresh
            return result
        }
    }

    suspend fun deleteDevice(id: Long) {
        if (isDemo()) {
            simulatedDevices.removeAll { it.id == id }
            simulatedPositions.remove(id)
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            api.deleteDevice(id)
            getDevices() // refresh
        }
    }

    private val Long.absoluteValue: Long
        get() = if (this < 0) -this else this

    // CRUD: USERS (Admin View)
    suspend fun getUsers(): List<User> {
        if (isDemo()) {
            return listOf(
                User(id = 101, name = "SaaS Admin Tenant", email = "abinet22@gmail.com", administrator = true),
                User(id = 102, name = "Logistics Dispatcher", email = "dispatcher@saas.com", administrator = false),
                User(id = 103, name = "Fleet Supervisor B", email = "supervisor@saas.com", administrator = false)
            )
        } else {
            val api = traccarApi ?: return emptyList()
            return try {
                api.getUsers()
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401 || e.code() == 403) {
                    Log.w(TAG, "getUsers unauthorized/forbidden on server (HTTP ${e.code()}). User may have operator permissions.")
                    emptyList()
                } else {
                    Log.w(TAG, "getUsers server response: HTTP ${e.code()}")
                    emptyList()
                }
            } catch (e: Exception) {
                Log.w(TAG, "getUsers request failed: ${e.message}")
                emptyList()
            }
        }
    }

    suspend fun createUser(user: User): User {
        if (isDemo()) {
            return user.copy(id = Random().nextLong().absoluteValue)
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            return api.createUser(user)
        }
    }

    suspend fun deleteUser(id: Long) {
        if (!isDemo()) {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            api.deleteUser(id)
        }
    }

    suspend fun sendCommand(
        deviceId: Long,
        type: String,
        attributes: Map<String, String> = emptyMap(),
        description: String? = null
    ): CommandResult {
        if (isDemo()) {
            delay(400)
            return CommandResult(success = true, queued = false, code = 200)
        }
        val api = traccarApi ?: return CommandResult(false, false, -1, "API not configured")
        return try {
            val response = api.sendCommand(
                DeviceCommand(deviceId = deviceId, type = type, description = description, attributes = attributes)
            )
            when {
                response.code() == 202 -> CommandResult(true, queued = true, code = 202) // Traccar returns 202 when device is offline & command is queued
                response.isSuccessful -> CommandResult(true, false, response.code())
                response.code() == 401 || response.code() == 403 -> CommandResult(false, false, response.code(), "Unauthorized to send this command")
                response.code() == 400 -> CommandResult(false, false, 400, "Command not supported by this device's protocol")
                response.code() == 504 -> CommandResult(false, false, 504, "Device did not respond in time")
                else -> CommandResult(false, false, response.code(), "Unexpected response ${response.code()}")
            }
        } catch (e: Exception) {
            CommandResult(false, false, -1, e.message)
        }
    }

    // HISTORICAL REPORTS & PLAYBACK
    suspend fun getSummaryReport(
        deviceId: Long? = null,
        from: String,
        to: String,
        daily: Boolean? = null,
        allowRouteFallback: Boolean = true,
        deviceIds: List<Long>? = null
    ): List<ReportSummary> {
        val cacheKey = if (!deviceIds.isNullOrEmpty()) {
            "batch:${deviceIds.sorted().joinToString(",")}:$from:$to:$daily"
        } else {
            "${deviceId ?: "all"}:$from:$to:$daily"
        }
        summaryCache.get(cacheKey)?.let { return it }

        // Local persistent Room cache check:
        // If daily != true and specific deviceId is provided, check if we have a cached summary in SQLite.
        // For historical ranges (where 'to' timestamp is in the past), return immediately from Room cache.
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        val toDate = try { format.parse(to) } catch (_: Exception) { null }
        val isHistorical = toDate != null && toDate.time < System.currentTimeMillis() - 60_000L

        if (daily != true && deviceId != null) {
            try {
                val dbCached = database.reportSummaryDao().getSummary(deviceId, from, to)
                if (dbCached != null) {
                    val cachedSummary = ReportSummary(
                        deviceId = dbCached.deviceId,
                        deviceName = dbCached.deviceName,
                        distance = dbCached.distance,
                        averageSpeed = dbCached.averageSpeed,
                        maxSpeed = dbCached.maxSpeed,
                        spentFuel = dbCached.spentFuel,
                        engineHours = dbCached.engineHours
                    )
                    summaryCache.put(cacheKey, listOf(cachedSummary))
                    if (isHistorical || (System.currentTimeMillis() - dbCached.cachedAt < 300_000L)) {
                        return listOf(cachedSummary)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Room cache read failed: ${e.message}")
            }
        }

        val result = if (isDemo()) {
            delay(400)
            val devList = if (deviceId != null) {
                simulatedDevices.filter { it.id == deviceId }
            } else {
                simulatedDevices
            }
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            val fromDate = try { format.parse(from) } catch (_: Exception) { Date(System.currentTimeMillis() - 24 * 3600 * 1000L) }
            val toDate = try { format.parse(to) } catch (_: Exception) { Date() }
            val durationHours = ((toDate?.time ?: System.currentTimeMillis()) - (fromDate?.time ?: (System.currentTimeMillis() - 24 * 3600 * 1000L))) / (1000 * 3600.0)
            val daysMultiplier = maxOf(0.5, durationHours / 24.0)

            val dayCount = if (durationHours > 240) 30 else if (durationHours > 36) 7 else 1
            if (daily == true && dayCount > 1 && devList.size == 1) {
                val dev = devList.first()
                val totalDistanceMeters = (85000.0 + (dev.id * 24500.0)) * daysMultiplier
                val dailyWeights = if (dayCount == 7) {
                    listOf(0.13, 0.17, 0.14, 0.19, 0.15, 0.12, 0.10)
                } else {
                    val raw = List(30) { idx -> 0.0333 + kotlin.math.sin(idx * 0.4) * 0.012 }
                    val sum = raw.sum()
                    raw.map { it / sum }
                }
                dailyWeights.mapIndexed { idx, w ->
                    val dayDist = totalDistanceMeters * w
                    val avgKnots = 18.0 + ((dev.id + idx) % 4) * 3.0
                    val maxKnots = avgKnots + 18.0 + (idx % 3) * 5.0
                    val fuelLiters = (dayDist / 1000.0) * 0.095
                    val engineHoursMs = ((dayDist / 1000.0) / (avgKnots * 1.852) * 3600 * 1000).toLong()
                    ReportSummary(
                        deviceId = dev.id,
                        deviceName = dev.name,
                        maxSpeed = maxKnots,
                        averageSpeed = avgKnots,
                        distance = dayDist,
                        spentFuel = fuelLiters,
                        engineHours = engineHoursMs
                    )
                }
            } else {
                devList.map { dev ->
                    val baseDistanceMeters = (85000.0 + (dev.id * 24500.0)) * daysMultiplier
                    val avgSpeedKnots = 18.0 + (dev.id % 4) * 3.5
                    val maxSpeedKnots = 42.0 + (dev.id % 3) * 6.0
                    val fuelLiters = (baseDistanceMeters / 1000.0) * 0.095
                    val engineHoursMs = ((baseDistanceMeters / 1000.0) / (avgSpeedKnots * 1.852) * 3600 * 1000).toLong()

                    ReportSummary(
                        deviceId = dev.id,
                        deviceName = dev.name,
                        maxSpeed = maxSpeedKnots,
                        averageSpeed = avgSpeedKnots,
                        distance = baseDistanceMeters,
                        spentFuel = fuelLiters,
                        engineHours = engineHoursMs
                    )
                }
            }
        } else {
            val api = traccarApi ?: return emptyList()
            try {
                val results = if (!deviceIds.isNullOrEmpty()) {
                    api.getSummaryReport(deviceIds = deviceIds, from = from, to = to, daily = daily)
                } else {
                    api.getSummaryReport(deviceId = deviceId, from = from, to = to, daily = daily)
                }
                if (results.isNotEmpty()) {
                    results
                } else if (deviceId != null && allowRouteFallback) {
                    // Fallback calculate summary from route history
                    val route = getRouteHistory(deviceId, from, to)
                    if (route.isNotEmpty()) {
                        val (maxSpd, avgSpd, distMeters) = withContext(Dispatchers.Default) {
                            val max = route.maxOfOrNull { it.speed } ?: 0.0
                            val avg = route.map { it.speed }.average()
                            var dist = 0.0
                            for (i in 0 until route.size - 1) {
                                val p1 = route[i]
                                val p2 = route[i + 1]
                                dist += com.example.util.GeofenceUtils.calculateDistanceMeters(
                                    p1.latitude, p1.longitude,
                                    p2.latitude, p2.longitude
                                )
                            }
                            Triple(max, avg, dist)
                        }
                        val devName = _realtimeDevices.value.find { it.id == deviceId }?.name ?: "Device #$deviceId"
                        listOf(
                            ReportSummary(
                                deviceId = deviceId,
                                deviceName = devName,
                                maxSpeed = maxSpd,
                                averageSpeed = avgSpd,
                                distance = distMeters,
                                spentFuel = (distMeters / 1000.0) * 0.088,
                                engineHours = (distMeters / 1000.0 / maxOf(20.0, avgSpd * 1.852) * 3600000).toLong()
                            )
                        )
                    } else emptyList()
                } else emptyList()
            } catch (e: Exception) {
                Log.w(TAG, "getSummaryReport remote error: ${e.message}")
                emptyList()
            }
        }
        if (result.isNotEmpty()) {
            summaryCache.put(cacheKey, result)
            // Persist to local database (Room) for offline and slow-network re-use
            if (daily != true) {
                scope.launch(Dispatchers.IO) {
                    try {
                        val entities = result.map { s ->
                            CachedReportSummary(
                                deviceId = s.deviceId,
                                fromUtc = from,
                                toUtc = to,
                                deviceName = s.deviceName,
                                distance = s.distance,
                                averageSpeed = s.averageSpeed,
                                maxSpeed = s.maxSpeed,
                                spentFuel = s.spentFuel,
                                engineHours = s.engineHours,
                                isHistorical = isHistorical
                            )
                        }
                        database.reportSummaryDao().insertSummaries(entities)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to persist report summary to Room: ${e.message}")
                    }
                }
            }
        }
        return result
    }

    /**
     * Diagnostic test function that sends a raw GET request to /api/reports/summary
     * using repeated 'deviceId' query parameters and prints the full response structure to Logcat,
     * verifying if your specific Traccar server supports batching or requires individual lookups.
     */
    suspend fun testBatchApiCapability(deviceIds: List<Long>): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (isDemo()) {
            val msg = "[DIAGNOSTIC TEST] Demo Mode Active: Server simulated batch success for devices: $deviceIds"
            Log.d(TAG, msg)
            return@withContext Pair(true, msg)
        }

        val serverUrl = sessionManager.serverUrl.trim().let { if (it.endsWith("/")) it else "$it/" }
        val now = System.currentTimeMillis()
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val fromUtc = format.format(Date(now - 7 * 86400 * 1000L))
        val toUtc = format.format(Date(now))

        val urlBuilder = "${serverUrl}api/reports/summary".toHttpUrlOrNull()?.newBuilder()
            ?: return@withContext Pair(false, "Invalid Server URL: $serverUrl")

        for (id in deviceIds) {
            urlBuilder.addQueryParameter("deviceId", id.toString())
        }
        urlBuilder.addQueryParameter("from", fromUtc)
        urlBuilder.addQueryParameter("to", toUtc)
        urlBuilder.addQueryParameter("daily", "false")

        val requestUrl = urlBuilder.build().toString()
        Log.d(TAG, "=========================================================")
        Log.d(TAG, "[DIAGNOSTIC TEST] Sending raw GET to: $requestUrl")
        Log.d(TAG, "=========================================================")

        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .cookieJar(com.example.data.api.TraccarCookieJar)
            .build()

        val reqBuilder = okhttp3.Request.Builder()
            .url(requestUrl)
            .header("Accept", "application/json")

        val email = sessionManager.email
        val pass = sessionManager.password
        if (email.isNotBlank() && pass.isNotBlank()) {
            reqBuilder.header("Authorization", okhttp3.Credentials.basic(email, pass))
        }

        try {
            val response = client.newCall(reqBuilder.build()).execute()
            val code = response.code
            val headers = response.headers.toMultimap()
            val rawBody = response.body?.string().orEmpty()
            response.close()

            Log.d(TAG, "[DIAGNOSTIC TEST] Response Code: $code")
            Log.d(TAG, "[DIAGNOSTIC TEST] Response Headers: $headers")
            Log.d(TAG, "[DIAGNOSTIC TEST] Response Body Preview: ${rawBody.take(1000)}")

            val isSuccess = code in 200..299
            val returnedCount = try {
                val jsonArr = org.json.JSONArray(rawBody)
                jsonArr.length()
            } catch (_: Exception) {
                if (rawBody.trim().startsWith("{")) 1 else 0
            }

            val summaryMsg = if (isSuccess) {
                if (returnedCount > 0) {
                    "Batch API supported! Server returned $returnedCount summaries for ${deviceIds.size} requested devices (HTTP $code)."
                } else {
                    "Server responded HTTP $code (Empty array). Devices may have no historical data or server ignored repeated params."
                }
            } else {
                "Server rejected batch request (HTTP $code). Individual device lookup fallback recommended."
            }
            Log.d(TAG, "[DIAGNOSTIC TEST] Summary: $summaryMsg")
            Pair(isSuccess, summaryMsg)
        } catch (e: Exception) {
            val err = "Batch API test request failed: ${e.message}"
            Log.e(TAG, "[DIAGNOSTIC TEST] Error: $err", e)
            Pair(false, err)
        }
    }

    suspend fun getTripsReport(
        deviceId: Long? = null,
        from: String,
        to: String
    ): List<ReportTrip> {
        val cacheKey = "${deviceId ?: "all"}:$from:$to"
        tripsCache.get(cacheKey)?.let { return it }

        val result = if (isDemo()) {
            delay(500)
            val devId = deviceId ?: 1L
            val devName = simulatedDevices.find { it.id == devId }?.name ?: "Interstate Truck 04"
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            val fromDate = try { format.parse(from) } catch (_: Exception) { Date(System.currentTimeMillis() - 24 * 3600 * 1000L) }
            val toDate = try { format.parse(to) } catch (_: Exception) { Date() }
            val durationHours = ((toDate?.time ?: System.currentTimeMillis()) - (fromDate?.time ?: (System.currentTimeMillis() - 24 * 3600 * 1000L))) / (1000 * 3600.0)
            val tripCount = when {
                durationHours > 200 -> 32 // Monthly
                durationHours > 48 -> 14  // Weekly
                else -> 4                 // Today
            }

            val trips = mutableListOf<ReportTrip>()
            val sampleLocations = listOf(
                "Central Logistics Depot, Hub A" to Pair(37.7749, -122.4194),
                "Mission Bay Distribution Center" to Pair(37.7690, -122.3890),
                "Oakland Freight Maritime Terminal" to Pair(37.8044, -122.2711),
                "South Bay Enterprise Warehouse" to Pair(37.7394, -122.4494),
                "North Waterfront Fulfillment Yard" to Pair(37.8080, -122.4120),
                "San Jose Logistics Staging Area" to Pair(37.3382, -121.8863),
                "Twin Peaks Transit Zone" to Pair(37.7599, -122.4368),
                "Commercial Delivery Hub Alpha" to Pair(37.7670, -122.4440)
            )

            val stepTime = ((toDate?.time ?: System.currentTimeMillis()) - (fromDate?.time ?: 0L)) / tripCount
            for (i in 0 until tripCount) {
                val startLoc = sampleLocations[i % sampleLocations.size]
                val endLoc = sampleLocations[(i + 1) % sampleLocations.size]
                val startTimeMillis = (fromDate?.time ?: System.currentTimeMillis()) + (i * stepTime) + (15 * 60 * 1000L)
                val durationMs = (25 + (i * 7) % 45) * 60 * 1000L
                val endTimeMillis = startTimeMillis + durationMs
                val tripDistMeters = (14000.0 + ((i * 8500) % 32000))
                val avgSpd = (32.0 + (i % 5) * 4.0) / 1.852
                val maxSpd = (55.0 + (i % 4) * 8.0) / 1.852

                trips.add(
                    ReportTrip(
                        deviceId = devId,
                        deviceName = devName,
                        distance = tripDistMeters,
                        averageSpeed = avgSpd,
                        maxSpeed = maxSpd,
                        spentFuel = (tripDistMeters / 1000.0) * 0.092,
                        startPositionId = (1000 + i * 10).toLong(),
                        endPositionId = (1000 + i * 10 + 9).toLong(),
                        startTime = format.format(Date(startTimeMillis)),
                        startAddress = startLoc.first,
                        startLat = startLoc.second.first,
                        startLon = startLoc.second.second,
                        endTime = format.format(Date(endTimeMillis)),
                        endAddress = endLoc.first,
                        endLat = endLoc.second.first,
                        endLon = endLoc.second.second,
                        duration = durationMs,
                        driverUniqueId = "DRV-0${(i % 3) + 1}",
                        driverName = when (i % 3) {
                            0 -> "Abebe Bekele"
                            1 -> "Dawit Haile"
                            else -> "Michael Tadesse"
                        }
                    )
                )
            }
            com.example.util.ReverseGeocoder.enhanceTrips(context, trips)
        } else {
            val api = traccarApi ?: return emptyList()
            try {
                val rawTrips = api.getTripsReport(deviceId = deviceId, from = from, to = to)
                com.example.util.ReverseGeocoder.enhanceTrips(context, rawTrips)
            } catch (e: Exception) {
                Log.w(TAG, "getTripsReport remote failed: ${e.message}")
                emptyList()
            }
        }
        if (result.isNotEmpty()) {
            tripsCache.put(cacheKey, result)
        }
        return result
    }

    suspend fun getStopsReport(
        deviceId: Long? = null,
        from: String,
        to: String
    ): List<ReportStop> {
        val cacheKey = "${deviceId ?: "all"}:$from:$to"
        stopsCache.get(cacheKey)?.let { return it }

        val result = if (isDemo()) {
            delay(400)
            val devId = deviceId ?: 1L
            val devName = simulatedDevices.find { it.id == devId }?.name ?: "Interstate Truck 04"
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            val fromDate = try { format.parse(from) } catch (_: Exception) { Date(System.currentTimeMillis() - 24 * 3600 * 1000L) }
            val toDate = try { format.parse(to) } catch (_: Exception) { Date() }
            val durationHours = ((toDate?.time ?: System.currentTimeMillis()) - (fromDate?.time ?: (System.currentTimeMillis() - 24 * 3600 * 1000L))) / (1000 * 3600.0)
            val stopCount = when {
                durationHours > 200 -> 36 // Monthly
                durationHours > 48 -> 16  // Weekly
                else -> 5                 // Today
            }

            val stops = mutableListOf<ReportStop>()
            val stopLocations = listOf(
                "Central Logistics Depot Bay 3" to Pair(37.7749, -122.4194),
                "Customer Fulfillment Loading Zone" to Pair(37.7690, -122.3890),
                "Highway Service Plaza Fueling Station" to Pair(37.8044, -122.2711),
                "Fleet Maintenance Yard" to Pair(37.7394, -122.4494),
                "Retail Distribution Staging Terminal" to Pair(37.8080, -122.4120),
                "San Jose Logistics Staging Area" to Pair(37.3382, -121.8863),
                "Twin Peaks Staging Zone, Castro Blvd" to Pair(37.7599, -122.4368)
            )

            val stepTime = ((toDate?.time ?: System.currentTimeMillis()) - (fromDate?.time ?: 0L)) / stopCount
            for (i in 0 until stopCount) {
                val loc = stopLocations[i % stopLocations.size]
                val startTimeMillis = (fromDate?.time ?: System.currentTimeMillis()) + (i * stepTime)
                val durationMs = (15 + (i * 12) % 60) * 60 * 1000L
                val endTimeMillis = startTimeMillis + durationMs

                val isEngineIdling = (i % 2 == 1) // Alternate between parked (engine off) and idling (engine on)
                stops.add(
                    ReportStop(
                        deviceId = devId,
                        deviceName = devName,
                        duration = durationMs,
                        startTime = format.format(Date(startTimeMillis)),
                        endTime = format.format(Date(endTimeMillis)),
                        positionId = (2000 + i).toLong(),
                        latitude = loc.second.first,
                        longitude = loc.second.second,
                        address = loc.first,
                        spentFuel = 0.4 + (i % 3) * 0.2,
                        engineHours = if (isEngineIdling) durationMs / 1000 else 0L,
                        attributes = mapOf("ignition" to isEngineIdling)
                    )
                )
            }
            com.example.util.ReverseGeocoder.enhanceStops(context, stops)
        } else {
            val api = traccarApi ?: return emptyList()
            try {
                val rawStops = api.getStopsReport(deviceId = deviceId, from = from, to = to)
                com.example.util.ReverseGeocoder.enhanceStops(context, rawStops)
            } catch (e: Exception) {
                Log.w(TAG, "getStopsReport remote failed: ${e.message}")
                emptyList()
            }
        }
        if (result.isNotEmpty()) {
            stopsCache.put(cacheKey, result)
        }
        return result
    }

    suspend fun getEventsReport(
        deviceId: Long? = null,
        from: String,
        to: String,
        type: String? = null
    ): List<Event> {
        val cacheKey = "${deviceId ?: "all"}:$from:$to:$type"
        eventsCache.get(cacheKey)?.let { return it }

        val result = if (isDemo()) {
            delay(300)
            val devId = deviceId ?: 1L
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            val toTime = System.currentTimeMillis()
            listOf(
                Event(1, "deviceMoving", format.format(Date(toTime - 30 * 60 * 1000L)), devId, 101, 0, mapOf("speed" to 58.2)),
                Event(2, "geofenceEnter", format.format(Date(toTime - 90 * 60 * 1000L)), devId, 102, 101, mapOf("geofence" to "SF Logistics & Central Depot")),
                Event(3, "alarm", format.format(Date(toTime - 180 * 60 * 1000L)), devId, 103, 0, mapOf("alarm" to "overspeed", "speed" to 88.4)),
                Event(4, "deviceStopped", format.format(Date(toTime - 240 * 60 * 1000L)), devId, 104, 0, mapOf("duration" to 1800000)),
                Event(5, "geofenceExit", format.format(Date(toTime - 360 * 60 * 1000L)), devId, 105, 102, mapOf("geofence" to "Mission Bay Transit Corridor"))
            )
        } else {
            val api = traccarApi ?: return emptyList()
            try {
                api.getEventsReport(deviceId = deviceId, from = from, to = to, type = type)
            } catch (e: Exception) {
                Log.w(TAG, "getEventsReport error: ${e.message}")
                emptyList()
            }
        }
        if (result.isNotEmpty()) {
            eventsCache.put(cacheKey, result)
        }
        return result
    }

    suspend fun getRouteHistory(deviceId: Long, from: String, to: String): List<Position> {
        val cacheKey = "$deviceId:$from:$to"
        routeCache.get(cacheKey)?.let { return it }

        val result = if (isDemo()) {
            // Generate rich mock route coordinates for historical playback & reports
            delay(500)
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            val list = mutableListOf<Position>()
            val startLat = 37.7749
            val startLng = -122.4194
            val fromDate = try { format.parse(from) } catch (_: Exception) { Date(System.currentTimeMillis() - 24 * 3600 * 1000L) }
            val toDate = try { format.parse(to) } catch (_: Exception) { Date() }
            val durationHours = ((toDate?.time ?: System.currentTimeMillis()) - (fromDate?.time ?: (System.currentTimeMillis() - 24 * 3600 * 1000L))) / (1000 * 3600.0)
            val count = when {
                durationHours > 200 -> 75 // Monthly
                durationHours > 48 -> 45  // Weekly
                else -> 28               // Today
            }
            val stepMs = ((toDate?.time ?: System.currentTimeMillis()) - (fromDate?.time ?: 0L)) / count
            
            for (i in 0 until count) {
                val lat = startLat + (i * 0.0028) * if (deviceId % 2 == 0L) 1 else -1
                val lng = startLng + (i * 0.0042)
                val date = Date((fromDate?.time ?: System.currentTimeMillis()) + (i * stepMs))
                val timeString = format.format(date)
                val currentSpdKnots = if (i % 6 == 0) 0.0 else (28.0 + (i % 5) * 4.5)
                
                list.add(
                    Position(
                        id = (10000 + i).toLong(),
                        deviceId = deviceId,
                        protocol = "osmand",
                        deviceTime = timeString,
                        fixTime = timeString,
                        latitude = lat,
                        longitude = lng,
                        altitude = 45.0,
                        speed = currentSpdKnots,
                        course = (45.0 + (i * 12)) % 360,
                        address = "Highway 101 corridor, Marker ${i + 1}",
                        accuracy = 4.0,
                        attributes = mapOf(
                            "ign" to (currentSpdKnots > 0),
                            "voltage" to 13.2,
                            "distance" to (i * 1850.0),
                            "totalDistance" to (i * 1850.0)
                        )
                    )
                )
            }
            list
        } else {
            val api = traccarApi ?: return emptyList()
            val fromMs = com.example.util.TelemetrySanitizerService.parseUtcIso8601(from)?.time
            val toMs = com.example.util.TelemetrySanitizerService.parseUtcIso8601(to)?.time
            val maxSingleWindowMs = 48L * 3600L * 1000L
            val chunkWindowMs = 24L * 3600L * 1000L

            if (fromMs != null && toMs != null && (toMs - fromMs) > maxSingleWindowMs) {
                // Chunk multi-day playback queries into 24h slices and simplify each slice immediately
                val slices = mutableListOf<Pair<String, String>>()
                var cursor: Long = fromMs
                while (cursor < toMs) {
                    val sliceEnd = minOf(cursor + chunkWindowMs, toMs)
                    slices.add(
                        com.example.util.TelemetrySanitizerService.formatToUtcIso8601(java.util.Date(cursor)) to
                            com.example.util.TelemetrySanitizerService.formatToUtcIso8601(java.util.Date(sliceEnd))
                    )
                    cursor = sliceEnd
                }
                val merged = mutableListOf<Position>()
                for ((sliceFrom, sliceTo) in slices) {
                    val rawSlice = fetchRouteWindowRaw(api, deviceId, sliceFrom, sliceTo)
                    if (rawSlice.isNotEmpty()) {
                        val sanitizedSlice = withContext(Dispatchers.Default) {
                            com.example.util.TelemetrySanitizerService.sanitizeRoute(rawSlice, maxPoints = 220)
                        }
                        merged.addAll(sanitizedSlice)
                    }
                }
                withContext(Dispatchers.Default) {
                    com.example.util.PositionSanitizer.sanitize(merged)
                }
            } else {
                val raw = fetchRouteWindowRaw(api, deviceId, from, to)
                withContext(Dispatchers.Default) {
                    com.example.util.PositionSanitizer.sanitize(raw)
                }
            }
        }
        if (result.isNotEmpty()) {
            routeCache.put(cacheKey, result)
        }
        return result
    }

    private suspend fun fetchRouteWindowRaw(
        api: com.example.data.api.TraccarApi,
        deviceId: Long,
        from: String,
        to: String
    ): List<Position> {
        return if (routeReportEndpointUnavailable) {
            try {
                api.getPositions(deviceId, from, to)
            } catch (e2: Exception) {
                Log.w(TAG, "getPositions (remembered fallback) failed: ${e2.message}")
                emptyList()
            }
        } else {
            val reportPositions = try {
                api.getRouteReport(deviceId, from, to)
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401 || e.code() == 403 || e.code() == 404 || e.code() == 405) {
                    routeReportEndpointUnavailable = true
                    Log.w(TAG, "getRouteReport unavailable (HTTP ${e.code()}); switching to getPositions for this session")
                } else {
                    Log.w(TAG, "getRouteReport failed with code ${e.code()}: ${e.message}; trying getPositions fallback")
                }
                emptyList()
            } catch (e: Exception) {
                Log.w(TAG, "getRouteHistory report error: ${e.message}; trying getPositions fallback")
                emptyList()
            }

            if (reportPositions.isNotEmpty()) {
                reportPositions
            } else {
                try {
                    api.getPositions(deviceId, from, to)
                } catch (e2: Exception) {
                    Log.w(TAG, "getPositions fallback failed: ${e2.message}")
                    emptyList()
                }
            }
        }
    }

    suspend fun getServer(): Server? {
        if (isDemo()) {
            return Server(
                id = 1,
                registration = false,
                readonly = false,
                deviceReadonly = false,
                map = "custom",
                latitude = 37.7749,
                longitude = -122.4194,
                zoom = 12,
                version = "6.5"
            )
        } else {
            val api = traccarApi ?: return null
            return try {
                api.getServer()
            } catch (e: Exception) {
                Log.w(TAG, "getServer error: ${e.message}")
                null
            }
        }
    }

    suspend fun getDrivers(): List<Driver> {
        if (isDemo()) {
            return listOf(
                Driver(id = 1, name = "Abebe Bekele", uniqueId = "DRV-01"),
                Driver(id = 2, name = "Dawit Haile", uniqueId = "DRV-02"),
                Driver(id = 3, name = "Michael Tadesse", uniqueId = "DRV-03")
            )
        } else {
            val api = traccarApi ?: return emptyList()
            return try {
                api.getDrivers()
            } catch (e: Exception) {
                Log.w(TAG, "getDrivers error: ${e.message}")
                emptyList()
            }
        }
    }

    suspend fun getGroups(): List<Group> {
        if (isDemo()) {
            return listOf(
                Group(id = 1, name = "Heavy Haul Division"),
                Group(id = 2, name = "Urban Express Couriers")
            )
        } else {
            val api = traccarApi ?: return emptyList()
            return try {
                api.getGroups()
            } catch (e: Exception) {
                Log.w(TAG, "getGroups error: ${e.message}")
                emptyList()
            }
        }
    }


    // GEOFENCE NETWORK MANAGERS OR SANDBOX FALLBACKS
    private val simulatedGeofences = mutableListOf<TraccarGeofence>()

    private fun initPredefinedGeofences() {
        if (simulatedGeofences.isNotEmpty()) return
        simulatedGeofences.addAll(
            listOf(
                TraccarGeofence(
                    id = 101,
                    name = "SF Logistics & Central Depot",
                    description = "Primary freight distribution and staging hub for interstate heavy trucks.",
                    area = "POLYGON ((37.7810 -122.4260, 37.7810 -122.4110, 37.7670 -122.4110, 37.7670 -122.4260, 37.7810 -122.4260))",
                    attributes = mapOf("deviceId" to 1L, "color" to "#3B82F6", "speedLimit" to 50)
                ),
                TraccarGeofence(
                    id = 102,
                    name = "Mission Bay Transit Corridor",
                    description = "Designated high-capacity transit corridor connecting to central docks.",
                    area = "POLYGON ((37.7790 -122.4020, 37.7790 -122.3860, 37.7640 -122.3860, 37.7640 -122.4020, 37.7790 -122.4020))",
                    attributes = mapOf("deviceId" to 1L, "color" to "#60A5FA", "speedLimit" to 65)
                ),
                TraccarGeofence(
                    id = 201,
                    name = "Commercial Delivery Hub Alpha",
                    description = "High-density retail delivery and package fulfillment operating perimeter.",
                    area = "POLYGON ((37.7670 -122.4440, 37.7670 -122.4270, 37.7510 -122.4270, 37.7510 -122.4440, 37.7670 -122.4440))",
                    attributes = mapOf("deviceId" to 2L, "color" to "#10B981", "speedLimit" to 40)
                ),
                TraccarGeofence(
                    id = 202,
                    name = "Twin Peaks Transit Zone",
                    description = "Monitored secondary hill distribution zone for local vans.",
                    area = "POLYGON ((37.7610 -122.4560, 37.7610 -122.4390, 37.7440 -122.4390, 37.7440 -122.4560, 37.7610 -122.4560))",
                    attributes = mapOf("deviceId" to 2L, "color" to "#34D399", "speedLimit" to 45)
                ),
                TraccarGeofence(
                    id = 301,
                    name = "Embarcadero Container Terminal",
                    description = "Port maritime container staging and asset yard perimeter.",
                    area = "POLYGON ((37.8110 -122.4160, 37.8110 -122.3940, 37.7940 -122.3940, 37.7940 -122.4160, 37.8110 -122.4160))",
                    attributes = mapOf("deviceId" to 3L, "color" to "#8B5CF6", "speedLimit" to 30)
                ),
                TraccarGeofence(
                    id = 302,
                    name = "Fisherman's Wharf Port Perimeter",
                    description = "Secure northern waterfront asset holding zone.",
                    area = "POLYGON ((37.8130 -122.4230, 37.8130 -122.4070, 37.7990 -122.4070, 37.7990 -122.4230, 37.8130 -122.4230))",
                    attributes = mapOf("deviceId" to 3L, "color" to "#A78BFA", "speedLimit" to 25)
                ),
                TraccarGeofence(
                    id = 401,
                    name = "Ocean Ave Commercial District",
                    description = "Client visiting and enterprise sales representative zone.",
                    area = "POLYGON ((37.7470 -122.4590, 37.7470 -122.4390, 37.7310 -122.4390, 37.7310 -122.4590, 37.7470 -122.4590))",
                    attributes = mapOf("deviceId" to 4L, "color" to "#F59E0B", "speedLimit" to 55)
                ),
                TraccarGeofence(
                    id = 402,
                    name = "Balboa Express Gateway",
                    description = "Southern freeway corridor entrance boundary.",
                    area = "POLYGON ((37.7390 -122.4510, 37.7390 -122.4340, 37.7210 -122.4340, 37.7210 -122.4510, 37.7390 -122.4510))",
                    attributes = mapOf("deviceId" to 4L, "color" to "#FBBF24", "speedLimit" to 65)
                ),
                TraccarGeofence(
                    id = 501,
                    name = "Metropolitan Operating Boundary",
                    description = "Universal fleet operational perimeter encompassing the San Francisco metro area.",
                    area = "POLYGON ((37.8200 -122.4650, 37.8200 -122.3780, 37.7100 -122.3780, 37.7100 -122.4650, 37.8200 -122.4650))",
                    attributes = mapOf("color" to "#06B6D4", "speedLimit" to 80)
                )
            )
        )
    }

    suspend fun getGeofences(deviceId: Long? = null): List<TraccarGeofence> {
        initPredefinedGeofences()
        if (isDemo()) {
            delay(150)
            return if (deviceId != null) {
                simulatedGeofences.filter { gf ->
                    val targetDevId = (gf.attributes["deviceId"] as? Number)?.toLong()
                    targetDevId == null || targetDevId == deviceId
                }
            } else {
                simulatedGeofences.toList()
            }
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            return try {
                val serverList = api.getGeofences(deviceId = deviceId)
                if (serverList.isNotEmpty()) {
                    serverList
                } else if (deviceId != null) {
                    // Fallback to predefined for demo/sandbox devices if server has none
                    simulatedGeofences.filter { gf ->
                        val targetDevId = (gf.attributes["deviceId"] as? Number)?.toLong()
                        targetDevId == null || targetDevId == deviceId
                    }
                } else {
                    simulatedGeofences.toList()
                }
            } catch (e: Exception) {
                simulatedGeofences.toList()
            }
        }
    }

    suspend fun createGeofence(geofence: TraccarGeofence): TraccarGeofence {
        if (isDemo()) {
            delay(300)
            val newGf = geofence.copy(id = Math.abs(Random().nextLong()))
            simulatedGeofences.add(newGf)
            return newGf
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            return api.createGeofence(geofence)
        }
    }

    suspend fun linkGeofenceDevice(deviceId: Long, geofenceId: Long): Boolean {
        if (isDemo()) {
            delay(300)
            return true
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            val p = TraccarPermission(deviceId = deviceId, geofenceId = geofenceId)
            val response = api.linkGeofenceDevice(p)
            return response.isSuccessful
        }
    }

    suspend fun deleteGeofence(id: Long): Boolean {
        if (isDemo()) {
            delay(300)
            simulatedGeofences.removeAll { it.id == id }
            return true
        } else {
            val api = traccarApi ?: throw IllegalStateException("API not configured")
            val response = api.deleteGeofence(id)
            return response.isSuccessful
        }
    }

    // SANDBOX SIMULATOR BACKEND
    private fun startSandboxSimulation() {
        if (isSimulating) return
        isSimulating = true

        simulatedDevices.clear()
        simulatedDevices.addAll(
            listOf(
                Device(id = 1, name = "Interstate Truck 04", uniqueId = "TRK04", status = "online", category = "truck"),
                Device(id = 2, name = "Enterprise Delivery Van", uniqueId = "VAN12", status = "online", category = "car"),
                Device(id = 3, name = "Asset Container Tracker", uniqueId = "CNT08", status = "offline", category = "arrow"),
                Device(id = 4, name = "Sales Rep Sedan B", uniqueId = "CAR89", status = "online", category = "car")
            )
        )

        // Starting positions around San Francisco with real-time ignition and battery telemetry
        simulatedPositions[1] = Position(1001, 1, "sim", "2026-06-16T12:00:00Z", "2026-06-16T12:00:00Z", true, 37.7749, -122.4194, 15.0, 48.0, 180.0, "Fell St, San Francisco, CA", attributes = mapOf("ignition" to true, "batteryLevel" to 92, "power" to 12.8))
        simulatedPositions[2] = Position(1002, 2, "sim", "2026-06-16T12:00:00Z", "2026-06-16T12:00:00Z", true, 37.7599, -122.4368, 5.0, 22.0, 90.0, "Castro St, San Francisco, CA", attributes = mapOf("ignition" to true, "batteryLevel" to 85, "power" to 12.6))
        simulatedPositions[3] = Position(1003, 3, "sim", "2026-06-16T12:00:00Z", "2026-06-16T12:00:00Z", true, 37.8024, -122.4058, 0.0, 0.0, 0.0, "The Embarcadero, San Francisco, CA", attributes = mapOf("ignition" to false, "batteryLevel" to 42, "power" to 11.9))
        simulatedPositions[4] = Position(1004, 4, "sim", "2026-06-16T12:00:00Z", "2026-06-16T12:00:00Z", true, 37.7394, -122.4494, 23.0, 31.0, 270.0, "Ocean Ave, San Francisco, CA", attributes = mapOf("ignition" to true, "batteryLevel" to 78, "power" to 12.5))

        _realtimePositions.value = simulatedPositions.toMap()
        _realtimeDevices.value = simulatedDevices.toList()

        scope.launch {
            var counter = 0
            while (isSimulating) {
                val intervalSeconds = sessionManager.positionUpdateInterval
                delay(intervalSeconds * 1000L) // Dynamically configured position update interval

                // Update active vehicles positions
                listOf(1L, 2L, 4L).forEach { devId ->
                    val last = simulatedPositions[devId]
                    if (last != null) {
                        // Drift lat/lng slightly to simulate real travel
                        val latDrift = (Random().nextDouble() - 0.5) * 0.0012
                        val lngDrift = (Random().nextDouble() - 0.5) * 0.0016
                        val newSpeed = (30..75).random().toDouble()
                        val newCourse = (0..359).random().toDouble()
                        val currentBatt = (last.attributes["batteryLevel"] as? Number)?.toInt() ?: 85
                        
                        val newPos = last.copy(
                            id = last.id + 1,
                            latitude = last.latitude + latDrift,
                            longitude = last.longitude + lngDrift,
                            speed = newSpeed / 1.852, // convert to knots
                            course = newCourse,
                            deviceTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date()),
                            attributes = mapOf(
                                "ignition" to true,
                                "batteryLevel" to currentBatt,
                                "power" to 12.6,
                                "motion" to true
                            )
                        )
                        simulatedPositions[devId] = newPos
                    }
                }

                _realtimePositions.value = simulatedPositions.toMap()

                // Cache simulation data dynamically
                updateDevicesDatabase(simulatedDevices, simulatedPositions)
            }
        }
    }

    private fun stopSandboxSimulation() {
        isSimulating = false
    }

    companion object {
        fun parsePositionTimeMillis(pos: Position?): Long {
            if (pos == null) return 0L
            val fixMs = com.example.util.TelemetrySanitizerService.parseUtcIso8601(pos.fixTime)?.time ?: 0L
            val devMs = com.example.util.TelemetrySanitizerService.parseUtcIso8601(pos.deviceTime)?.time ?: 0L
            return maxOf(fixMs, devMs)
        }

        fun isRecentPosition(
            pos: Position,
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = 5 * 60_000L
        ): Boolean {
            val ts = parsePositionTimeMillis(pos)
            return ts > 0L && (nowMs - ts) <= maxAgeMs
        }

        fun shouldAcceptPosition(existing: Position?, incoming: Position): Boolean {
            if (incoming.latitude !in -90.0..90.0 || incoming.longitude !in -180.0..180.0) {
                return false
            }
            val isIncomingZero = (incoming.latitude == 0.0 && incoming.longitude == 0.0)
            if (isIncomingZero && existing != null && (existing.latitude != 0.0 || existing.longitude != 0.0)) {
                return false
            }
            if (existing == null) return true

            val existingTime = parsePositionTimeMillis(existing)
            val incomingTime = parsePositionTimeMillis(incoming)

            if (incomingTime > 0L && existingTime > 0L) {
                if (incomingTime < existingTime) return false
                if (incomingTime > existingTime) return true
            } else if (incomingTime > 0L && existingTime == 0L) {
                return true
            }

            if (incoming.id > 0L && existing.id > 0L) {
                val existingLooksLikeCache = existing.protocol == null && existing.id == existing.deviceId
                if (!existingLooksLikeCache && incoming.id < existing.id && incomingTime > 0L && existingTime > 0L) {
                    return false
                }
                if (incoming.id > existing.id) return true
            }

            return incoming.latitude != existing.latitude ||
                incoming.longitude != existing.longitude ||
                incoming.speed != existing.speed ||
                incoming.course != existing.course ||
                incoming.address != existing.address ||
                incoming.attributes["ignition"] != existing.attributes["ignition"] ||
                incoming.attributes["batteryLevel"] != existing.attributes["batteryLevel"] ||
                incoming.attributes["battery"] != existing.attributes["battery"] ||
                incoming.attributes["motion"] != existing.attributes["motion"]
        }
    }
}
