package com.kododake.aabrowser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.car.app.Screen
import androidx.car.app.Session
import java.util.concurrent.Executors

class AABrowserCarSession : Session() {

    // Single shared executor for permission callbacks (avoid leaking one per request)
    private val permissionExecutor by lazy { Executors.newSingleThreadExecutor() }

    override fun onCreateScreen(intent: Intent): Screen {
        requestCarPermissionsIfNeeded()
        return BookmarkListCarScreen(carContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // When the user taps the app icon in the AA launcher while already
        // on a WebViewCarScreen, pop back to the lobby (BookmarkListCarScreen).
        val sm = carContext.getCarService(androidx.car.app.ScreenManager::class.java)
        while (sm.stackSize > 1) sm.pop()
    }

    private fun requestCarPermissionsIfNeeded() {
        val needed = listOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.MODIFY_AUDIO_SETTINGS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ).filter {
            carContext.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isEmpty()) return
        carContext.requestPermissions(needed, permissionExecutor) { _, _ -> }
    }
}
