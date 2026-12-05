package com.kododake.aabrowser

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.kododake.aabrowser.data.BrowserPreferences
import com.kododake.aabrowser.model.AaTouchMode
import com.kododake.aabrowser.web.SpeechSynthesisBridge
import com.kododake.aabrowser.web.WebCar2Bridge
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Car screen that renders a real WebView directly onto the Android Auto surface.
 *
 * This uses [AppManager.setSurfaceCallback] — the official Car App SDK mechanism for
 * CATEGORY_NAVIGATION apps to draw custom content (e.g. maps, browsers) on the car display.
 * The surface IS the DHU screen, so the WebView renders there, not on the phone.
 *
 * Interaction is forwarded via [SurfaceCallback.onClick] / [SurfaceCallback.onScroll]
 * (Car API level 5, supported by DHU v2 which negotiates API 7).
 */
@SuppressLint("SetJavaScriptEnabled")
class WebViewCarScreen(
    carContext: CarContext,
    private val url: String,
    /** When true, use hardware layer + lockHardwareCanvas so video frames are visible. */
    private val videoMode: Boolean = false
) : Screen(carContext) {

    companion object {
        /** Active car-side WebView — used by RemoteInputActivity to dispatch remote touch/key. */
        @Volatile
        var activeWebView: WebView? = null
            private set

        @Volatile
        var activePointerX: Float = 0f
        @Volatile
        var activePointerY: Float = 0f

        val mainHandler = Handler(Looper.getMainLooper())

        fun dispatchRemoteTap(x: Float, y: Float) {
            val wv = activeWebView ?: return
            mainHandler.post {
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                val up = MotionEvent.obtain(now, now + 5L, MotionEvent.ACTION_UP, x, y, 0)
                wv.dispatchTouchEvent(down)
                wv.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
            }
        }

        fun dispatchRemoteDragStart(x: Float, y: Float) {
            val wv = activeWebView ?: return
            mainHandler.post {
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                wv.dispatchTouchEvent(down)
                down.recycle()
            }
        }

        fun dispatchRemoteDragMove(x: Float, y: Float) {
            val wv = activeWebView ?: return
            mainHandler.post {
                val now = SystemClock.uptimeMillis()
                val move = MotionEvent.obtain(now, now, MotionEvent.ACTION_MOVE, x, y, 0)
                wv.dispatchTouchEvent(move)
                move.recycle()
            }
        }

        fun dispatchRemoteDragEnd(x: Float, y: Float) {
            val wv = activeWebView ?: return
            mainHandler.post {
                val now = SystemClock.uptimeMillis()
                val up = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, x, y, 0)
                wv.dispatchTouchEvent(up)
                up.recycle()
            }
        }

        fun dispatchRemoteText(text: String) {
            val wv = activeWebView ?: return
            val escaped = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n")
            mainHandler.post {
                wv.evaluateJavascript(
                    """
                    (function(){
                        var el = document.activeElement;
                        if(el && (el.tagName==='INPUT'||el.tagName==='TEXTAREA'||el.isContentEditable)){
                            document.execCommand('insertText', false, '$escaped');
                        } else {
                            var inputs = document.querySelectorAll('input:not([type=hidden]),textarea,[contenteditable=true]');
                            if(inputs.length>0){ inputs[0].focus(); document.execCommand('insertText', false, '$escaped'); }
                        }
                    })();
                    """.trimIndent(),
                    null
                )
            }
        }

        fun dispatchRemoteBackspace() {
            val wv = activeWebView ?: return
            mainHandler.post {
                val downEvt = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL)
                val upEvt = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DEL)
                wv.dispatchKeyEvent(downEvt)
                wv.dispatchKeyEvent(upEvt)
            }
        }

        fun dispatchRemoteEnter() {
            val wv = activeWebView ?: return
            mainHandler.post {
                val downEvt = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER)
                val upEvt = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER)
                wv.dispatchKeyEvent(downEvt)
                wv.dispatchKeyEvent(upEvt)
            }
        }

        fun isCarScreenActive(): Boolean = activeWebView != null
    }

    private val aaTouchMode = BrowserPreferences.getAaTouchMode(carContext)
    private val aaCursorSpeed = BrowserPreferences.getAaCursorSpeed(carContext)
    private val aaCursorScrollSpeed = BrowserPreferences.getAaCursorScrollSpeed(carContext)

    init {
        // Clean up when this screen goes to background (or is finished)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                stopRendering()
                try {
                    carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
                } catch (_: Exception) {}
            }
        })
    }

    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var speechSynthesisBridge: SpeechSynthesisBridge? = null
    private var activeSurface: SurfaceContainer? = null
    private var rendering = false
    private var carPresentation: android.app.Presentation? = null

    private val renderRunnable = object : Runnable {
        override fun run() {
            drawFrame()
            if (rendering) handler.postDelayed(this, 16L)
        }
    }

    // ---- Touch / gesture state -----------------------------------------------
    // We synthesize MotionEvents so the WebView gets real touch input with proper
    // physics (inertia, momentum, JS scroll events) instead of raw scrollBy().
    //
    // Car App SDK onScroll() only delivers deltas — no absolute finger position.
    // We maintain a persistent virtual pointer (pointerX/Y) that is:
    //  • reset to the surface centre when the WebView is first created
    //  • snapped to the exact position on every onClick(x, y)
    //  • advanced by scroll deltas so it tracks where the finger is going
    // This means: after tapping anywhere, the next drag starts from that point ✓
    // A drag with no prior tap still anchors at the last known position (or centre).

    private var pointerX = 0f  // virtual finger position — updated by clicks & scrolls
    private var pointerY = 0f

    private val cursorOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = carContext.resources.displayMetrics.density * 2f
    }
    private val cursorCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = carContext.resources.displayMetrics.density * 1.5f
    }
    private val cursorAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2ED3FF")
        style = Paint.Style.FILL
    }
    private val cursorDragPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF9F1C")
        style = Paint.Style.FILL
    }
    private val cursorTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = carContext.resources.displayMetrics.density * 13f
    }

    // ---- Debug console overlay -----------------------------------------------
    private val debugMode = BrowserPreferences.isDebugMode(carContext)
    private var debugOverlayExpanded = true
    private val debugLogs = mutableListOf<Pair<String, Int>>() // message, color
    private val DEBUG_MAX_LINES = 80
    private val debugBgPaint = Paint().apply { color = Color.argb(180, 0, 0, 0) }
    private val debugHeaderPaint = Paint().apply { color = Color.argb(220, 30, 30, 30) }
    private val debugHeaderTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = carContext.resources.displayMetrics.density * 12f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val debugLogPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = carContext.resources.displayMetrics.density * 10f
        typeface = android.graphics.Typeface.MONOSPACE
    }
    private val debugHeaderHeight = carContext.resources.displayMetrics.density * 28f

    private fun debugLogColor(level: ConsoleMessage.MessageLevel): Int = when (level) {
        ConsoleMessage.MessageLevel.ERROR -> Color.rgb(255, 80, 80)
        ConsoleMessage.MessageLevel.WARNING -> Color.rgb(255, 200, 60)
        ConsoleMessage.MessageLevel.DEBUG -> Color.rgb(130, 180, 255)
        ConsoleMessage.MessageLevel.TIP -> Color.rgb(100, 220, 100)
        else -> Color.WHITE
    }

    private fun isCursorTrackpadMode(): Boolean = aaTouchMode == AaTouchMode.CURSOR_TRACKPAD

    // Active scroll gesture
    private var scrollActive = false
    private var scrollDownTime = 0L
    private var pendingScrollEnd: Runnable? = null
    private val SCROLL_END_MS = 120L   // ms of silence before we send ACTION_UP

    private val surfaceCallback = object : SurfaceCallback {

        override fun onSurfaceAvailable(container: SurfaceContainer) {
            activeSurface = container
            // WebView must be created on the main thread; SurfaceCallback can fire on any thread
            handler.post {
                setupWebView(container.width, container.height)

                // Advanced Touch-Mouse Bypass: If the user provides SYSTEM_ALERT_WINDOW permission
                // we can just put a transparent Presentation on the Car Display. 
                // This gives us REAL absolute MotionEvents bypassing the Car App SDK entirely!
                if (isCursorTrackpadMode() || !tryPresentationMode(container)) {
                    rendering = true
                    handler.post(renderRunnable)
                }
            }
        }

        override fun onSurfaceDestroyed(container: SurfaceContainer) {
            stopRendering()
            activeSurface = null
        }

        override fun onVisibleAreaChanged(visibleArea: Rect) {
            // Don't resize — the WebView must always fill the full surface.
            // The visible area is just information about which part isn't occluded
            // by template UI; actual window resize triggers onSurfaceDestroyed/Available.
        }
        override fun onStableAreaChanged(stableArea: Rect) {
            // Same as above — keep full surface dimensions.
        }

        // Car API 5+ interaction callbacks — always available on DHU (negotiates API 7)

        override fun onClick(x: Float, y: Float) {
            handler.post {
                val wv = webView ?: return@post
                // Debug overlay: tap on the header bar to toggle collapsed/expanded
                if (debugMode && y <= debugHeaderHeight) {
                    debugOverlayExpanded = !debugOverlayExpanded
                    drawFrame()
                    return@post
                }
                if (isCursorTrackpadMode()) {
                    pointerX = x.coerceIn(0f, wv.width.toFloat())
                    pointerY = y.coerceIn(0f, wv.height.toFloat())
                    activePointerX = pointerX
                    activePointerY = pointerY
                    drawFrame()                  // immediate visual update
                    dispatchTap(wv, pointerX, pointerY)
                    return@post
                }
                if (scrollActive) return@post   // finger was dragging, not tapping
                pointerX = x   // remember tap position for the next drag gesture
                pointerY = y
                dispatchTap(wv, x, y)
            }
        }

        override fun onScroll(distanceX: Float, distanceY: Float) {
            handler.post {
                val wv = webView ?: return@post
                val now = SystemClock.uptimeMillis()

                if (isCursorTrackpadMode()) {
                    if (!scrollActive) {
                        scrollActive = true
                        scrollDownTime = now
                        val down = MotionEvent.obtain(
                            scrollDownTime,
                            now,
                            MotionEvent.ACTION_DOWN,
                            pointerX,
                            pointerY,
                            0
                        )
                        wv.dispatchTouchEvent(down)
                        down.recycle()
                    }

                    val prevX = pointerX
                    val prevY = pointerY
                    updatePointer(wv, distanceX, distanceY, aaCursorScrollSpeed)

                    // Edge-wrap: if the cursor hit a screen edge during an active
                    // scroll, lift the finger, warp to the opposite edge, and
                    // restart the drag so scrolling can continue indefinitely.
                    val maxX = wv.width.toFloat()
                    val maxY = wv.height.toFloat()
                    val hitEdge = (pointerX <= 0f && prevX > 0f) ||
                                  (pointerX >= maxX && prevX < maxX) ||
                                  (pointerY <= 0f && prevY > 0f) ||
                                  (pointerY >= maxY && prevY < maxY)
                    if (hitEdge && scrollActive) {
                        val up = MotionEvent.obtain(scrollDownTime, now,
                            MotionEvent.ACTION_UP, pointerX, pointerY, 0)
                        wv.dispatchTouchEvent(up)
                        up.recycle()

                        if (pointerY <= 0f) pointerY = maxY - 1f
                        else if (pointerY >= maxY) pointerY = 1f
                        if (pointerX <= 0f) pointerX = maxX - 1f
                        else if (pointerX >= maxX) pointerX = 1f
                        activePointerX = pointerX
                        activePointerY = pointerY

                        scrollDownTime = now
                        val down = MotionEvent.obtain(scrollDownTime, now,
                            MotionEvent.ACTION_DOWN, pointerX, pointerY, 0)
                        wv.dispatchTouchEvent(down)
                        down.recycle()
                    }

                    val move = MotionEvent.obtain(
                        scrollDownTime,
                        now,
                        MotionEvent.ACTION_MOVE,
                        pointerX,
                        pointerY,
                        0
                    )
                    wv.dispatchTouchEvent(move)
                    move.recycle()

                    pendingScrollEnd?.let { handler.removeCallbacks(it) }
                    pendingScrollEnd = Runnable {
                        releaseActiveScroll(wv)
                    }
                    handler.postDelayed(pendingScrollEnd!!, SCROLL_END_MS)
                    return@post
                }

                if (!scrollActive) {
                    // ACTION_DOWN at the virtual pointer position.
                    // pointerX/Y is the last click position (or surface centre at startup),
                    // so after tapping an element the next drag starts from that element ✓.
                    scrollDownTime = now
                    scrollActive   = true
                    val down = MotionEvent.obtain(scrollDownTime, now,
                                                  MotionEvent.ACTION_DOWN, pointerX, pointerY, 0)
                    wv.dispatchTouchEvent(down)
                    down.recycle()
                }

                // GestureDetector convention: distanceX = prevX − currX
                // → virtual finger current position = prev − distance
                pointerX = (pointerX - distanceX).coerceIn(0f, wv.width.toFloat())
                pointerY = (pointerY - distanceY).coerceIn(0f, wv.height.toFloat())

                val move = MotionEvent.obtain(scrollDownTime, now,
                                              MotionEvent.ACTION_MOVE,
                                              pointerX, pointerY, 0)
                wv.dispatchTouchEvent(move)
                move.recycle()

                // Reset the idle timer that will fire ACTION_UP
                pendingScrollEnd?.let { handler.removeCallbacks(it) }
                pendingScrollEnd = Runnable {
                    scrollActive = false
                    val up = MotionEvent.obtain(scrollDownTime,
                                                SystemClock.uptimeMillis(),
                                                MotionEvent.ACTION_UP, pointerX, pointerY, 0)
                    wv.dispatchTouchEvent(up)
                    up.recycle()
                }
                handler.postDelayed(pendingScrollEnd!!, SCROLL_END_MS)
            }
        }

        override fun onFling(velocityX: Float, velocityY: Float) {
            handler.post {
                val wv = webView ?: return@post
                if (isCursorTrackpadMode()) {
                    if (scrollActive) {
                        pendingScrollEnd?.let { handler.removeCallbacks(it) }
                        pendingScrollEnd = null
                        releaseActiveScroll(wv)
                        wv.flingScroll(-velocityX.toInt(), -velocityY.toInt())
                    }
                    return@post
                }

                // Cancel the pending scroll-end; we'll close the gesture ourselves.
                pendingScrollEnd?.let { handler.removeCallbacks(it) }
                pendingScrollEnd = null

                if (scrollActive) {
                    scrollActive = false
                    // ACTION_CANCEL so WebView doesn't try to compute its own fling
                    // velocity from the (limited) MOVE history we sent.
                    val cancel = MotionEvent.obtain(scrollDownTime,
                                                    SystemClock.uptimeMillis(),
                                                    MotionEvent.ACTION_CANCEL,
                                                    pointerX, pointerY, 0)
                    wv.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }

                // velocityX/Y follow GestureDetector convention (finger velocity).
                // flingScroll() wants content velocity → negate.
                wv.flingScroll(-velocityX.toInt(), -velocityY.toInt())
            }
        }

        override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
            handler.post {
                // scaleFactor > 1 = zoom in, < 1 = zoom out (confirmed by Car SDK docs)
                webView?.zoomBy(scaleFactor)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(width: Int, height: Int) {
        webView?.destroy()
        activeWebView = null
        val wv = WebView(carContext).also { webView = it; activeWebView = it }
        // Initialise virtual pointer to the centre of the new surface
        pointerX = width  / 2f
        pointerY = height / 2f
        // In normal mode: software layer so draw(canvas) captures all content cheaply.
        // In video mode: hardware layer so the GPU compositor renders video textures;
        // drawFrame() then uses lockHardwareCanvas() to composite them correctly.
        if (videoMode) {
            wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        } else {
            wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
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
        // TTS bridge: inject the polyfill after each page load so window.speechSynthesis works
        val ttsBridge = SpeechSynthesisBridge(wv, carMode = true).also { speechSynthesisBridge = it }
        wv.addJavascriptInterface(ttsBridge, SpeechSynthesisBridge.BRIDGE_OBJECT_NAME)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val scheme = uri.scheme?.lowercase()
                // Let normal web navigation through
                if (scheme == null || scheme in setOf("http", "https", "about", "file", "data", "javascript")) {
                    return false
                }
                // External scheme (geo:, intent://, market:, tel:…) — launch on phone/car
                launchExternalUri(uri)
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                view.evaluateJavascript(WebCar2Bridge.aaJs(BuildConfig.VERSION_NAME), null)
                view.evaluateJavascript(SpeechSynthesisBridge.POLYFILL_JS, null)
            }

            override fun onReceivedSslError(
                view: WebView, handler: SslErrorHandler, error: android.net.http.SslError
            ) {
                // In AA mode there is no UI to show an interstitial, so proceed automatically.
                // The same sites load fine in a real Chrome browser, so this matches that behaviour.
                handler.proceed()
            }
        }
        // Auto-grant mic/camera and geolocation — Android OS permissions are already
        // granted to the app, so delegating silently is safe here.
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                if (debugMode) {
                    val tag = when (consoleMessage.messageLevel()) {
                        ConsoleMessage.MessageLevel.ERROR -> "ERR"
                        ConsoleMessage.MessageLevel.WARNING -> "WRN"
                        ConsoleMessage.MessageLevel.DEBUG -> "DBG"
                        ConsoleMessage.MessageLevel.TIP -> "TIP"
                        else -> "LOG"
                    }
                    val line = "[$tag] ${consoleMessage.message()}"
                    val color = debugLogColor(consoleMessage.messageLevel())
                    synchronized(debugLogs) {
                        debugLogs.add(line to color)
                        while (debugLogs.size > DEBUG_MAX_LINES) debugLogs.removeAt(0)
                    }
                }
                return super.onConsoleMessage(consoleMessage)
            }
            override fun onPermissionRequest(request: PermissionRequest) {
                val grantable = request.resources.filter {
                    it in setOf(
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE,
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                        PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                    )
                }.toTypedArray()
                if (grantable.isNotEmpty()) request.grant(grantable) else request.deny()
            }
            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, true, false)
            }

            override fun onCreateWindow(
                view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?
            ): Boolean {
                if (view == null || resultMsg == null) return false
                // Capture the URL the page wants to open in a new window and launch externally
                val tempView = WebView(view.context)
                tempView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        handler.post { launchExternalUri(request.url) }
                        return true
                    }
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = tempView
                resultMsg.sendToTarget()
                return true
            }
        }
        wv.measure(
            View.MeasureSpec.makeMeasureSpec(width,  View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        wv.layout(0, 0, width, height)
        wv.loadUrl(url)
    }

    private fun resizeWebView(width: Int, height: Int) {
        val wv = webView ?: return
        if (width <= 0 || height <= 0) return
        if (wv.width == width && wv.height == height) return
        wv.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        wv.layout(0, 0, width, height)
        pointerX = pointerX.coerceIn(0f, width.toFloat())
        pointerY = pointerY.coerceIn(0f, height.toFloat())
        activePointerX = pointerX
        activePointerY = pointerY
    }

    private fun launchExternalUri(uri: Uri) {
        // For geo: URIs (from Google Maps links), try carContext.startCarApp() first so the
        // navigation app opens on the car screen. Fall back to startActivity (phone).
        val scheme = uri.scheme?.lowercase()
        val intent = Intent(Intent.ACTION_VIEW, uri)
        if (scheme == "geo") {
            try {
                carContext.startCarApp(intent)
                return
            } catch (_: Exception) {}
        }
        // For https://maps.google.com links — convert to geo if possible so Maps opens
        if (scheme == "https" && (uri.host?.contains("maps.google") == true || uri.host?.contains("maps.app.goo.gl") == true)) {
            val query = uri.getQueryParameter("q") ?: uri.getQueryParameter("destination")
            if (query != null) {
                val geoUri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
                try { carContext.startCarApp(Intent(Intent.ACTION_VIEW, geoUri)); return } catch (_: Exception) {}
            }
        }
        // Generic fallback: open on the phone
        try {
            carContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    private fun drawFrame() {
        val container = activeSurface ?: return
        val wv = webView ?: return
        val surface = container.surface ?: return
        if (!surface.isValid) return
        // Sync pointer from companion (phone-side may have updated it)
        pointerX = activePointerX
        pointerY = activePointerY
        try {
            if (videoMode) {
                // lockHardwareCanvas() gives a GPU-backed canvas so hardware-composited
                // video frames (SurfaceTexture / MediaCodec) are properly captured.
                val canvas = surface.lockHardwareCanvas()
                wv.draw(canvas)
                drawCursorOverlay(canvas, wv)
                surface.unlockCanvasAndPost(canvas)
            } else {
                val canvas = surface.lockCanvas(null)
                wv.draw(canvas)
                drawCursorOverlay(canvas, wv)
                surface.unlockCanvasAndPost(canvas)
            }
        } catch (_: Exception) {}
    }

    private fun stopRendering() {
        webView?.let { releaseActiveScroll(it) }
        carPresentation?.dismiss()
        carPresentation = null
        rendering = false
        handler.removeCallbacks(renderRunnable)
        pendingScrollEnd?.let { handler.removeCallbacks(it) }
        pendingScrollEnd = null
        speechSynthesisBridge?.destroy()
        speechSynthesisBridge = null
        activeWebView = null
        webView?.destroy()
        webView = null
    }

    private fun tryPresentationMode(container: SurfaceContainer): Boolean {
        try {
            val dm = carContext.getSystemService(android.content.Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            val displays = dm.displays
            // Try to find the AA virtual display (any non-default display)
            val targetDisplay = displays.firstOrNull { it.displayId != android.view.Display.DEFAULT_DISPLAY } ?: return false

            val p = object : android.app.Presentation(carContext, targetDisplay) {
                override fun onCreate(savedInstanceState: android.os.Bundle?) {
                    super.onCreate(savedInstanceState)
                    
                    val layout = android.widget.FrameLayout(context).apply { 
                        setBackgroundColor(android.graphics.Color.BLACK) 
                    }

                    val wv = webView ?: return
                    (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                    layout.addView(wv, android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT, 
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    ))

                    // Floating Exit Button to ensure we don't get trapped if this covers the whole display
                    val exitBtn = android.widget.TextView(context).apply {
                        text = "  ✕  "
                        textSize = 28f
                        setTextColor(android.graphics.Color.WHITE)
                        setBackgroundColor(android.graphics.Color.parseColor("#99000000"))
                        setPadding(30, 30, 30, 30)
                        setOnClickListener { dismiss() }
                    }
                    val lp = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        gravity = android.view.Gravity.TOP or android.view.Gravity.END
                        topMargin = 50
                        rightMargin = 50
                    }
                    layout.addView(exitBtn, lp)

                    setContentView(layout)
                }
            }
            // Use Application Overlay window type. Android Auto supports this for the car display if we have SYSTEM_ALERT_WINDOW.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                p.window?.setType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
            p.setOnDismissListener {
                carPresentation = null
                this@WebViewCarScreen.screenManager.pop()
            }
            p.show()
            carPresentation = p
            return true
        } catch (_: Exception) {
            carPresentation = null
            return false
        }
    }

    override fun onGetTemplate(): Template {
        // Register (or re-register) the surface callback every time the template is requested
        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(surfaceCallback)
        } catch (e: Exception) {
            // Host may not support surfaces (e.g. older AA version) — continue without surface
        }

        val actionStripBuilder = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.menu_back))
                    .setOnClickListener { screenManager.pop() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.menu_reload))
                    .setOnClickListener { webView?.reload() }
                    .build()
            )

        return NavigationTemplate.Builder()
            .setActionStrip(actionStripBuilder.build())
            .build()
    }

    private fun dispatchTap(wv: WebView, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + 5L, MotionEvent.ACTION_UP, x, y, 0)
        wv.dispatchTouchEvent(down)
        wv.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun updatePointer(wv: WebView, distanceX: Float, distanceY: Float, multiplier: Float = aaCursorSpeed) {
        pointerX = (pointerX - (distanceX * multiplier)).coerceIn(0f, wv.width.toFloat())
        pointerY = (pointerY - (distanceY * multiplier)).coerceIn(0f, wv.height.toFloat())
        activePointerX = pointerX
        activePointerY = pointerY
    }

    private fun drawCursorOverlay(canvas: Canvas, wv: WebView) {
        if (!isCursorTrackpadMode()) return
        if (wv.width <= 0 || wv.height <= 0) return

        val accent = if (scrollActive) cursorDragPaint else cursorAccentPaint
        val radius = carContext.resources.displayMetrics.density * 11f
        val innerRadius = radius * 0.35f
        val cross = radius * 1.35f

        canvas.drawCircle(pointerX, pointerY, radius, accent)
        canvas.drawCircle(pointerX, pointerY, radius, cursorOuterPaint)
        canvas.drawLine(pointerX - cross, pointerY, pointerX + cross, pointerY, cursorCrossPaint)
        canvas.drawLine(pointerX, pointerY - cross, pointerX, pointerY + cross, cursorCrossPaint)
        canvas.drawCircle(pointerX, pointerY, innerRadius, cursorOuterPaint)

        if (scrollActive) {
            val text = carContext.getString(R.string.settings_aa_cursor_trackpad_hint)
            canvas.drawText(text, 18f, canvas.height - 22f, cursorTextPaint)
        }
    }

    private fun releaseActiveScroll(wv: WebView) {
        if (!scrollActive) return
        val up = MotionEvent.obtain(
            scrollDownTime,
            SystemClock.uptimeMillis(),
            MotionEvent.ACTION_UP,
            pointerX,
            pointerY,
            0
        )
        wv.dispatchTouchEvent(up)
        up.recycle()
        scrollActive = false
    }

    private fun drawDebugOverlay(canvas: Canvas) {
        if (!debugMode) return
        val w = canvas.width.toFloat()
        val density = carContext.resources.displayMetrics.density
        val lineH = density * 13f
        val pad = density * 6f

        // Header bar (always visible — tap to toggle)
        canvas.drawRect(0f, 0f, w, debugHeaderHeight, debugHeaderPaint)
        val headerLabel = if (debugOverlayExpanded) "▼  Debug Console  (tap to collapse)" else "▶  Debug Console  (tap to expand)"
        canvas.drawText(headerLabel, pad, debugHeaderHeight - pad, debugHeaderTextPaint)

        if (!debugOverlayExpanded) return

        // Expanded log area
        val snapshot: List<Pair<String, Int>>
        synchronized(debugLogs) { snapshot = debugLogs.toList() }
        if (snapshot.isEmpty()) return

        val maxVisible = ((canvas.height * 0.45f) / lineH).toInt().coerceAtLeast(3)
        val visible = if (snapshot.size > maxVisible) snapshot.subList(snapshot.size - maxVisible, snapshot.size) else snapshot
        val panelH = visible.size * lineH + pad * 2
        val top = debugHeaderHeight

        canvas.drawRect(0f, top, w, top + panelH, debugBgPaint)
        for ((i, entry) in visible.withIndex()) {
            debugLogPaint.color = entry.second
            val textY = top + pad + (i + 1) * lineH
            val text = if (entry.first.length > 120) entry.first.take(120) + "…" else entry.first
            canvas.drawText(text, pad, textY, debugLogPaint)
        }
    }

}

