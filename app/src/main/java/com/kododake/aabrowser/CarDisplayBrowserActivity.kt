package com.kododake.aabrowser

import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.color.DynamicColors
import com.kododake.aabrowser.data.BrowserPreferences
import com.kododake.aabrowser.model.UaMode
import com.kododake.aabrowser.model.UserAgentProfile
import com.kododake.aabrowser.web.SpeechSynthesisBridge
import com.kododake.aabrowser.web.WebCar2Bridge
import com.kododake.aabrowser.web.applyUaMode
import com.kododake.aabrowser.web.releaseCompletely

class CarDisplayBrowserActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var backButton: TextView
    private lateinit var forwardButton: TextView

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var pendingPermissionRequest: PermissionRequest? = null
    private var speechSynthesisBridge: SpeechSynthesisBridge? = null
    private var currentUserAgentProfile: UserAgentProfile = UserAgentProfile.ANDROID_CHROME

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)

        if (display?.displayId == android.view.Display.DEFAULT_DISPLAY) {
            finish()
            return
        }

        setContentView(R.layout.activity_car_display_browser)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        webView = findViewById(R.id.carDisplayWebView)
        fullscreenContainer = findViewById(R.id.carDisplayFullscreenContainer)
        backButton = findViewById(R.id.carDisplayBack)
        forwardButton = findViewById(R.id.carDisplayForward)

        currentUserAgentProfile = BrowserPreferences.getUserAgentProfile(this)
        setupButtons()
        setupBackHandling()
        setupWebView()
        loadIntentUrl(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadIntentUrl(intent)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        speechSynthesisBridge?.destroy()
        speechSynthesisBridge = null
        if (::webView.isInitialized) {
            webView.releaseCompletely()
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CODE_WEB_PERMISSIONS) return

        val request = pendingPermissionRequest ?: return
        pendingPermissionRequest = null

        if (grantResults.any { it != PackageManager.PERMISSION_GRANTED }) {
            request.deny()
            return
        }

        val grantable = request.resources.filter { resource ->
            resource in setOf(
                PermissionRequest.RESOURCE_AUDIO_CAPTURE,
                PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
            )
        }.toTypedArray()

        if (grantable.isNotEmpty()) {
            request.grant(grantable)
        } else {
            request.deny()
        }
    }

    private fun setupButtons() {
        backButton.setOnClickListener {
            if (customView != null) {
                exitFullscreen()
            } else if (webView.canGoBack()) {
                webView.goBack()
            } else {
                finish()
            }
            updateNavigationButtons()
        }

        forwardButton.setOnClickListener {
            if (webView.canGoForward()) {
                webView.goForward()
            }
            updateNavigationButtons()
        }

        findViewById<TextView>(R.id.carDisplayReload).setOnClickListener { webView.reload() }
        findViewById<TextView>(R.id.carDisplayClose).setOnClickListener { finish() }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this) {
            when {
                customView != null -> exitFullscreen()
                webView.canGoBack() -> webView.goBack()
                else -> {
                    isEnabled = false
                    finish()
                }
            }
            updateNavigationButtons()
        }
    }

    private fun setupWebView() {
        CookieManager.getInstance().also {
            it.setAcceptCookie(true)
            it.setAcceptThirdPartyCookies(webView, true)
        }

        webView.setBackgroundColor(Color.BLACK)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            @Suppress("DEPRECATION")
            setGeolocationEnabled(true)
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
        }

        speechSynthesisBridge = SpeechSynthesisBridge(webView)
        webView.addJavascriptInterface(
            speechSynthesisBridge!!,
            SpeechSynthesisBridge.BRIDGE_OBJECT_NAME
        )

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val scheme = uri.scheme?.lowercase()
                if (scheme == null || scheme in setOf("http", "https", "about", "file", "data", "javascript")) {
                    return false
                }
                launchExternalUri(uri)
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                view.evaluateJavascript(WebCar2Bridge.aaJs(BuildConfig.VERSION_NAME), null)
                view.evaluateJavascript(SpeechSynthesisBridge.POLYFILL_JS, null)
                if (!url.isNullOrBlank()) {
                    BrowserPreferences.persistUrl(this@CarDisplayBrowserActivity, url)
                }
                title = view.title ?: url ?: getString(R.string.car_display_browser_title)
                updateNavigationButtons()
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: android.net.http.SslError
            ) {
                handler.proceed()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                handlePermissionRequest(request)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, true, false)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?
            ): Boolean {
                if (view == null || resultMsg == null) return false
                val tempView = WebView(view.context)
                tempView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        launchExternalUri(request.url)
                        return true
                    }
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = tempView
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null || callback == null || customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                (view.parent as? ViewGroup)?.removeView(view)
                customView = view
                customViewCallback = callback
                fullscreenContainer.removeAllViews()
                fullscreenContainer.addView(view, FrameLayout.LayoutParams(-1, -1))
                fullscreenContainer.visibility = View.VISIBLE
                webView.visibility = View.INVISIBLE
                updateNavigationButtons()
            }

            override fun onHideCustomView() {
                exitFullscreen(true)
            }
        }

        webView.setDownloadListener { url, _, _, _, _ ->
            val uri = url?.takeIf { it.isNotBlank() }?.let(Uri::parse) ?: return@setDownloadListener
            handleDownload(uri)
        }

        updateNavigationButtons()
    }

    private fun loadIntentUrl(intent: Intent?) {
        if (intent == null) return

        currentUserAgentProfile = BrowserPreferences.getUserAgentProfile(this)
        val requestedUrl = intent.getStringExtra(CarDisplayBrowserLauncher.EXTRA_URL)
            ?.takeIf { it.isNotBlank() }
            ?: BrowserPreferences.resolveInitialUrl(this)
        val navigableUrl = BrowserPreferences.formatNavigableUrl(requestedUrl)
            .ifBlank { BrowserPreferences.defaultUrl() }
        val desktopMode = BrowserPreferences.shouldUseDesktopMode(this)
        val bookmark = BrowserPreferences.getBookmarks(this).firstOrNull { it.url == navigableUrl }

        webView.applyUaMode(
            bookmark?.uaMode ?: UaMode.NULL_OVERRIDE,
            currentUserAgentProfile,
            desktopMode
        )

        if (intent.getBooleanExtra(CarDisplayBrowserLauncher.EXTRA_VIDEO_MODE, false)) {
            webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        } else {
            webView.setLayerType(View.LAYER_TYPE_NONE, null)
        }

        if (webView.url != navigableUrl) {
            webView.loadUrl(navigableUrl)
        }
    }

    private fun handlePermissionRequest(request: PermissionRequest) {
        val grantable = request.resources.filter {
            it in setOf(
                PermissionRequest.RESOURCE_AUDIO_CAPTURE,
                PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
            )
        }.toTypedArray()
        if (grantable.isEmpty()) {
            request.deny()
            return
        }

        val permissionsToRequest = buildList {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in grantable &&
                ContextCompat.checkSelfPermission(this@CarDisplayBrowserActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in grantable &&
                ContextCompat.checkSelfPermission(this@CarDisplayBrowserActivity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.CAMERA)
            }
        }

        if (permissionsToRequest.isEmpty()) {
            request.grant(grantable)
            return
        }

        pendingPermissionRequest = request
        ActivityCompat.requestPermissions(this, permissionsToRequest.toTypedArray(), REQUEST_CODE_WEB_PERMISSIONS)
    }

    private fun handleDownload(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            runCatching {
                val fileName = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "download"
                val request = DownloadManager.Request(uri).apply {
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    addRequestHeader("Cookie", CookieManager.getInstance().getCookie(uri.toString()))
                }
                val downloadManager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                downloadManager.enqueue(request)
                Toast.makeText(this, getString(R.string.download_started), Toast.LENGTH_SHORT).show()
                return
            }
        }
        openUriExternally(uri)
    }

    private fun launchExternalUri(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "https" && (uri.host?.contains("maps.google") == true || uri.host?.contains("maps.app.goo.gl") == true)) {
            val query = uri.getQueryParameter("q") ?: uri.getQueryParameter("destination")
            if (!query.isNullOrBlank()) {
                openUriExternally(Uri.parse("geo:0,0?q=${Uri.encode(query)}"))
                return
            }
        }
        openUriExternally(uri)
    }

    private fun openUriExternally(uri: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(this, R.string.error_open_external, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateNavigationButtons() {
        backButton.isEnabled = customView != null || webView.canGoBack()
        forwardButton.isEnabled = webView.canGoForward()
        backButton.alpha = if (backButton.isEnabled) 1f else 0.45f
        forwardButton.alpha = if (forwardButton.isEnabled) 1f else 0.45f
    }

    private fun exitFullscreen(fromWebChrome: Boolean = false) {
        val activeCustomView = customView ?: return
        fullscreenContainer.removeView(activeCustomView)
        fullscreenContainer.visibility = View.GONE
        webView.visibility = View.VISIBLE
        val callback = customViewCallback
        customView = null
        customViewCallback = null
        if (!fromWebChrome) {
            callback?.onCustomViewHidden()
        }
        updateNavigationButtons()
    }

    companion object {
        private const val REQUEST_CODE_WEB_PERMISSIONS = 2401
    }
}