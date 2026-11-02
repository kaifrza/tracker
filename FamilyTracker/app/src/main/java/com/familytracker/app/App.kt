package com.familytracker.app

import android.app.Application
import com.google.firebase.database.FirebaseDatabase
import org.osmdroid.config.Configuration
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Offline writes queue hote hain aur net aate hi apne aap sync ho jaate hain
        try { FirebaseDatabase.getInstance().setPersistenceEnabled(true) } catch (_: Exception) {}
        // Map speed: zyada download threads, bada persistent tile cache, 7 din tak tiles dobara check nahi
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(filesDir, "osm")
            osmdroidTileCache = File(filesDir, "osm/tiles")
            tileDownloadThreads = 8.toShort()
            tileDownloadMaxQueueSize = 48.toShort()
            tileFileSystemThreads = 8.toShort()
            tileFileSystemMaxQueueSize = 48.toShort()
            cacheMapTileCount = 16.toShort()
            expirationOverrideDuration = 7L * 24 * 3600 * 1000
            tileFileSystemCacheMaxBytes = 300L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 250L * 1024 * 1024
        }
    }
}
