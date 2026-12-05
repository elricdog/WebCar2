package com.kododake.aabrowser

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display

object CarDisplayBrowserLauncher {
    const val EXTRA_URL = "car_display_url"
    const val EXTRA_VIDEO_MODE = "car_display_video_mode"

    fun launch(context: Context, url: String, videoMode: Boolean = false): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) return false

        val targetDisplay = findTargetDisplay(context) ?: return false
        val intent = Intent(context, CarDisplayBrowserActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_VIDEO_MODE, videoMode)
        }

        return runCatching {
            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplay.displayId
            }
            context.startActivity(intent, options.toBundle())
        }.isSuccess
    }

    private fun findTargetDisplay(context: Context): Display? {
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
        return displayManager.displays
            .filter { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }
            .maxByOrNull { display ->
                var score = 0
                if (display.flags and Display.FLAG_PRESENTATION != 0) score += 100
                if (display.state == Display.STATE_ON) score += 10
                score += display.displayId
                score
            }
    }
}