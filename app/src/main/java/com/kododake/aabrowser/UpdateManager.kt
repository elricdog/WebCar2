package com.kododake.aabrowser

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import com.kododake.aabrowser.data.BrowserPreferences
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-update system.
 *
 * Checks https://downloads.smi2000.net/intranet/webcar2/Release/latest.json for
 * a version newer than the installed one, downloads the matching APK with the
 * system DownloadManager (progress + resilience), and launches the package
 * installer automatically when the download completes.
 *
 * latest.json format:
 * {
 *   "generatedAtUtc": "...",
 *   "builds": {
 *     "debug":   { "variant":"debug",   "fileName":"AABrowser-1.6.71_debug.apk",
 *                  "stableFileName":"AABrowser-latest-debug.apk", "sizeBytes":..., "lastUpdatedUtc":"..." },
 *     "release": { "variant":"release", "fileName":"AABrowser-1.6.71.apk",
 *                  "stableFileName":"AABrowser-latest-release.apk", "sizeBytes":..., "lastUpdatedUtc":"..." }
 *   }
 * }
 */
object UpdateManager {

    const val LATEST_JSON_URL = "https://downloads.smi2000.net/intranet/webcar2/Release/latest.json"
    private const val RELEASE_BASE_URL = "https://downloads.smi2000.net/intranet/webcar2/Release/"

    private const val PREF_LAST_CHECK = "update_last_check"
    private const val PREF_DISMISSED_VERSION = "update_dismissed_version"

    /** Called on the main thread with the result of a check. */
    data class UpdateInfo(
        val variant: String,          // "debug" | "release"
        val remoteVersion: String,    // e.g. "1.6.72"
        val apkFileName: String,      // versioned file name on the server
        val apkUrl: String,
        val sizeBytes: Long
    )

    /**
     * Fetch latest.json and compare with the installed version.
     * Runs on the calling thread (call from a background thread).
     * Returns null when up-to-date or on any error.
     */
    fun checkForUpdate(context: Context, force: Boolean = false): UpdateInfo? {
        if (!force) {
            // Throttle automatic checks to once per 24h
            val last = BrowserPreferences.getLong(context, PREF_LAST_CHECK, 0L)
            if (System.currentTimeMillis() - last < 24L * 3600_000L) return null
        }
        BrowserPreferences.setLong(context, PREF_LAST_CHECK, System.currentTimeMillis())

        return try {
            val conn = URL(LATEST_JSON_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(text)
            val builds = json.optJSONObject("builds") ?: return null

            // Pick the build matching this installation's variant
            val isDebug = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
            val variantKey = if (isDebug) "debug" else "release"
            val build = builds.optJSONObject(variantKey) ?: return null

            val fileName = build.optString("fileName", "")
            if (fileName.isEmpty()) return null

            // Version comes from the file name: AABrowser-<version>.apk / AABrowser-<version>_debug.apk
            val remoteVersion = extractVersion(fileName) ?: return null
            val localVersion = installedVersion(context) ?: return null

            if (compareVersions(remoteVersion, localVersion) <= 0) return null

            UpdateInfo(
                variant = variantKey,
                remoteVersion = remoteVersion,
                apkFileName = fileName,
                apkUrl = RELEASE_BASE_URL + fileName,
                sizeBytes = build.optLong("sizeBytes", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun installedVersion(context: Context): String? {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (_: Exception) { null }
    }

    /** "AABrowser-1.6.72_debug.apk" → "1.6.72" */
    private fun extractVersion(fileName: String): String? {
        val m = Regex("""AABrowser-(\d+(?:\.\d+)*)""").find(fileName)
        return m?.groupValues?.get(1)
    }

    /** Semantic-ish version compare: returns >0 when a > b. */
    fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va - vb
        }
        return 0
    }

    /** Version the user chose to skip (won't be prompted again unless a newer one appears). */
    fun dismissVersion(context: Context, version: String) {
        BrowserPreferences.setString(context, PREF_DISMISSED_VERSION, version)
    }

    fun isVersionDismissed(context: Context, version: String): Boolean {
        return BrowserPreferences.getString(context, PREF_DISMISSED_VERSION, "") == version
    }

    // ── Download & install ───────────────────────────────────────────────────

    /**
     * Starts the APK download with DownloadManager and registers a one-shot
     * receiver that launches the installer when the download completes.
     * Returns the DownloadManager enqueue id, or -1 on failure.
     */
    fun downloadAndInstall(context: Context, info: UpdateInfo): Long {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val outDir = File(Environment.getExternalStorageDirectory(), "Download")
        val request = DownloadManager.Request(Uri.parse(info.apkUrl)).apply {
            setTitle("WebCar2 ${info.remoteVersion}")
            setDescription("Actualització de l'aplicació")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, info.apkFileName)
        }
        val id = dm.enqueue(request)
        registerInstallReceiver(context, id, info.apkFileName)
        return id
    }

    private fun registerInstallReceiver(context: Context, downloadId: Long, apkFileName: String) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (id != downloadId) return
                ctx.unregisterReceiver(this)

                val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val query = DownloadManager.Query().setFilterById(downloadId)
                val cursor = dm.query(query)
                var status = DownloadManager.STATUS_FAILED
                var path: String? = null
                if (cursor.moveToFirst()) {
                    val colStatus = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val colLocal = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_FILENAME)
                    status = cursor.getInt(colStatus)
                    path = cursor.getString(colLocal)
                }
                cursor.close()

                if (status != DownloadManager.STATUS_SUCCESSFUL || path == null) {
                    Toast.makeText(ctx, "Error en descarregar l'APK", Toast.LENGTH_LONG).show()
                    return
                }
                launchInstaller(ctx, File(path))
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
        }
    }

    /** Shares the downloaded APK with the system package installer. */
    fun launchInstaller(context: Context, apkFile: File) {
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", apkFile)
        } else {
            Uri.fromFile(apkFile)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "No es pot obrir el instal·lador", Toast.LENGTH_LONG).show()
        }
    }

    /** Android 8+: user must grant "install unknown apps" once. */
    fun canInstallUnknownApps(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    fun requestInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(intent) } catch (_: Exception) {}
        }
    }
}