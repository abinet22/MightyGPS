# MightyGPS — Full Application Architecture & Specification

**Application ID:** `com.aistudio.saasgpstracker.tzxuvy`  
**Application Name:** MightyGPS  
**Current Version:** 47.0 (`versionCode = 47`)  
**Target SDK:** Android 36 (minSdk = 24)  
**UI Framework:** Jetpack Compose with Material Design 3 (M3)  
**Architecture:** Model-View-ViewModel (MVVM) + Clean Architecture + Offline-First Room DB  
**Primary Backend:** Traccar GPS Tracking Server (REST & WebSocket Protocols) + Offline Simulation Sandbox

---

## 1. Executive Overview

**MightyGPS** is an enterprise-grade, multi-tenant Software-as-a-Service (SaaS) fleet management and real-time GPS tracking application built for Android. It interfaces directly with Traccar GPS tracking servers to provide real-time vehicle positioning, telemetry monitoring, remote hardware commands, geofencing alarms, animated route playback, multi-vehicle comparison matrices, and PDF/CSV telemetry export.

The application includes an offline-capable simulation mode (**Demo Sandbox**) allowing operators and testers to interact with a realistic fleet without an active external server connection.

---

## 2. Technical Stack & Dependencies

| Component | Technology | Description |
|---|---|---|
| **Language** | Kotlin 2.0+ | Modern Kotlin with Coroutines and Flow |
| **UI Toolkit** | Jetpack Compose | Declarative Material 3 UI with Edge-to-Edge display |
| **Architecture** | MVVM | `TraccarViewModel` managing reactive `StateFlow` states |
| **Networking** | Retrofit 2 & OkHttp 4 | REST client with custom authenticator & persistent cookie jar |
| **Real-Time Data** | OkHttp WebSocket | Persistent socket stream for live location, device, & event updates |
| **Local Persistence** | Room Database | SQLite storage for cached devices, alerts, and offline positions |
| **Serialization** | Moshi & Kotlinx Serialization | JSON serialization with custom model adapters |
| **Image Loading** | Coil Compose | Asynchronous image loading for custom marker icons and logos |
| **Reporting Engine** | Android Native `PdfDocument` | Hardware-accelerated native PDF rendering for fleet reports |
| **Crash Protection** | Custom `CrashLogger` | Out-of-process crash diagnostic handler and recovery activity |

---

## 3. System Architecture & Directory Structure

```
app/src/main/java/com/example/
├── GpsTrackerApp.kt                     # Application entry point & crash logger init
├── MainActivity.kt                      # Root activity, Edge-to-Edge, NavHost configuration
├── data/
│   ├── api/
│   │   ├── TraccarApi.kt                # Retrofit interface for Traccar REST endpoints
│   │   ├── TraccarAuthenticator.kt      # OkHttp Authenticator for transparent session refresh
│   │   ├── TraccarCookieJar.kt          # Persistent SharedPreferences-backed CookieJar
│   │   └── TraccarWebSocket.kt          # WebSocket client for real-time telemetry stream
│   ├── db/
│   │   ├── GpsTrackerDatabase.kt        # Room database definition
│   │   ├── DeviceDao.kt                 # Data Access Object for cached devices
│   │   ├── AlertDao.kt                  # Data Access Object for geofence & alarm logs
│   │   └── CachedEntities.kt            # Room entities (CachedDevice, CachedAlert, etc.)
│   ├── model/
│   │   ├── Models.kt                    # Data classes: Device, Position, User, Event, Report
│   │   └── MoshiAdapters.kt             # Custom Moshi type adapters for flexible server formats
│   ├── pref/
│   │   └── SessionManager.kt            # SharedPreferences manager for credentials & styling
│   └── repo/
│       └── TraccarRepository.kt         # Single source of truth for network & database
├── ui/
│   ├── CrashReportActivity.kt           # Isolated error diagnostics & crash reporting screen
│   ├── map/
│   │   ├── InteractiveMapView.kt        # Jetpack Compose canvas slippy map engine
│   │   └── MapTileProvider.kt           # Tile management for Google, OSM, and Mapbox layers
│   ├── screens/
│   │   ├── LoginScreen.kt               # Authentication screen with host selector & demo sandbox
│   │   ├── DashboardScreen.kt           # Main dashboard host with navigation bar/rail
│   │   ├── FleetComparisonScreen.kt     # Multi-vehicle comparative telemetry & dynamic pruning
│   │   └── tabs/
│   │       ├── MapTab.kt                # Real-time asset locator, camera lock, playback
│   │       ├── DevicesTab.kt            # Fleet listing, search, status filter, device details
│   │       ├── ReportsTab.kt            # Summary, trips, stops, routes & PDF/CSV export
│   │       ├── CommandsTab.kt           # Remote hardware command dispatcher (engine cut, etc.)
│   │       ├── GeofencesTab.kt          # Geofence boundary creator and mapping
│   │       ├── AdminTab.kt              # Multi-tenant user & asset management
│   │       └── SettingsTab.kt           # Localization, cosmetics, intervals & API diagnostics
│   ├── theme/
│   │   ├── Color.kt                     # Dark Cosmic Slate design tokens
│   │   └── Theme.kt                     # Material 3 dynamic color scheme and typography
│   └── viewmodel/
│       ├── TraccarViewModel.kt          # Core application ViewModel orchestrating flows
│       └── AbortController.kt           # Request cancellation & debounce manager
└── util/
    ├── CrashLogger.kt                   # Thread unhandled exception handler & diagnostic logs
    └── NotificationHelper.kt            # Android NotificationChannel for geofence & alarm events
```

---

## 4. Key Functional Modules

### 4.1 Authentication & Session Management
- **Dedicated Enterprise Gateway**: Locked to the specific production host `http://mighty-gps.pro.et/` for seamless operator login without manual server configuration.
- **Multi-Scheme Traccar Authentication**:
  - Primary attempt: `POST /api/session` with `application/x-www-form-urlencoded` credentials (`email` and `password`).
  - Basic Auth fallback: `GET /api/session` with `Authorization: Basic <base64>` header to support servers configured behind strict reverse proxies (Nginx/Apache).
  - Username fallback: `POST /api/session` with `username` field for legacy or customized Traccar deployments.
- **Stale Cookie Invalidation**: Automatic cookie flushing via `TraccarCookieJar.clear()` prior to new login attempts to prevent rejected sessions.
- **Direct Login Interface**: Streamlined UI dedicated strictly to enterprise email and password input without distraction.
- **Real-Time WebSocket Stream (`/api/socket`)**:
  - Live bi-directional connection maintaining continuous real-time updates for telemetry events.
  - Automatically updates vehicle ignition (IGN ON / IGN OFF), real-time speed, battery level (%), and connectivity status across the main dashboard without requiring manual pull-to-refresh.
  - Automatic reconnection backoff and staleness watchdog ensure zero telemetry downtime.

### 4.2 Real-Time Map & Asset Locator
- **Custom Native Canvas Slippy Map Engine**: High-performance rendering in Jetpack Compose without heavyweight proprietary SDK dependencies.
- **Multi-Provider Tile Layers**: Supports Google Roadmap, Google Satellite, Google Terrain, OpenStreetMap Standard, and Mapbox styles.
- **Camera Auto-Tracking**: Smooth animated pan and zoom with automatic lock-on to designated active assets.
- **Telemetry-Aware Dynamic Markers**:
  - Color-coded by state: Moving (Green), Idle (Amber), Offline (Red).
  - Configurable marker icons (Car, Truck, Motorcycle, Bus, Van, Custom).
  - Dynamic info labels displaying asset name, speed, battery, and address.
  - Live status badges reflecting ignition and telemetry from the WebSocket stream.

### 4.3 Telemetry Reports & Route Playback
- **Historical Route Playback**: Animated timeline scrubber tracing coordinate breadcrumbs step-by-step with play, pause, speed adjustment, and address reverse-geocoding.
- **Batch API Diagnostics**: Auto-detects whether the host Traccar server supports multi-device batch reporting (`/api/reports/trips`, `/api/reports/stops`, `/api/reports/summary`) or falls back gracefully to sequential per-device querying.
- **Native PDF Report Export**: Renders structured executive reports complete with branding headers, statistical metrics (mileage, peak speed, idle duration), and chronological activity logs.
- **CSV & Text Export**: Plain-text summary and CSV data generation for spreadsheet and telematics software integration.

### 4.4 Fleet Comparison Matrix
- **Side-by-Side Telemetry Analysis**: Real-time comparison table tracking speed, battery voltage, odometer, ignition status, engine hours, and last update across selected assets.
- **Dynamic State Pruning**: Automatic `LaunchedEffect` listener on `selectedDeviceIds` that immediately removes deselected vehicles from comparison rows to guarantee zero stale data in exports.

### 4.5 Remote Device Commands
- Dispatches hardware commands directly via `/api/commands/send`:
  - **Engine Cut-off / Stop** (`engineStop`)
  - **Engine Resume / Restore** (`engineResume`)
  - **Custom Speed Limiter** (`setSpeedLimit`)
  - **Emergency Alarm** (`alarm`)
- Tracks command delivery acknowledgments and logs dispatch timestamps.

### 4.6 Geofencing & Alert Engine
- Interactive circle and polygon boundary editor on the map.
- Real-time radius calculations determining inside/outside boundary transitions.
- Dispatches native Android system notifications and logs alerts into Room DB when vehicles enter or exit defined zones.

### 4.7 Multi-Language Localization
- Dynamic runtime language switching without restarting the app:
  - **English** (`en`)
  - **Amharic** (`am`) — አማርኛ
  - **Oromo** (`om`) — Afaan Oromoo

---

## 5. Network & Security Specifications

1. **Cleartext Traffic**: Enabled via `android:usesCleartextTraffic="true"` to support self-hosted internal intranet Traccar servers running on HTTP port `8082`.
2. **TLS / HTTPS**: Default fallback for standard domain setups.
3. **Session Interceptor**: Automatically attaches `Authorization` headers and `Accept: application/json` headers on all REST requests.
4. **WebSocket Watchdog**: Staleness detector monitors ping/pong frames; automatically re-establishes dropped socket connections within 5 seconds.
5. **Crash Isolation**: `CrashReportActivity` runs in an independent process (`:crash_handler`), capturing unhandled exceptions and providing real-time diagnostic export without OS crash dialogues.

---

## 6. Build & Play Console Publishing Configuration

- **Application ID:** `com.aistudio.saasgpstracker.tzxuvy` *(Strictly preserved for Google Play Console)*
- **Version Code:** `47`
- **Version Name:** `"47.0"`
- **Compile SDK:** 36 (Android 15 / Vanilla Ice Cream)
- **Target SDK:** 36
- **Min SDK:** 24 (Android 7.0 Nougat)
- **Permissions Declared:**
  - `INTERNET` (API & Tile loading)
  - `ACCESS_NETWORK_STATE` (Connectivity checking)
  - `ACCESS_FINE_LOCATION` & `ACCESS_COARSE_LOCATION` (User-relative map positioning)
  - `POST_NOTIFICATIONS` (Geofence & emergency alarm push alerts)
  - `VIBRATE` (Alarm haptic feedback)
