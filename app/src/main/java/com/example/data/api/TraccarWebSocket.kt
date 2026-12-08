package com.example.data.api

import android.util.Log
import com.example.data.model.Device
import com.example.data.model.Event
import com.example.data.model.Position
import com.example.data.model.SocketUpdate
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.*
import okio.ByteString
import java.util.concurrent.TimeUnit

class TraccarWebSocket(
    private val serverUrl: String,
    private val credentialsProvider: () -> Pair<String, String>?,
    private val onBeforeConnect: (suspend () -> Unit)? = null
) {
    private val TAG = "TraccarWebSocket"
    private var client: OkHttpClient? = null
    private var webSocket: WebSocket? = null

    private val moshi = Moshi.Builder()
        .add(DeviceAdapter())
        .add(PositionAdapter())
        .add(UserAdapter())
        .add(EventAdapter())
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val socketUpdateAdapter = moshi.adapter(SocketUpdate::class.java)
    private val positionListAdapter = moshi.adapter<List<Position>>(
        Types.newParameterizedType(List::class.java, Position::class.java)
    )
    private val deviceListAdapter = moshi.adapter<List<Device>>(
        Types.newParameterizedType(List::class.java, Device::class.java)
    )
    private val singlePositionAdapter = moshi.adapter(Position::class.java)
    private val singleDeviceAdapter = moshi.adapter(Device::class.java)

    private val _updates = MutableSharedFlow<SocketUpdate>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val updates: SharedFlow<SocketUpdate> = _updates.asSharedFlow()

    private val _connectionState = MutableSharedFlow<Boolean>(replay = 1)
    val connectionState: SharedFlow<Boolean> = _connectionState.asSharedFlow()

    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var connectJob: Job? = null
    private var reconnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var failedAttempts = 0

    @Volatile
    private var isExplicitlyDisconnected = false

    @Volatile
    var lastMessageAt: Long = System.currentTimeMillis()
        private set

    @Volatile
    var lastDataMessageAt: Long = 0L
        private set

    fun startStalenessWatchdog(thresholdMs: Long = 25_000) {
        watchdogJob?.cancel()
        watchdogJob = coroutineScope.launch {
            while (isActive) {
                delay(5_000)
                if (!isExplicitlyDisconnected && (System.currentTimeMillis() - lastMessageAt > thresholdMs)) {
                    Log.w(TAG, "Socket stale (no messages in ${thresholdMs}ms) — forcing reconnect")
                    lastMessageAt = System.currentTimeMillis()
                    connect()
                }
            }
        }
    }

    fun connect() {
        isExplicitlyDisconnected = false
        reconnectJob?.cancel()
        connectJob?.cancel()

        connectJob = coroutineScope.launch {
            try {
                onBeforeConnect?.invoke()
            } catch (e: Exception) {
                Log.w(TAG, "Pre-connect session check warning: ${e.message}")
            }
            if (!isActive || isExplicitlyDisconnected) return@launch
            openWebSocketInternal()
        }
    }

    private fun openWebSocketInternal() {
        disconnectInternal()

        val credential = credentialsProvider()
        val basicToken = if (credential != null) {
            Credentials.basic(credential.first, credential.second, java.nio.charset.StandardCharsets.UTF_8)
        } else null

        val isHttps = serverUrl.trim().startsWith("https://", ignoreCase = true)
        val cleanUrl = serverUrl
            .replace("https://", "", ignoreCase = true)
            .replace("http://", "", ignoreCase = true)
            .replace("wss://", "", ignoreCase = true)
            .replace("ws://", "", ignoreCase = true)
            .trim()

        if (cleanUrl.isBlank() || cleanUrl.equals("DEMO", ignoreCase = true)) {
            _connectionState.tryEmit(false)
            return
        }

        val appendPath = if (cleanUrl.endsWith("/")) "api/socket" else "/api/socket"
        val protocol = if (isHttps) "wss://" else "ws://"
        val finalSocketUrl = "$protocol$cleanUrl$appendPath"

        Log.d(TAG, "Connecting to Traccar WebSocket: $finalSocketUrl")

        val clientInterceptor = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(10, TimeUnit.SECONDS)
            .cookieJar(TraccarCookieJar)
            .retryOnConnectionFailure(true)
            .build()
        client = clientInterceptor

        val requestBuilder = Request.Builder()
            .url(finalSocketUrl)
            .header("Accept", "application/json")

        if (basicToken != null) {
            requestBuilder.header("Authorization", basicToken)
        }

        val request = requestBuilder.build()

        webSocket = client?.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "Traccar WebSocket connection established successfully (HTTP ${response.code})")
                failedAttempts = 0
                lastMessageAt = System.currentTimeMillis()
                _connectionState.tryEmit(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                lastMessageAt = System.currentTimeMillis()
                parseAndEmitPayload(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                lastMessageAt = System.currentTimeMillis()
                parseAndEmitPayload(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "Traccar WebSocket closing: $code / $reason")
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "Traccar WebSocket Closed: $reason ($code)")
                _connectionState.tryEmit(false)
                scheduleReconnect(isProxyHttp200 = false)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val errorMsg = t.message ?: (response?.let { "HTTP ${it.code} ${it.message}" } ?: "Unknown socket error")
                val isProxyHttp200 = errorMsg.contains("200 OK", ignoreCase = true)

                if (failedAttempts < 2) {
                    Log.w(TAG, "WebSocket connection notice: $errorMsg. REST live sync active.")
                } else {
                    Log.d(TAG, "WebSocket offline: $errorMsg")
                }
                failedAttempts++
                _connectionState.tryEmit(false)
                scheduleReconnect(isProxyHttp200 = isProxyHttp200)
            }
        })
    }

    private fun scheduleReconnect(isProxyHttp200: Boolean) {
        if (isExplicitlyDisconnected) return
        reconnectJob?.cancel()
        val backoffSeconds = when {
            isProxyHttp200 -> 25L
            failedAttempts <= 1 -> 2L
            failedAttempts == 2 -> 4L
            failedAttempts == 3 -> 8L
            else -> 15L
        }
        reconnectJob = coroutineScope.launch {
            delay(backoffSeconds * 1000L)
            if (!isExplicitlyDisconnected) {
                Log.d(TAG, "Attempting WebSocket reconnect after ${backoffSeconds}s...")
                connect()
            }
        }
    }

    private fun parseAndEmitPayload(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        try {
            if (trimmed.startsWith("{")) {
                // Try primary SocketUpdate standard JSON structure
                val update = socketUpdateAdapter.fromJson(trimmed)
                if (update != null && (update.positions != null || update.devices != null || update.events != null)) {
                    if (!update.positions.isNullOrEmpty() || !update.devices.isNullOrEmpty()) {
                        lastDataMessageAt = System.currentTimeMillis()
                    }
                    _updates.tryEmit(update)
                    return
                }

                // Try single Position object fallback
                try {
                    val singlePos = singlePositionAdapter.fromJson(trimmed)
                    if (singlePos != null && (singlePos.latitude != 0.0 || singlePos.longitude != 0.0 || singlePos.deviceId != 0L)) {
                        lastDataMessageAt = System.currentTimeMillis()
                        _updates.tryEmit(SocketUpdate(positions = listOf(singlePos)))
                        return
                    }
                } catch (_: Exception) {}

                // Try single Device object fallback
                try {
                    val singleDev = singleDeviceAdapter.fromJson(trimmed)
                    if (singleDev != null && singleDev.id != 0L) {
                        lastDataMessageAt = System.currentTimeMillis()
                        _updates.tryEmit(SocketUpdate(devices = listOf(singleDev)))
                        return
                    }
                } catch (_: Exception) {}
            } else if (trimmed.startsWith("[")) {
                // Array of positions fallback
                try {
                    val posList = positionListAdapter.fromJson(trimmed)
                    if (!posList.isNullOrEmpty()) {
                        lastDataMessageAt = System.currentTimeMillis()
                        _updates.tryEmit(SocketUpdate(positions = posList))
                        return
                    }
                } catch (_: Exception) {}

                // Array of devices fallback
                try {
                    val devList = deviceListAdapter.fromJson(trimmed)
                    if (!devList.isNullOrEmpty()) {
                        lastDataMessageAt = System.currentTimeMillis()
                        _updates.tryEmit(SocketUpdate(devices = devList))
                        return
                    }
                } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse Traccar WebSocket payload: ${e.message}")
        }
    }

    private fun disconnectInternal() {
        try {
            webSocket?.close(1000, "Reset")
        } catch (_: Exception) {
            // ignore
        }
        webSocket = null
        client = null
    }

    fun disconnect() {
        isExplicitlyDisconnected = true
        connectJob?.cancel()
        watchdogJob?.cancel()
        reconnectJob?.cancel()
        disconnectInternal()
        _connectionState.tryEmit(false)
    }
}

