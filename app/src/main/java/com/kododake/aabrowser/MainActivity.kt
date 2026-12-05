package com.kododake.aabrowser

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.kododake.aabrowser.analytics.UmamiTracker
import com.google.android.material.color.DynamicColors
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.addCallback
import androidx.core.app.ActivityCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.kododake.aabrowser.data.BrowserPreferences
import com.kododake.aabrowser.databinding.ActivityMainBinding
import com.kododake.aabrowser.model.Bookmark
import com.kododake.aabrowser.model.UaMode
import com.kododake.aabrowser.model.UserAgentProfile
import com.kododake.aabrowser.web.BrowserCallbacks
import com.kododake.aabrowser.web.configureWebView
import com.kododake.aabrowser.web.releaseCompletely
import com.kododake.aabrowser.web.applyUaMode
import com.kododake.aabrowser.web.updateDesktopMode
import com.kododake.aabrowser.web.updateUserAgentProfile
import com.google.android.material.button.MaterialButton
import com.google.android.material.textview.MaterialTextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.common.BitMatrix
import android.widget.RadioGroup
import com.kododake.aabrowser.settings.SettingsViews

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val isDebugBuild: Boolean by lazy {
        (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    // Bookmark export/import via SAF file picker
    private var pendingExportJson: String? = null
    private val exportBookmarksLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingExportJson ?: return@registerForActivityResult
        pendingExportJson = null
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
            Toast.makeText(this, getString(R.string.settings_export_success), Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.settings_export_error), Toast.LENGTH_SHORT).show()
        }
    }
    private val importBookmarksLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val jsonString = contentResolver.openInputStream(uri)
                ?.use { it.bufferedReader().readText() }
                ?: return@registerForActivityResult
            val (added, updated) = BrowserPreferences.importBookmarksFromJson(this, jsonString)
            refreshBookmarks()
            // Invalidate settings cache so it's rebuilt fresh next time
            binding.settingsContentContainer.removeAllViews()
            Toast.makeText(
                this,
                getString(R.string.settings_import_success, added, updated),
                Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.settings_import_error), Toast.LENGTH_SHORT).show()
        }
    }

    // Web file chooser (<input type="file">)
    private var pendingFileChooserCallback: android.webkit.ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        val cb = pendingFileChooserCallback ?: return@registerForActivityResult
        pendingFileChooserCallback = null
        cb.onReceiveValue(if (uris.isNullOrEmpty()) null else uris.toTypedArray())
    }
    private val handler = Handler(Looper.getMainLooper())
    private val autoHideMenuFab = Runnable {
        if (::binding.isInitialized) binding.menuFab.hide()
    }
    private val showMenuFabRunnable = Runnable {
        if (!::binding.isInitialized) return@Runnable
        if (isInFullscreen() || binding.menuOverlay.isVisible) return@Runnable
        binding.menuFab.show()
        handler.postDelayed(autoHideMenuFab, MENU_BUTTON_AUTO_HIDE_DELAY_MS)
    }

    private var webView: android.webkit.WebView? = null
    private var currentUrl: String = BrowserPreferences.defaultUrl()
    private var currentPageTitle: String = ""
    private var currentUserAgentProfile: UserAgentProfile = UserAgentProfile.ANDROID_CHROME
    private var browserCallbacks: BrowserCallbacks? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var isShowingCleartextDialog: Boolean = false
    private var isShowingMicrophoneDialog: Boolean = false
    private var latestReleaseUrl: String = "https://github.com/kododake/AABrowser/releases"
    private val umamiTracker: UmamiTracker by lazy { UmamiTracker(applicationContext) }
    private var pendingPermissionRequest: android.webkit.PermissionRequest? = null
    private var speechBridge: com.kododake.aabrowser.web.SpeechRecognitionBridge? = null
    private var speechSynthesisBridge: com.kododake.aabrowser.web.SpeechSynthesisBridge? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        umamiTracker.trackEvent("app_open")

        val disp = this.display
        val best = disp?.supportedModes?.maxWithOrNull(compareBy({ it.refreshRate }, { it.physicalWidth.toLong() * it.physicalHeight }))
        best?.let { mode ->
            val attrs = window.attributes
            attrs.preferredDisplayModeId = mode.modeId
            window.attributes = attrs
        }

        setupUi()
        setupBackPressHandling()
        ensureNotificationPermissionIfNeeded()
        checkForAppUpdate()
    }

    // ── Self-update check ────────────────────────────────────────────────────

    private fun checkForAppUpdate() {
        Thread {
            val info = UpdateManager.checkForUpdate(this)
            if (info == null) return@Thread
            if (UpdateManager.isVersionDismissed(this, info.remoteVersion)) return@Thread
            runOnUiThread { showUpdateDialog(info) }
        }.start()
    }

    private fun showUpdateDialog(info: UpdateManager.UpdateInfo) {
        val local = UpdateManager.installedVersion(this) ?: "?"
        com.google.android.material.dialog.MaterialAlertDialogBuilder(
            this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog
        )
            .setTitle(R.string.update_available_title)
            .setMessage(getString(R.string.update_available_message, info.remoteVersion, local))
            .setPositiveButton(R.string.update_download) { _, _ -> startUpdateDownload(info) }
            .setNegativeButton(R.string.update_later, null)
            .setNeutralButton(R.string.update_skip_version) { _, _ ->
                UpdateManager.dismissVersion(this, info.remoteVersion)
            }
            .show()
    }

    private fun startUpdateDownload(info: UpdateManager.UpdateInfo) {
        if (!UpdateManager.canInstallUnknownApps(this)) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setMessage(R.string.update_need_permission)
                .setPositiveButton(R.string.update_permission_button) { _, _ ->
                    UpdateManager.requestInstallPermission(this)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        val sizeMb = if (info.sizeBytes > 0) String.format("%.1f", info.sizeBytes / 1_048_576.0) else "?"
        Toast.makeText(this, getString(R.string.update_downloading, sizeMb), Toast.LENGTH_LONG).show()
        val id = UpdateManager.downloadAndInstall(this, info)
        if (id < 0) {
            Toast.makeText(this, R.string.update_check_error, Toast.LENGTH_LONG).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_MENU, false)) {
            binding.root.post { showMenuOverlay() }
            return
        }
        extractBrowsableUrl(intent)?.let { loadUrlFromIntent(it) }
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        refreshBookmarks()
        syncUserAgentProfile()
    }

    override fun onPause() {
        exitFullscreen()
        webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoHideMenuFab)
        handler.removeCallbacks(showMenuFabRunnable)
        exitFullscreen()
        speechBridge?.destroy()
        speechBridge = null
        speechSynthesisBridge?.destroy()
        speechSynthesisBridge = null
        binding.webView.releaseCompletely()
        webView = null
        super.onDestroy()
    }

    private fun resolveThemeColor(attrRes: Int): Int {
        val typedValue = TypedValue()
        theme.resolveAttribute(attrRes, typedValue, true)
        return typedValue.data
    }

    private fun ensureNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_CODE_POST_NOTIFICATIONS)
    }

    private fun grantableWebPermissionResources(request: android.webkit.PermissionRequest): Array<String> {
        val allowed = setOf(
            android.webkit.PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID,
            android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE,
            android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE
        )
        return request.resources.filter { it in allowed }.toTypedArray()
    }

    private fun protectedMediaResources(request: android.webkit.PermissionRequest): Array<String> {
        return request.resources
            .filter { it == android.webkit.PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
            .toTypedArray()
    }

    private fun denyAudioButAllowProtectedMediaIfPresent(request: android.webkit.PermissionRequest) {
        val protectedMedia = protectedMediaResources(request)
        if (protectedMedia.isNotEmpty()) {
            request.grant(protectedMedia)
        } else {
            request.deny()
        }
    }

    private fun continueWebPermissionRequest(request: android.webkit.PermissionRequest) {
        val needsAudio  = android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources
        val needsCamera = android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources
        val permissionsToRequest = buildList {
            if (needsAudio  && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (needsCamera && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)       != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.CAMERA)
        }
        if (permissionsToRequest.isEmpty()) {
            val grantable = grantableWebPermissionResources(request)
            if (grantable.isNotEmpty()) request.grant(grantable) else request.deny()
        } else {
            pendingPermissionRequest = request
            ActivityCompat.requestPermissions(this, permissionsToRequest.toTypedArray(), REQUEST_CODE_RECORD_AUDIO)
        }
    }

    private fun handleWebPermissionRequest(request: android.webkit.PermissionRequest) {
        val grantable = grantableWebPermissionResources(request)
        if (grantable.isEmpty()) {
            request.deny()
            return
        }

        val origin = runCatching { request.origin }.getOrNull()
        val host = origin?.host?.lowercase()
        val needsAudio  = android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE in grantable
        val needsCamera = android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE in grantable

        // If only protected media (DRM), or all OS permissions already granted, skip the dialog
        val audioOk  = !needsAudio  || BrowserPreferences.isHostAllowedMicrophone(this, host)
        val cameraOk = !needsCamera || ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (audioOk && cameraOk) {
            continueWebPermissionRequest(request)
            return
        }

        if (isFinishing || isDestroyed || isShowingMicrophoneDialog) {
            denyAudioButAllowProtectedMediaIfPresent(request)
            return
        }

        // Show the mic access dialog (covers both audio and/or camera — the site
        // asked for capture, we need the user to confirm before granting).
        showMicrophoneAccessDialog(
            origin = origin,
            onAllowOnce = { continueWebPermissionRequest(request) },
            onAllowHost = {
                host?.let { BrowserPreferences.addAllowedMicrophoneHost(this, it) }
                continueWebPermissionRequest(request)
            },
            onCancel = { denyAudioButAllowProtectedMediaIfPresent(request) }
        )
    }

    private fun requestSpeechRecognitionMicrophoneAccess(pageUrl: String?) {
        val pageUri = runCatching { pageUrl?.let(Uri::parse) }.getOrNull()
        val host = pageUri?.host?.lowercase()
        if (BrowserPreferences.isHostAllowedMicrophone(this, host)) {
            continueSpeechRecognitionMicrophoneAccess()
            return
        }

        if (isFinishing || isDestroyed || isShowingMicrophoneDialog) {
            speechBridge?.onPermissionResult(false)
            return
        }

        showMicrophoneAccessDialog(
            origin = pageUri,
            onAllowOnce = { continueSpeechRecognitionMicrophoneAccess() },
            onAllowHost = {
                host?.let { BrowserPreferences.addAllowedMicrophoneHost(this, it) }
                continueSpeechRecognitionMicrophoneAccess()
            },
            onCancel = { speechBridge?.onPermissionResult(false) }
        )
    }

    private fun continueSpeechRecognitionMicrophoneAccess() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            speechBridge?.onPermissionResult(true)
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_CODE_RECORD_AUDIO)
        }
    }

    private fun showMicrophoneAccessDialog(
        origin: Uri?,
        onAllowOnce: () -> Unit,
        onAllowHost: () -> Unit,
        onCancel: () -> Unit
    ) {
        val originLabel = origin?.host ?: origin?.toString() ?: getString(R.string.microphone_access_unknown_origin)
        showSitePermissionDialog(
            title = getString(R.string.microphone_access_title),
            message = getString(R.string.microphone_access_message),
            isMicrophoneDialog = true,
            hostLabel = getString(R.string.microphone_access_host_label),
            hostValue = originLabel,
            detailMessage = getString(R.string.microphone_access_detail),
            onAllowOnce = onAllowOnce,
            onAllowHost = if (origin?.host.isNullOrBlank()) null else onAllowHost,
            onCancel = onCancel
        )
    }

    private fun showSitePermissionDialog(
        title: String,
        message: String,
        isMicrophoneDialog: Boolean,
        hostLabel: String? = null,
        hostValue: String? = null,
        detailMessage: String? = null,
        onAllowOnce: () -> Unit,
        onAllowHost: (() -> Unit)?,
        onCancel: () -> Unit
    ) {
        val flagAccessor: () -> Boolean = { if (isMicrophoneDialog) isShowingMicrophoneDialog else isShowingCleartextDialog }
        val flagSetter: (Boolean) -> Unit = { showing ->
            if (isMicrophoneDialog) {
                isShowingMicrophoneDialog = showing
            } else {
                isShowingCleartextDialog = showing
            }
        }

        if (isFinishing || isDestroyed) {
            onCancel()
            return
        }
        if (flagAccessor()) return
        flagSetter(true)

        val view = layoutInflater.inflate(R.layout.dialog_cleartext_confirmation, null)
        val titleView = view.findViewById<android.widget.TextView>(R.id.cleartext_title)
        val messageView = view.findViewById<android.widget.TextView>(R.id.cleartext_message)
        val hostContainer = view.findViewById<android.view.View>(R.id.cleartext_host_container)
        val hostLabelView = view.findViewById<android.widget.TextView>(R.id.cleartext_host_label)
        val hostValueView = view.findViewById<android.widget.TextView>(R.id.cleartext_host_value)
        val detailView = view.findViewById<android.widget.TextView>(R.id.cleartext_detail)
        val cancelButton = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_cancel_dialog)
        val allowOnceButton = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_allow_once)
        val allowHostButton = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_allow_host)
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(
            this,
            com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog
        ).setView(view).create()

        titleView.text = title
        messageView.text = message
        if (!hostLabel.isNullOrBlank() && !hostValue.isNullOrBlank()) {
            hostContainer.visibility = View.VISIBLE
            hostLabelView.text = hostLabel
            hostValueView.text = hostValue
        } else {
            hostContainer.visibility = View.GONE
        }
        if (!detailMessage.isNullOrBlank()) {
            detailView.visibility = View.VISIBLE
            detailView.text = detailMessage
        } else {
            detailView.visibility = View.GONE
        }

        cancelButton.setOnClickListener {
            try { dialog.dismiss() } catch (_: Exception) {}
            onCancel()
        }
        allowOnceButton.setOnClickListener {
            try { dialog.dismiss() } catch (_: Exception) {}
            onAllowOnce()
        }
        if (onAllowHost != null) {
            allowHostButton.visibility = View.VISIBLE
            allowHostButton.setOnClickListener {
                try { dialog.dismiss() } catch (_: Exception) {}
                onAllowHost()
            }
        } else {
            allowHostButton.visibility = View.GONE
        }

        dialog.setOnDismissListener { flagSetter(false) }

        try {
            dialog.show()
            val width = (resources.displayMetrics.widthPixels * 0.9).toInt()
            dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        } catch (_: Exception) {
            flagSetter(false)
            onCancel()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_RECORD_AUDIO) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED

            val request = pendingPermissionRequest
            pendingPermissionRequest = null
            if (request != null) {
                if (granted) {
                    val grantable = grantableWebPermissionResources(request)
                    if (grantable.isNotEmpty()) request.grant(grantable) else request.deny()
                } else {
                    denyAudioButAllowProtectedMediaIfPresent(request)
                }
            }

            if (speechBridge?.hasPendingPermissionRequest() == true) {
                speechBridge?.onPermissionResult(granted)
            }
        }
    }

    private fun setupUi() {
        val intentUrl = extractBrowsableUrl(intent)
        val initialUrl = intentUrl ?: BrowserPreferences.resolveInitialUrl(this)
        currentUrl = initialUrl
        val desktopMode = BrowserPreferences.shouldUseDesktopMode(this)
        currentUserAgentProfile = BrowserPreferences.getUserAgentProfile(this)

        binding.menuFab.hide()

        browserCallbacks = BrowserCallbacks(
            onUrlChange = { url ->
                runOnUiThread {
                    currentUrl = url
                    if (binding.addressEdit.text?.toString() != url) {
                        binding.addressEdit.setText(url)
                        binding.addressEdit.setSelection(binding.addressEdit.text?.length ?: 0)
                    }
                    BrowserPreferences.persistUrl(this, url)
                    updateNavigationButtons()
                    updateConnectionSecurityIcon(url)
                }
            },
            onTitleChange = { title ->
                runOnUiThread {
                    val resolvedTitle = title.orEmpty()
                    currentPageTitle = resolvedTitle
                    binding.pageTitle.text = resolvedTitle
                }
            },
            onProgressChange = { progress ->
                runOnUiThread { updateProgress(progress) }
            },
            onShowDownloadPrompt = { uri ->
                runOnUiThread { handleDownload(uri) }
            },
            onShowFileChooser = { callback, params ->
                // Cancel any stale callback first
                pendingFileChooserCallback?.onReceiveValue(null)
                pendingFileChooserCallback = callback
                val mimeTypes = params.acceptTypes
                    ?.filter { it.isNotBlank() }
                    ?.joinToString(",")
                    ?.ifBlank { "*/*" } ?: "*/*"
                try {
                    fileChooserLauncher.launch(mimeTypes)
                    true
                } catch (_: Exception) {
                    pendingFileChooserCallback = null
                    callback.onReceiveValue(null)
                    false
                }
            },
            onCleartextNavigationRequested = { uri, allowOnce, allowhostPermanently, cancel ->
                runOnUiThread {
                    val host = uri.host ?: uri.toString()
                    showSitePermissionDialog(
                        title = getString(R.string.cleartext_connection_title),
                        message = getString(R.string.cleartext_connection_message, host),
                        isMicrophoneDialog = false,
                        onAllowOnce = allowOnce,
                        onAllowHost = allowhostPermanently,
                        onCancel = cancel
                    )
                }
            },
            onError = { _, description ->
                runOnUiThread {
                    if (isDebugBuild) {
                        val message = description ?: getString(R.string.error_generic_message)
                        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onEnterFullscreen = { view, callback ->
                runOnUiThread { enterFullscreen(view, callback) }
            },
            onExitFullscreen = {
                runOnUiThread { exitFullscreen(true) }
            },
            onPermissionRequest = { request ->
                runOnUiThread { handleWebPermissionRequest(request) }
            },
            onExternalUriRequest = { uri ->
                runOnUiThread { runCatching { openUriExternally(uri) } }
            }
        )

        webView = binding.webView
        webView?.let { view ->
            configureWebView(view, browserCallbacks ?: BrowserCallbacks(), desktopMode, currentUserAgentProfile)

            speechBridge = com.kododake.aabrowser.web.SpeechRecognitionBridge(view) { pageUrl ->
                requestSpeechRecognitionMicrophoneAccess(pageUrl)
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.addWebMessageListener(
                    view,
                    com.kododake.aabrowser.web.SpeechRecognitionBridge.BRIDGE_OBJECT_NAME,
                    setOf("*")
                ) { webView, message, sourceOrigin, isMainFrame, _ ->
                    speechBridge?.handleWebMessage(
                        message = message,
                        sourceOrigin = sourceOrigin,
                        isMainFrame = isMainFrame,
                        currentPageUrl = webView.url
                    )
                }
            }

            view.addJavascriptInterface(object {
                @android.webkit.JavascriptInterface
                fun openExternal(url: String) {
                    if (url.isNullOrBlank()) return
                    runOnUiThread { runCatching { openUriExternally(Uri.parse(url)) } }
                }
            }, "Android")

            speechSynthesisBridge = com.kododake.aabrowser.web.SpeechSynthesisBridge(view)
            view.addJavascriptInterface(
                speechSynthesisBridge!!,
                com.kododake.aabrowser.web.SpeechSynthesisBridge.BRIDGE_OBJECT_NAME
            )

            view.setOnTouchListener { _, _ ->
                showMenuButtonTemporarily()
                false
            }
            view.loadUrl(initialUrl)
        }

        updateConnectionSecurityIcon(initialUrl)

        if (intentUrl != null) {
            BrowserPreferences.persistUrl(this, initialUrl)
        }

        binding.desktopSwitch.isChecked = desktopMode
        binding.desktopSwitch.setOnCheckedChangeListener { _, isChecked ->
            BrowserPreferences.setDesktopMode(this, isChecked)
            webView?.updateDesktopMode(isChecked, currentUserAgentProfile)
        }

        binding.addressEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                navigateToAddress()
                true
            } else {
                false
            }
        }

        binding.addressEdit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val hasText = !s.isNullOrEmpty()
                if (hasText && binding.buttonClearAddress.visibility != View.VISIBLE) {
                    binding.buttonClearAddress.visibility = View.VISIBLE
                    binding.buttonClearAddress.alpha = 0f
                    binding.buttonClearAddress.animate().alpha(1f).setDuration(150).start()
                } else if (!hasText && binding.buttonClearAddress.visibility == View.VISIBLE) {
                    binding.buttonClearAddress.animate().alpha(0f).setDuration(100).withEndAction {
                        binding.buttonClearAddress.visibility = View.GONE
                    }.start()
                }
            }
        })

        binding.buttonClearAddress.setOnClickListener {
            binding.addressEdit.setText("")
            binding.addressEdit.requestFocus()
            showKeyboard(binding.addressEdit)
        }

        binding.buttonGo.setOnClickListener { navigateToAddress() }

        binding.buttonReload.setOnClickListener {
            webView?.reload()
            hideMenuOverlay()
        }

        binding.buttonBack.setOnClickListener {
            webView?.let { if (it.canGoBack()) it.goBack() }
            updateNavigationButtons()
        }

        binding.buttonForward.setOnClickListener {
            webView?.let { if (it.canGoForward()) it.goForward() }
            updateNavigationButtons()
        }

        val tonalIconColor = resolveThemeColor(com.google.android.material.R.attr.colorOnSecondaryContainer)
        val tonalColorStateList = android.content.res.ColorStateList.valueOf(tonalIconColor)
        val primaryColor = resolveThemeColor(androidx.appcompat.R.attr.colorPrimary)
        val primaryColorStateList = android.content.res.ColorStateList.valueOf(primaryColor)

        val navButtons = listOf(
            binding.buttonBack, binding.buttonReload, binding.buttonForward,
            binding.buttonBookmarks, binding.buttonSettings,
            binding.buttonLobby
        )

        navButtons.forEach { btn ->
            btn.isEnabled = true
            btn.isClickable = true
            btn.iconTint = tonalColorStateList
        }

        binding.buttonExternal.setOnClickListener { showQrCodeView() }
        binding.buttonBookmarks.setOnClickListener { showBookmarkManager() }
        binding.buttonBookmarkManagerBack.setOnClickListener { hideBookmarkManager() }
        binding.buttonBookmarkAdd.setOnClickListener { addBookmarkForCurrentPage() }
        binding.buttonBookmarkAddPlugin.setOnClickListener { showWebCarPluginPicker() }
        binding.buttonQrCodeBack.setOnClickListener { hideQrCodeView() }
        binding.buttonQrCopy.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("URL", currentUrl))
            Toast.makeText(this, "Copied URL", Toast.LENGTH_SHORT).show()
        }
        binding.buttonQrExternalBrowser.setOnClickListener {
            openUriExternally(Uri.parse(currentUrl))
            hideMenuOverlay()
        }
        binding.buttonLobby.setOnClickListener { goToLobby() }
        binding.buttonSettings.setOnClickListener { showSettingsView() }
        binding.buttonPermissions.setOnClickListener {
            hideMenuOverlay()
            PermissionGuideActivity.start(this)
        }
        // Manual "check for updates now" (bypasses the 24h throttle)
        binding.buttonCheckUpdates.setOnClickListener {
            hideMenuOverlay()
            Toast.makeText(this, getString(R.string.menu_checking_latest), Toast.LENGTH_SHORT).show()
            Thread {
                val info = UpdateManager.checkForUpdate(this, force = true)
                runOnUiThread {
                    if (info == null) {
                        val v = UpdateManager.installedVersion(this) ?: "?"
                        Toast.makeText(this, getString(R.string.update_up_to_date, v), Toast.LENGTH_LONG).show()
                    } else if (UpdateManager.isVersionDismissed(this, info.remoteVersion)) {
                        val v = UpdateManager.installedVersion(this) ?: "?"
                        Toast.makeText(this, getString(R.string.update_up_to_date, v), Toast.LENGTH_LONG).show()
                    } else {
                        showUpdateDialog(info)
                    }
                }
            }.start()
        }
        binding.buttonRemoteTrackpad.setOnClickListener {
            hideMenuOverlay()
            startActivity(Intent(this, RemoteInputActivity::class.java))
        }

        binding.menuFab.setOnClickListener { showMenuOverlay() }
        binding.buttonClose.setOnClickListener { hideMenuOverlay() }
        binding.menuOverlayScrim.setOnClickListener { hideMenuOverlay() }

        setupManualDragLogic()

        updateNavigationButtons()
        showMenuButtonTemporarily()
        refreshBookmarks()

        try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            binding.menuVersion.text = getString(R.string.installed_version_label, "v${pInfo.versionName}")
        } catch (_: Exception) {}

        // If launched from Lobby with EXTRA_OPEN_MENU, open the menu overlay after the
        // view has been laid out so the animation plays correctly.
        if (intent.getBooleanExtra(EXTRA_OPEN_MENU, false)) {
            binding.root.post { showMenuOverlay() }
        }
    }

    private fun setupManualDragLogic() {
        var startY = 0f
        var initialTranslationY = 0f
        val swipeThreshold = 250f

        binding.dragHandleArea.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    initialTranslationY = binding.menuCard.translationY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaY = event.rawY - startY
                    if (deltaY > 0) {
                        binding.menuCard.translationY = initialTranslationY + deltaY
                        val progress = (deltaY / binding.menuCard.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        binding.menuOverlayScrim.alpha = 1f - progress
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val totalDeltaY = event.rawY - startY
                    if (totalDeltaY > swipeThreshold) {
                        hideMenuOverlay()
                    } else {
                        binding.menuCard.animate()
                            .translationY(0f)
                            .setDuration(200)
                            .start()
                        binding.menuOverlayScrim.animate()
                            .alpha(1f)
                            .setDuration(200)
                            .start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setupBackPressHandling() {
        onBackPressedDispatcher.addCallback(this) {
            when {
                isInFullscreen() -> exitFullscreen()
                binding.checkLatestViewRoot.isVisible -> hideCheckLatestView()
                binding.qrCodeViewRoot.isVisible -> hideQrCodeView()
                binding.bookmarkManagerRoot.isVisible -> hideBookmarkManager()
                binding.settingsViewRoot.isVisible -> hideSettingsView()
                binding.menuOverlay.isVisible -> hideMenuOverlay()
                webView?.canGoBack() == true -> webView?.goBack()
                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
            updateNavigationButtons()
        }
    }

    private fun syncUserAgentProfile() {
        val latestProfile = BrowserPreferences.getUserAgentProfile(this)
        if (latestProfile == currentUserAgentProfile) return
        currentUserAgentProfile = latestProfile
        webView?.updateUserAgentProfile(latestProfile, BrowserPreferences.shouldUseDesktopMode(this))
    }

    private fun navigateToAddress() {
        val raw = binding.addressEdit.text?.toString().orEmpty()
        val navigable = BrowserPreferences.formatNavigableUrl(raw)
        if (navigable.isEmpty()) return
        val uri = runCatching { Uri.parse(navigable) }.getOrNull() ?: return
        if (uri.scheme?.lowercase() == "http") {
            val host = uri.host?.lowercase()
            if (!BrowserPreferences.isHostAllowedCleartext(this, host)) {
                val allowOnce = {
                    webView?.setTag(R.id.webview_allow_once_uri_tag, navigable)
                    webView?.post { webView?.loadUrl(navigable) }
                    kotlin.Unit
                }
                val allowHost = {
                    host?.let { BrowserPreferences.addAllowedCleartextHost(this, it) }
                    webView?.setTag(R.id.webview_allow_once_uri_tag, navigable)
                    webView?.post { webView?.loadUrl(navigable) }
                    kotlin.Unit
                }
                val cancel = { kotlin.Unit }
                browserCallbacks?.onCleartextNavigationRequested(uri, allowOnce, allowHost, cancel)
                hideMenuOverlay()
                return
            }
        }

        currentUrl = navigable
        BrowserPreferences.persistUrl(this, navigable)
        webView?.loadUrl(navigable)
        hideMenuOverlay()
    }

    private fun loadUrlFromIntent(rawUrl: String) {
        val navigable = BrowserPreferences.formatNavigableUrl(rawUrl.trim())
        if (navigable.isEmpty()) return
        val uri = runCatching { Uri.parse(navigable) }.getOrNull() ?: return
        if (uri.scheme?.lowercase() == "http") {
            val host = uri.host?.lowercase()
            if (!BrowserPreferences.isHostAllowedCleartext(this, host)) {
                val allowOnce = {
                    webView?.setTag(R.id.webview_allow_once_uri_tag, navigable)
                    webView?.post { webView?.loadUrl(navigable) }
                    kotlin.Unit
                }
                val allowHost = {
                    host?.let { BrowserPreferences.addAllowedCleartextHost(this, it) }
                    webView?.setTag(R.id.webview_allow_once_uri_tag, navigable)
                    webView?.post { webView?.loadUrl(navigable) }
                    kotlin.Unit
                }
                val cancel = {
                    webView?.stopLoading()
                    kotlin.Unit
                }
                browserCallbacks?.onCleartextNavigationRequested(uri, allowOnce, allowHost, cancel)
                binding.addressEdit.setText(navigable)
                hideMenuOverlay()
                return
            }
        }

        currentUrl = navigable
        BrowserPreferences.persistUrl(this, navigable)
        binding.addressEdit.setText(navigable)
        // Apply per-bookmark UA override if one is set for this URL
        val bmOverride = BrowserPreferences.getBookmarks(this).find { it.url == navigable }
        if (bmOverride != null && bmOverride.uaMode != UaMode.NULL_OVERRIDE) {
            webView?.applyUaMode(bmOverride.uaMode, currentUserAgentProfile,
                BrowserPreferences.shouldUseDesktopMode(this))
        }
        webView?.loadUrl(navigable)
        hideMenuOverlay()
    }

    private fun updateNavigationButtons() {
        binding.buttonBack.isEnabled = webView?.canGoBack() == true
        binding.buttonForward.isEnabled = webView?.canGoForward() == true
    }

    private fun updateConnectionSecurityIcon(url: String?) {
        val isSecure = try { url?.lowercase()?.startsWith("https://") == true } catch (_: Exception) { false }
        binding.addressSecureIcon.visibility = if (isSecure) View.VISIBLE else View.GONE
        binding.addressInsecureIcon.visibility = if (isSecure) View.GONE else View.VISIBLE
    }

    private fun updateProgress(progress: Int) {
        binding.progressIndicator.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
        if (progress in 1..99) binding.progressIndicator.setProgressCompat(progress, true)
    }

    private fun showMenuOverlay() {
        binding.menuOverlay.visibility = View.VISIBLE
        binding.menuCard.post {
            binding.menuCard.translationY = binding.menuCard.height.toFloat()
            binding.menuCard.animate()
                .translationY(0f)
                .setDuration(300)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
            binding.menuOverlayScrim.animate()
                .alpha(1f)
                .setDuration(300)
                .start()
        }
        handler.removeCallbacks(showMenuFabRunnable)
        binding.menuFab.hide()
        refreshBookmarks()
    }

    private fun hideMenuOverlay() {
        hideKeyboard(binding.addressEdit)
        binding.menuCard.animate()
            .translationY(binding.menuCard.height.toFloat())
            .setDuration(250)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                binding.menuOverlay.visibility = View.GONE
                hideBookmarkManager()
                hideCheckLatestView()
                hideQrCodeView()
                hideSettingsView()
                showMenuButtonTemporarily()
            }
            .start()
        binding.menuOverlayScrim.animate().alpha(0f).setDuration(200).start()
    }

    private fun showMenuButtonTemporarily() {
        handler.removeCallbacks(showMenuFabRunnable)
        handler.removeCallbacks(autoHideMenuFab)
        if (isInFullscreen() || binding.menuOverlay.isVisible) return
        handler.postDelayed(showMenuFabRunnable, MENU_BUTTON_SHOW_DELAY_MS)
    }

    private fun handleDownload(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            try {
                val fileName = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "download"
                val request = android.app.DownloadManager.Request(uri).apply {
                    setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, fileName)
                    addRequestHeader("Cookie", android.webkit.CookieManager.getInstance().getCookie(uri.toString()))
                }
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                dm.enqueue(request)
                Toast.makeText(this, getString(R.string.download_started), Toast.LENGTH_SHORT).show()
                return
            } catch (_: Exception) {}
        }
        // For blob:, data:, or fallback — open externally / share
        openUriExternally(uri)
    }

    private fun openUriExternally(uri: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(this, R.string.error_open_external, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        view.post { imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun extractBrowsableUrl(intent: Intent?): String? {
        if (intent == null) return null
        // Direct VIEW intent (http/https link)
        val data = intent.data
        if (data != null && data.scheme?.lowercase() in listOf("http", "https")) return data.toString()
        // SEND intent (shared from another app)
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                val matcher = android.util.Patterns.WEB_URL.matcher(text)
                while (matcher.find()) {
                    val candidate = matcher.group().trim()
                    val parsed = runCatching { android.net.Uri.parse(candidate) }.getOrNull() ?: continue
                    if (parsed.scheme?.lowercase() in listOf("http", "https")) return candidate
                }
            }
        }
        return null
    }

    private fun isInFullscreen(): Boolean = customView != null

    private fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) { callback.onCustomViewHidden(); return }
        (view.parent as? ViewGroup)?.removeView(view)
        customView = view
        customViewCallback = callback
        if (binding.menuOverlay.isVisible) hideMenuOverlay()
        binding.menuFab.hide()
        binding.webView.visibility = View.INVISIBLE
        binding.fullscreenContainer.apply {
            visibility = View.VISIBLE
            removeAllViews()
            addView(view, FrameLayout.LayoutParams(-1, -1))
            bringToFront()
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, binding.fullscreenContainer).hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun exitFullscreen(fromWebChrome: Boolean = false) {
        if (customView == null) return
        binding.fullscreenContainer.apply { removeAllViews(); visibility = View.GONE }
        binding.webView.visibility = View.VISIBLE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, binding.root).show(WindowInsetsCompat.Type.systemBars())
        val callback = customViewCallback
        customView = null
        customViewCallback = null
        if (!fromWebChrome) callback?.onCustomViewHidden()
        showMenuButtonTemporarily()
    }

    private fun addBookmarkForCurrentPage() {
        val url = currentUrl.trim()
        if (url.isEmpty()) return
        if (BrowserPreferences.getBookmarks(this).any { it.url == url }) {
            Toast.makeText(this, R.string.bookmark_exists, Toast.LENGTH_SHORT).show()
            return
        }
        val defaultLabel = try { java.net.URI(url).host?.removePrefix("www.") ?: "" } catch (_: Exception) { "" }
        showIconPickerDialog { icon ->
            showLabelInputDialog(defaultLabel) { label ->
                if (BrowserPreferences.addBookmark(this, url, icon, label)) {
                    Toast.makeText(this, R.string.bookmark_added, Toast.LENGTH_SHORT).show()
                    refreshBookmarks()
                } else {
                    Toast.makeText(this, R.string.bookmark_exists, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showIconPickerForBookmark(url: String) {
        showIconPickerDialog { icon ->
            BrowserPreferences.updateBookmarkIcon(this, url, icon)
            refreshBookmarks()
        }
    }

    private fun showLabelInputDialog(prefillLabel: String, onSave: (String) -> Unit) {
        val density = resources.displayMetrics.density
        val editText = android.widget.EditText(this).apply {
            setText(prefillLabel)
            hint = getString(R.string.bookmark_label_hint)
            selectAll()
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val wrapper = android.widget.FrameLayout(this).apply {
            val hPad = (20 * density).toInt()
            val vPad = (12 * density).toInt()
            setPadding(hPad, vPad, hPad, 0)
            addView(editText)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(
            this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog
        )
            .setTitle(getString(R.string.bookmark_label_dialog_title))
            .setView(wrapper)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onSave(editText.text?.toString().orEmpty().trim())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showLabelEditDialogForBookmark(url: String, currentLabel: String) {
        showLabelInputDialog(currentLabel) { newLabel ->
            BrowserPreferences.updateBookmarkLabel(this, url, newLabel)
            refreshBookmarks()
        }
    }

    private fun showIconPickerDialog(onIconSelected: (String) -> Unit) {
        val density = resources.displayMetrics.density
        var dialog: androidx.appcompat.app.AlertDialog? = null

        val grid = GridLayout(this).apply {
            columnCount = 6
            useDefaultMargins = false
            setPadding(
                (8 * density).toInt(), (8 * density).toInt(),
                (8 * density).toInt(), (8 * density).toInt()
            )
        }

        Bookmark.ICON_PALETTE.forEach { emoji ->
            grid.addView(
                MaterialButton(
                    ContextThemeWrapper(this, com.google.android.material.R.style.Widget_Material3_Button_TextButton),
                    null, 0
                ).apply {
                    text = emoji
                    textSize = 30f
                    minWidth = 0
                    minHeight = 0
                    setPadding(0, 0, 0, 0)
                    val size = (60 * density).toInt()
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = size
                        height = size
                        setMargins(
                            (4 * density).toInt(), (4 * density).toInt(),
                            (4 * density).toInt(), (4 * density).toInt()
                        )
                    }
                    setOnClickListener {
                        dialog?.dismiss()
                        onIconSelected(emoji)
                    }
                }
            )
        }

        val scrollView = ScrollView(this).apply { addView(grid) }

        dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(
            this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog
        )
            .setTitle(getString(R.string.bookmark_icon_picker_title))
            .setView(scrollView)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun removeBookmark(url: String) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(
            this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog
        )
            .setTitle(getString(R.string.bookmark_delete_confirm_title))
            .setMessage(getString(R.string.bookmark_delete_confirm_message))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.bookmark_delete) { _, _ ->
                if (BrowserPreferences.removeBookmark(this, url)) {
                    Toast.makeText(this, R.string.bookmark_removed, Toast.LENGTH_SHORT).show()
                    refreshBookmarks()
                }
            }
            .show()
    }

    private fun refreshBookmarks() {
        val container = binding.bookmarkManagerList
        val density = resources.displayMetrics.density
        container.removeAllViews()
        val bookmarks = BrowserPreferences.getBookmarks(this)
        if (bookmarks.isEmpty()) {
            container.addView(MaterialTextView(this).apply {
                text = getString(R.string.menu_bookmark_empty)
                setPadding((16 * density).toInt(), (24 * density).toInt(), (16 * density).toInt(), (24 * density).toInt())
                gravity = android.view.Gravity.CENTER
                setTextColor(resolveThemeColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            })
            return
        }
        bookmarks.forEachIndexed { index, bookmark ->
            val itemCard = com.google.android.material.card.MaterialCardView(this).apply {
                radius = 12 * density
                setCardBackgroundColor(resolveThemeColor(com.google.android.material.R.attr.colorSurfaceContainer))
                strokeWidth = (1 * density).toInt()
                strokeColor = resolveThemeColor(com.google.android.material.R.attr.colorOutlineVariant)
                setOnClickListener { loadUrlFromIntent(bookmark.url) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((12 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            }
            // Tappable emoji icon — tap to change
            val iconView = MaterialTextView(this).apply {
                text = bookmark.icon
                textSize = 28f
                gravity = android.view.Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener { showIconPickerForBookmark(bookmark.url) }
            }
            val textContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = (12 * density).toInt() }
            }
            val domain = try { java.net.URI(bookmark.url).host?.removePrefix("www.") ?: bookmark.url } catch (_: Exception) { bookmark.url }
            textContainer.addView(MaterialTextView(this).apply {
                text = bookmark.label.ifEmpty { domain }
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                isClickable = true
                isFocusable = true
                setOnClickListener { showLabelEditDialogForBookmark(bookmark.url, bookmark.label) }
            })
            textContainer.addView(MaterialTextView(this).apply {
                text = bookmark.url
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                alpha = 0.7f
            })
            // Up / Down reorder buttons
            val reorderCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = (4 * density).toInt() }
            }
            val btnSize = (36 * density).toInt()
            val upBtn = MaterialButton(ContextThemeWrapper(this, com.google.android.material.R.style.Widget_Material3_Button_IconButton)).apply {
                layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
                setIconResource(R.drawable.arrow_back_24px) // rotated via scaleX trick below
                iconPadding = 0
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                isEnabled = index > 0
                alpha = if (index > 0) 1f else 0.3f
                rotation = 90f   // arrow_back rotated 90° = up arrow
                setOnClickListener {
                    if (index > 0) {
                        BrowserPreferences.reorderBookmarks(this@MainActivity, bookmark.url, bookmarks[index - 1].url)
                        refreshBookmarks()
                    }
                }
            }
            val downBtn = MaterialButton(ContextThemeWrapper(this, com.google.android.material.R.style.Widget_Material3_Button_IconButton)).apply {
                layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
                setIconResource(R.drawable.arrow_forward_24px) // rotated via rotation
                iconPadding = 0
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                isEnabled = index < bookmarks.lastIndex
                alpha = if (index < bookmarks.lastIndex) 1f else 0.3f
                rotation = 90f   // arrow_forward rotated 90° = down arrow
                setOnClickListener {
                    if (index < bookmarks.lastIndex) {
                        BrowserPreferences.reorderBookmarks(this@MainActivity, bookmark.url, bookmarks[index + 1].url)
                        refreshBookmarks()
                    }
                }
            }
            reorderCol.addView(upBtn)
            reorderCol.addView(downBtn)
            // UA mode badge button — tap to pick per-bookmark user agent
            val uaModeBtn = MaterialButton(ContextThemeWrapper(this, com.google.android.material.R.style.Widget_Material3_Button_TextButton)).apply {
                val modeLabel = when (bookmark.uaMode) {
                    UaMode.NULL_OVERRIDE  -> "🌐"
                    UaMode.MOBILE_CHROME  -> "📱C"
                    UaMode.DESKTOP_CHROME -> "🖥C"
                    UaMode.MOBILE_SAFARI  -> "📱S"
                    UaMode.DESKTOP_SAFARI -> "🖥S"
                }
                text = modeLabel
                textSize = 10f
                minWidth = 0
                minimumWidth = 0
                setPadding((4 * density).toInt(), 0, (4 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(-2, (40 * density).toInt()).apply {
                    marginStart = (4 * density).toInt()
                }
                setOnClickListener { showUaModePickerForBookmark(bookmark.url, bookmark.uaMode) }
            }
            // Delete button
            val delBtn = MaterialButton(ContextThemeWrapper(this, com.google.android.material.R.style.Widget_Material3_Button_IconButton_Filled_Tonal)).apply {
                layoutParams = LinearLayout.LayoutParams((40 * density).toInt(), (40 * density).toInt()).apply {
                    marginStart = (4 * density).toInt()
                }
                setIconResource(R.drawable.bookmark_remove_24px)
                setIconTint(ColorStateList.valueOf(Color.WHITE))
                iconPadding = 0
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                setBackgroundColor(resolveThemeColor(android.R.attr.colorError))
                setOnClickListener { removeBookmark(bookmark.url) }
            }
            // Video mode toggle button — 📹 full opacity = HW render (captures video), dimmed = normal SW render
            val vidModeBtn = MaterialButton(ContextThemeWrapper(this, com.google.android.material.R.style.Widget_Material3_Button_TextButton)).apply {
                text = "📹"
                textSize = 14f
                minWidth = 0
                minimumWidth = 0
                alpha = if (bookmark.videoMode) 1f else 0.3f
                setPadding((4 * density).toInt(), 0, (4 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(-2, (40 * density).toInt()).apply {
                    marginStart = (4 * density).toInt()
                }
                setOnClickListener {
                    BrowserPreferences.updateBookmarkVideoMode(this@MainActivity, bookmark.url, !bookmark.videoMode)
                    refreshBookmarks()
                }
            }
            row.addView(iconView)
            row.addView(textContainer)
            row.addView(reorderCol)
            row.addView(uaModeBtn)
            row.addView(vidModeBtn)
            row.addView(delBtn)
            itemCard.addView(row)
            val params = LinearLayout.LayoutParams(-1, -2)
            params.setMargins(0, (8 * density).toInt(), 0, 0)
            container.addView(itemCard, params)
        }
    }

    private fun showBookmarkManager() {
        binding.menuScroll.visibility = View.GONE
        binding.bookmarkManagerRoot.visibility = View.VISIBLE
        refreshBookmarks()
    }

    private fun showUaModePickerForBookmark(url: String, current: UaMode) {
        val modes = UaMode.values()
        val labels = modes.map { it.label }.toTypedArray()
        val currentIndex = modes.indexOf(current)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bookmark_ua_mode_title)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                BrowserPreferences.updateBookmarkUaMode(this, url, modes[which])
                refreshBookmarks()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun hideBookmarkManager() {
        binding.bookmarkManagerRoot.visibility = View.GONE
        binding.menuScroll.visibility = View.VISIBLE
    }

    // ── WebCar plugins picker ────────────────────────────────────────────────
    // Fetches the dynamic plugin list from the WebCar plugins site and lets
    // the user add any plugin as a bookmark with one tap. New plugins dropped
    // into the server folder appear here automatically.

    private fun showWebCarPluginPicker() {
        val loading = Toast.makeText(this, getString(R.string.plugin_picker_loading), Toast.LENGTH_SHORT)
        loading.show()
        Thread {
            val result = fetchWebCarPlugins()
            runOnUiThread {
                loading.cancel()
                if (result == null) {
                    Toast.makeText(this, R.string.plugin_picker_error, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (result.isEmpty()) {
                    Toast.makeText(this, R.string.plugin_picker_error, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                showPluginDialog(result)
            }
        }.start()
    }

    /**
     * Fetches the plugin catalog. OFFICIAL source: the plugins.json committed in
     * the WebCar2 GitHub repo (raw.githubusercontent.com). The smi2000 endpoint
     * is only a fallback. Both serve the same JSON shape:
     * { "ok": true, "plugins": [ { "title", "icon", "url", ... }, ... ] }
     */
    private fun fetchWebCarPlugins(): List<Triple<String, String, String>>? {
        // 1) GitHub (official)
        fetchPluginListFrom(WEB_CAR_PLUGIN_LIST_URL_GITHUB)?.let { return it }
        // 2) Fallback: smi2000 dynamic index
        return fetchPluginListFrom(WEB_CAR_PLUGIN_LIST_URL_FALLBACK)
    }

    private fun fetchPluginListFrom(urlString: String): List<Triple<String, String, String>>? {
        return try {
            val url = java.net.URL(urlString)
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", "WebCar2")
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val obj = org.json.JSONObject(text)
            if (!obj.optBoolean("ok", false)) return null
            val arr = obj.getJSONArray("plugins")
            val out = ArrayList<Triple<String, String, String>>()
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                val title = p.optString("title", p.optString("file", "Plugin"))
                val icon = p.optString("icon", "🧩")
                val pluginUrl = p.optString("url", "")
                if (pluginUrl.isNotEmpty()) out.add(Triple(title, icon, pluginUrl))
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    private fun showPluginDialog(plugins: List<Triple<String, String, String>>) {
        val titles = plugins.map { it.first }.toTypedArray()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(
            this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog
        )
            .setTitle(R.string.plugin_picker_title)
            .setItems(titles) { dialog, which ->
                val (title, icon, url) = plugins[which]
                val added = BrowserPreferences.addBookmark(this, url, icon, title)
                Toast.makeText(
                    this,
                    if (added) getString(R.string.plugin_added, title) else getString(R.string.plugin_exists),
                    Toast.LENGTH_SHORT
                ).show()
                if (added) refreshBookmarks()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showQrCodeView() {
        val url = currentUrl.trim()
        if (url.isEmpty()) return
        binding.menuScroll.visibility = View.GONE
        binding.qrCodeViewRoot.visibility = View.VISIBLE
        generateQrCode(url)?.let {
            binding.qrCodeImage.setImageBitmap(it)
            binding.qrCodeUrl.text = url
        }
    }

    private fun hideQrCodeView() {
        binding.qrCodeViewRoot.visibility = View.GONE
        binding.menuScroll.visibility = View.VISIBLE
    }

    private fun goToLobby() {
        hideMenuOverlay()
        val intent = Intent(this, LobbyActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    private fun showSettingsView() {
        binding.menuScroll.visibility = View.GONE
        binding.settingsViewRoot.visibility = View.VISIBLE
        ensureSettingsContentPopulated()
    }

    private fun ensureSettingsContentPopulated() {
        if (binding.settingsContentContainer.childCount > 0) return
        try {
            val contentView = SettingsViews.createSettingsContent(
                this,
                includeDragHandle = false,
                onClose = { hideSettingsView() },
                onExportBookmarks = {
                    pendingExportJson = BrowserPreferences.exportBookmarksAsJson(this)
                    exportBookmarksLauncher.launch("webcar2_bookmarks.json")
                },
                onImportBookmarks = {
                    importBookmarksLauncher.launch(arrayOf("application/json", "text/plain"))
                }
            )
            binding.settingsContentContainer.addView(contentView)
        } catch (_: Exception) {}
    }

    private fun hideSettingsView() {
        binding.settingsViewRoot.visibility = View.GONE
        binding.menuScroll.visibility = View.VISIBLE
        binding.settingsContentContainer.removeAllViews()
    }

    private fun showCheckLatestView() {
        binding.menuScroll.visibility = View.GONE
        binding.checkLatestViewRoot.visibility = View.VISIBLE
        binding.checkLatestProgressIndicator.visibility = View.VISIBLE
        try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            binding.checkLatestInstalledVersion.text = getString(R.string.installed_version_label, "v${pInfo.versionName}")
        } catch (_: Exception) {
            binding.checkLatestInstalledVersion.text = "Installed: Unknown"
        }
        Thread {
            try {
                val conn = java.net.URL("https://api.github.com/repos/kododake/AABrowser/releases/latest").openConnection() as java.net.HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github.v3+json")
                if (conn.responseCode == 200) {
                    val json = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    latestReleaseUrl = json.getString("html_url")
                    val tag = json.getString("tag_name")
                    runOnUiThread {
                        binding.checkLatestProgressIndicator.visibility = View.GONE
                        binding.checkLatestLatestVersion.text = getString(R.string.latest_version_label, tag)
                    }
                }
            } catch (_: Exception) { runOnUiThread { binding.checkLatestProgressIndicator.visibility = View.GONE } }
        }.start()
    }

    private fun hideCheckLatestView() {
        binding.checkLatestViewRoot.visibility = View.GONE
        binding.menuScroll.visibility = View.VISIBLE
    }

    private fun generateQrCode(content: String): Bitmap? {
        return try {
            val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 512, 512)
            val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            for (x in 0 until 512) for (y in 0 until 512) bitmap.setPixel(x, y, if (bitMatrix[x, y]) Color.BLACK else Color.WHITE)
            bitmap
        } catch (_: Exception) { null }
    }

    companion object {
        private const val MENU_BUTTON_AUTO_HIDE_DELAY_MS = 3000L
        private const val MENU_BUTTON_SHOW_DELAY_MS = 500L
        private const val GITHUB_REPO_URL = "https://github.com/kododake/AABrowser"
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 1101
        private const val REQUEST_CODE_RECORD_AUDIO = 1102
        /** Official plugin catalog: plugins.json committed in the WebCar2 repo. */
        private const val WEB_CAR_PLUGIN_LIST_URL_GITHUB =
            "https://raw.githubusercontent.com/elricdog/WebCar2/main/plugins/plugins.json"
        /** Fallback: dynamic index served by the smi2000 plugins site. */
        private const val WEB_CAR_PLUGIN_LIST_URL_FALLBACK =
            "https://downloads.smi2000.net/intranet/webcar/plugins/index.php?api=list"
        /** Pass as boolean extra = true to open the menu overlay immediately after launch. */
        const val EXTRA_OPEN_MENU = "extra_open_menu"
    }
}