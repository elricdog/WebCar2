package com.kododake.aabrowser.web

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.kododake.aabrowser.BuildConfig
import com.kododake.aabrowser.R
import com.kododake.aabrowser.model.UserAgentProfile

data class BrowserCallbacks(
    val onUrlChange: (String) -> Unit = {},
    val onTitleChange: (String?) -> Unit = {},
    val onProgressChange: (Int) -> Unit = {},
    val onShowDownloadPrompt: (Uri) -> Unit = {},
    val onShowFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean = { cb, _ ->
        // Cancel the chooser — return true so the WebView doesn't try to handle it again
        cb.onReceiveValue(null)
        true
    },
    val onError: (Int, String?) -> Unit = { _, _ -> },
    val onCleartextNavigationRequested: (
        Uri,
        allowOnce: () -> Unit,
        allowHostPermanently: () -> Unit,
        cancel: () -> Unit
    ) -> Unit = { _, _, _, cancel -> cancel() },
    val onEnterFullscreen: (View, WebChromeClient.CustomViewCallback) -> Unit = { _, _ -> },
    val onExitFullscreen: () -> Unit = {},
    val onPermissionRequest: (PermissionRequest) -> Unit = { it.deny() },
    val onExternalUriRequest: (Uri) -> Unit = {}
)

fun configureWebView(
    webView: WebView,
    callbacks: BrowserCallbacks = BrowserCallbacks(),
    useDesktopMode: Boolean = false,
    userAgentProfile: UserAgentProfile = UserAgentProfile.ANDROID_CHROME
) {
    with(webView) {
        setBackgroundColor(Color.TRANSPARENT)

        isHorizontalScrollBarEnabled = false
        isVerticalScrollBarEnabled = true

        WebView.setWebContentsDebuggingEnabled(false)

        val originalUserAgent = settings.userAgentString
        setTag(R.id.webview_original_user_agent_tag, originalUserAgent)

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true

            setSupportMultipleWindows(true)

            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            allowContentAccess = true
            allowFileAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                offscreenPreRaster = true
            }
        }

        applyUserAgent(userAgentProfile, useDesktopMode)
        val scale = context.resources.displayMetrics.density * 100
        setInitialScale(scale.toInt())

        CookieManager.getInstance().also {
            it.setAcceptCookie(true)
            it.setAcceptThirdPartyCookies(this, true)
        }

        //setLayerType(View.LAYER_TYPE_HARDWARE, null)

        // SSL interstitial bridge — lets the error page call proceed() / cancel()
        val mainHandler = Handler(Looper.getMainLooper())
        val pendingSsl = arrayOfNulls<SslErrorHandler>(1)
        val pendingSslUrl = arrayOfNulls<String>(1)

        class SslDecisionBridge {
            @JavascriptInterface fun proceed() {
                mainHandler.post { pendingSsl[0]?.proceed(); pendingSsl[0] = null }
            }
            @JavascriptInterface fun cancel() {
                mainHandler.post { pendingSsl[0]?.cancel(); pendingSsl[0] = null }
            }
            @JavascriptInterface fun getFailedUrl(): String = pendingSslUrl[0] ?: ""
        }
        webView.addJavascriptInterface(SslDecisionBridge(), "SslDecision")

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (handleCleartextIfNeeded(view, uri, callbacks, onPageStart = false)) return true
                return handleUri(view, uri)
            }

            private fun handleUri(view: WebView, uri: Uri?): Boolean {
                uri ?: return false
                val scheme = uri.scheme?.lowercase()
                if (scheme == null || scheme in setOf("http", "https", "about", "file", "data", "javascript")) {
                    return false
                }
                // External scheme (geo:, intent://, market:, tel:…) — launch on the phone
                callbacks.onExternalUriRequest(uri)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                // If a new real page starts loading, discard any pending SSL decision
                if (url != null && !url.startsWith("file:///android_asset/")) {
                    pendingSsl[0]?.cancel()
                    pendingSsl[0] = null
                    pendingSslUrl[0] = null
                }
                val stringUrl = url ?: return
                val uri = Uri.parse(stringUrl)
                val scheme = uri.scheme?.lowercase()

                if (scheme == "http") {
                    val allowedOnce = getTag(R.id.webview_allow_once_uri_tag) as? String
                    if (allowedOnce == stringUrl) {
                        setTag(R.id.webview_allow_once_uri_tag, null)
                    } else if (handleCleartextIfNeeded(view, uri, callbacks, onPageStart = true)) {
                        return
                    }
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                view.evaluateJavascript(WebCar2Bridge.phoneJs(BuildConfig.VERSION_NAME), null)
                view.evaluateJavascript(SpeechRecognitionBridge.POLYFILL_JS, null)
                view.evaluateJavascript(SpeechSynthesisBridge.POLYFILL_JS, null)
                url?.let(callbacks.onUrlChange)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) {
                    val code = error.errorCode
                    val shouldShowErrorPage = when (code) {
                        WebViewClient.ERROR_HOST_LOOKUP,
                        WebViewClient.ERROR_CONNECT,
                        WebViewClient.ERROR_TIMEOUT,
                        WebViewClient.ERROR_UNKNOWN,
                        WebViewClient.ERROR_PROXY_AUTHENTICATION -> true
                        else -> false
                    }

                    if (shouldShowErrorPage) {
                        val failed = request.url?.toString().orEmpty()
                        val message = error.description?.toString().orEmpty()
                        val assetUrl = "file:///android_asset/error.html?failedUrl=${Uri.encode(failed)}&code=$code&message=${Uri.encode(message)}"
                        try {
                            view.loadUrl(assetUrl)
                        } catch (_: Exception) {
                            callbacks.onError(code, error.description?.toString())
                        }
                        return
                    }
                }
                callbacks.onError(error.errorCode, error.description?.toString())
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame) {
                    val code = errorResponse.statusCode
                    if (code in 400..599 && code != 429) {
                        val failed = request.url?.toString().orEmpty()
                        val message = errorResponse.reasonPhrase.orEmpty()
                        val assetUrl = "file:///android_asset/error.html?failedUrl=${Uri.encode(failed)}&code=$code&message=${Uri.encode(message)}"
                        try {
                            view.loadUrl(assetUrl)
                        } catch (_: Exception) {
                            callbacks.onError(code, message)
                        }
                        return
                    }
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                val primary = try { error.primaryError } catch (_: Exception) { -1 }
                val url = error.url ?: ""
                // Store handler so the error page can call SslDecision.proceed()
                pendingSsl[0]?.cancel()  // discard any previously pending handler
                pendingSsl[0] = handler
                pendingSslUrl[0] = url
                val message = "SSL error: $primary"
                val assetUrl = "file:///android_asset/error.html?failedUrl=${Uri.encode(url)}&sslError=$primary&message=${Uri.encode(message)}"
                try {
                    view.loadUrl(assetUrl)
                } catch (_: Exception) {
                    handler.cancel()
                    pendingSsl[0] = null
                    callbacks.onError(primary, message)
                }
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                callbacks.onProgressChange(newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                callbacks.onTitleChange(title)
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view != null && callback != null) {
                    callbacks.onEnterFullscreen(view, callback)
                } else {
                    super.onShowCustomView(view, callback)
                }
            }

            override fun onHideCustomView() {
                callbacks.onExitFullscreen()
                super.onHideCustomView()
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                return callbacks.onShowFileChooser(filePathCallback, fileChooserParams)
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return

                val allowed = setOf(
                    PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID,
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE,
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE
                )

                val grantable = request.resources.filter { it in allowed }.toTypedArray()

                if (grantable.isEmpty()) {
                    request.deny()
                    return
                }

                // Audio or video capture needs the callback to handle the OS permission dialog
                val needsDialog = PermissionRequest.RESOURCE_AUDIO_CAPTURE in grantable ||
                                  PermissionRequest.RESOURCE_VIDEO_CAPTURE in grantable
                if (needsDialog) {
                    callbacks.onPermissionRequest(request)
                } else {
                    this@with.post { request.grant(grantable) }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                // Android OS permission is already granted to the app; delegate to the page.
                callback.invoke(origin, true, false)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                if (view == null || resultMsg == null) return false
                // Use a temporary WebView to capture the URL the page wants to open,
                // then hand it off as an external URI (e.g. maps, tel, or plain https).
                val tempView = WebView(view.context)
                tempView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        val uri = request.url
                        callbacks.onExternalUriRequest(uri)
                        return true
                    }
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = tempView
                resultMsg.sendToTarget()
                return true
            }
        }

        setDownloadListener(DownloadListener { url, _, _, _, _ ->
            val uri = url?.takeIf { it.isNotBlank() }?.toUri() ?: return@DownloadListener
            callbacks.onShowDownloadPrompt(uri)
        })
    }
}

private fun handleCleartextIfNeeded(view: WebView, uri: Uri?, callbacks: BrowserCallbacks, onPageStart: Boolean = false): Boolean {
    uri ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme != "http") return false

    val allowedOnce = view.getTag(R.id.webview_allow_once_uri_tag) as? String
    if (allowedOnce == uri.toString()) {
        view.setTag(R.id.webview_allow_once_uri_tag, null)
        return false
    }

    val host = uri.host?.lowercase()
    if (com.kododake.aabrowser.data.BrowserPreferences.isHostAllowedCleartext(view.context, host)) return false
    if (onPageStart) view.stopLoading()
    val allowOnce = {
        view.setTag(R.id.webview_allow_once_uri_tag, uri.toString())
        view.post { view.loadUrl(uri.toString()) }
        kotlin.Unit
    }
    val allowHost = {
        view.context?.let { ctx ->
            val hostToStore = uri.host?.lowercase()
            if (hostToStore != null) com.kododake.aabrowser.data.BrowserPreferences.addAllowedCleartextHost(ctx, hostToStore)
        }
        view.setTag(R.id.webview_allow_once_uri_tag, uri.toString())
        view.post { view.loadUrl(uri.toString()) }
        kotlin.Unit
    }
    val cancel = {
        if (onPageStart) view.stopLoading()
        kotlin.Unit
    }
    callbacks.onCleartextNavigationRequested(uri, allowOnce, allowHost, cancel)
    return true
}

fun WebView.updateDesktopMode(enable: Boolean, profile: UserAgentProfile) {
    applyUserAgent(profile, enable)
    reload()
}

fun WebView.updateUserAgentProfile(profile: UserAgentProfile, desktop: Boolean) {
    applyUserAgent(profile, desktop)
    reload()
}

/**
 * Apply a per-bookmark [UaMode] override **without** reloading.
 * Pass [UaMode.NULL_OVERRIDE] to restore the global [profile]/[desktop] combo.
 */
fun WebView.applyUaMode(
    mode: com.kododake.aabrowser.model.UaMode,
    fallbackProfile: UserAgentProfile,
    fallbackDesktop: Boolean
) {
    when (mode) {
        com.kododake.aabrowser.model.UaMode.NULL_OVERRIDE  -> applyUserAgent(fallbackProfile, fallbackDesktop)
        com.kododake.aabrowser.model.UaMode.MOBILE_CHROME  -> applyUserAgent(UserAgentProfile.ANDROID_CHROME, false)
        com.kododake.aabrowser.model.UaMode.DESKTOP_CHROME -> applyUserAgent(UserAgentProfile.ANDROID_CHROME, true)
        com.kododake.aabrowser.model.UaMode.MOBILE_SAFARI  -> applyUserAgent(UserAgentProfile.SAFARI, false)
        com.kododake.aabrowser.model.UaMode.DESKTOP_SAFARI -> applyUserAgent(UserAgentProfile.SAFARI, true)
    }
}

fun WebView.releaseCompletely() {
    stopLoading()
    webChromeClient = WebChromeClient()
    webViewClient = WebViewClient()
    destroy()
}

private fun WebView.applyUserAgent(profile: UserAgentProfile, desktop: Boolean) {
    setTag(R.id.webview_user_agent_profile_tag, profile.storageKey)
    settings.userAgentString = buildUserAgent(profile, desktop)
    settings.useWideViewPort = desktop
    settings.loadWithOverviewMode = desktop
    updateDesktopHintsScript(desktop)
}

/** Tag key for the ScriptHandler returned by addDocumentStartJavaScript. */
private val TAG_DESKTOP_SCRIPT = R.id.webview_original_user_agent_tag + 1000

/**
 * Registers (or removes) the desktop UA-Hints spoofing script via
 * [WebViewCompat.addDocumentStartJavaScript].  This API injects JS *before* any
 * page script runs — unlike evaluateJavascript it is guaranteed to run first,
 * which is required for WhatsApp Web and similar sites that check
 * navigator.userAgentData.mobile / navigator.platform during early boot.
 */
@Suppress("DEPRECATION")
private fun WebView.updateDesktopHintsScript(desktop: Boolean) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
    // Remove the previously registered script (if any)
    (getTag(TAG_DESKTOP_SCRIPT) as? androidx.webkit.ScriptHandler)?.remove()
    setTag(TAG_DESKTOP_SCRIPT, null)
    if (desktop) {
        val handler = WebViewCompat.addDocumentStartJavaScript(
            this, DESKTOP_UA_HINTS_JS, setOf("*")
        )
        setTag(TAG_DESKTOP_SCRIPT, handler)
    }
}

private fun buildUserAgent(profile: UserAgentProfile, desktop: Boolean): String {
    return when (profile) {
        UserAgentProfile.ANDROID_CHROME -> if (desktop) WINDOWS_CHROME_UA else MOBILE_CHROME_UA
        UserAgentProfile.SAFARI -> if (desktop) SAFARI_MAC_UA else SAFARI_IOS_UA
    }
}

/** Injected at page-start in desktop UA mode. Overrides UA Client Hints so sites that
 *  inspect navigator.userAgentData / navigator.platform see a real Windows Chrome desktop,
 *  not the Android WebView they are actually running in. */
private const val DESKTOP_UA_HINTS_JS = """(function(){
    try {
        var v='144',brands=[{brand:'Not_A Brand',version:'8'},{brand:'Chromium',version:v},{brand:'Google Chrome',version:v}];
        Object.defineProperty(navigator,'userAgentData',{
            value:{brands:brands,mobile:false,platform:'Windows',
                getHighEntropyValues:async function(h){return{architecture:'x86',bitness:'64',brands:brands,fullVersionList:[{brand:'Not_A Brand',version:'8.0.0.0'},{brand:'Chromium',version:'144.0.0.0'},{brand:'Google Chrome',version:'144.0.0.0'}],mobile:false,model:'',platform:'Windows',platformVersion:'15.0.0',uaFullVersion:'144.0.0.0',wow64:false};},
                toJSON:function(){return{brands:this.brands,mobile:this.mobile,platform:this.platform};}},
            configurable:true,writable:false});
        Object.defineProperty(navigator,'platform',{value:'Win32',configurable:true,writable:false});
    }catch(e){}
    try{if(!window.chrome)window.chrome={};if(!window.chrome.runtime)window.chrome.runtime={};}catch(e){}
})();"""

private const val CHROME_VERSION = "144.0.0.0"
private const val MOBILE_CHROME_UA = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${CHROME_VERSION} Mobile Safari/537.36"
private const val WINDOWS_CHROME_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${CHROME_VERSION} Safari/537.36"
private const val SAFARI_MAC_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0_0) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
private const val SAFARI_IOS_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"