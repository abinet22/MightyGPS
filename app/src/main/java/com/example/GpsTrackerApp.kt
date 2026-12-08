package com.example

import android.app.Application
import android.util.Log
import com.google.android.gms.maps.MapsInitializer

class GpsTrackerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        try {
            MapsInitializer.initialize(applicationContext, MapsInitializer.Renderer.LATEST) { renderer ->
                Log.d("GpsTrackerApp", "MapsInitializer ready: $renderer")
            }
        } catch (e: Throwable) {
            Log.w("GpsTrackerApp", "MapsInitializer warmup skipped: ${e.message}")
        }
    }
}
