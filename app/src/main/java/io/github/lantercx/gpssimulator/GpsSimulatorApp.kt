package io.github.lantercx.gpssimulator

import android.app.Application
import io.github.lantercx.gpssimulator.data.SnapshotStore
import org.osmdroid.config.Configuration
import java.io.File

class GpsSimulatorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Initialize osmdroid tile cache in app-private storage (no external storage permission needed)
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }
        // Ensure clean inactive state on cold start (no auto-start / no stale active state)
        SnapshotStore.clearToInactive()
    }
}
