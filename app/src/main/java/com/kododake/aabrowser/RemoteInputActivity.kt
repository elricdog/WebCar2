package com.kododake.aabrowser

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.DynamicColors

class RemoteInputActivity : AppCompatActivity() {

    private enum class Mode { TRACKPAD, KEYBOARD }

    private var currentMode = Mode.TRACKPAD

    // trackpad state
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false
    private var dragStartTimeMs = 0L
    private var totalMovement = 0f

    // Car WebView dimensions
    private var carWidth = 0
    private var carHeight = 0

    // Remote pointer position (mirrored from WebViewCarScreen)
    private var remoteX = 0f
    private var remoteY = 0f

    // Views
    private lateinit var trackpadView: View
    private lateinit var keyboardContainer: FrameLayout
    private lateinit var hiddenInput: EditText
    private lateinit var statusText: TextView
    private lateinit var btnTrackpad: MaterialButton
    private lateinit var btnKeyboard: MaterialButton

    // Periodic sync for bidirectional cursor
    private val handler = Handler(Looper.getMainLooper())
    private val cursorSyncRunnable = object : Runnable {
        override fun run() {
            if (currentMode == Mode.TRACKPAD && WebViewCarScreen.isCarScreenActive()) {
                val newX = WebViewCarScreen.activePointerX
                val newY = WebViewCarScreen.activePointerY
                if (newX != remoteX || newY != remoteY) {
                    remoteX = newX
                    remoteY = newY
                    trackpadView.invalidate()
                }
            }
            handler.postDelayed(this, 50L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        buildUi()
        syncCarState()
        switchMode(Mode.TRACKPAD)
        handler.post(cursorSyncRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacks(cursorSyncRunnable)
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun resolveColor(attrRes: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attrRes, tv, true)
        return tv.data
    }

    // -----------------------------------------------------------------------
    //  UI construction
    // -----------------------------------------------------------------------

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        }

        // Top toolbar (trackpad / keyboard / exit)
        val toolbar = buildToolbar()
        root.addView(toolbar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Status bar
        statusText = TextView(this).apply {
            text = getString(R.string.remote_status_disconnected)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall)
        }
        root.addView(statusText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Main content area
        val contentFrame = FrameLayout(this)
        trackpadView = TrackpadSurface(this)
        contentFrame.addView(trackpadView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        keyboardContainer = buildKeyboardView()
        keyboardContainer.visibility = View.GONE
        contentFrame.addView(keyboardContainer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        root.addView(contentFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
    }

    private fun buildKeyboardView(): FrameLayout {
        val frame = FrameLayout(this).apply {
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurfaceContainerLow))
        }

        // Hidden EditText that captures keyboard input
        hiddenInput = EditText(this).apply {
            // Make the EditText invisible but focusable
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(Color.TRANSPARENT)
            setCursorVisible(false)
            isSingleLine = false
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        // Send each character as it's typed
        hiddenInput.addTextChangedListener(object : TextWatcher {
            private var before = ""
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                before = s?.toString() ?: ""
            }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val current = s?.toString() ?: ""
                if (!WebViewCarScreen.isCarScreenActive()) return
                if (current.length > before.length) {
                    // New text added
                    val added = current.substring(before.length)
                    WebViewCarScreen.dispatchRemoteText(added)
                }
                // Don't clear — let the user see accumulated text, but we send diffs
            }
        })
        // Handle backspace & enter via key events
        hiddenInput.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            if (!WebViewCarScreen.isCarScreenActive()) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DEL -> {
                    WebViewCarScreen.dispatchRemoteBackspace()
                    true
                }
                KeyEvent.KEYCODE_ENTER -> {
                    WebViewCarScreen.dispatchRemoteEnter()
                    true
                }
                else -> false
            }
        }

        frame.addView(hiddenInput, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            // Tiny so it's invisible but still captures keyboard
            gravity = Gravity.TOP
        })

        // Visual hint label
        val label = TextView(this).apply {
            text = getString(R.string.remote_keyboard_hint)
            gravity = Gravity.CENTER
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        }
        frame.addView(label, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        })

        return frame
    }

    private fun buildToolbar(): LinearLayout {
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurfaceContainer))
            elevation = dp(4).toFloat()
        }

        btnTrackpad = MaterialButton(this).apply {
            text = getString(R.string.remote_mode_trackpad)
            setIconResource(R.drawable.touch_app_24px)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            setOnClickListener { switchMode(Mode.TRACKPAD) }
        }
        toolbar.addView(btnTrackpad, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4)
        })

        btnKeyboard = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.remote_mode_keyboard)
            setIconResource(R.drawable.keyboard_24px)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            setOnClickListener { switchMode(Mode.KEYBOARD) }
        }
        toolbar.addView(btnKeyboard, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4)
        })

        val exitBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.remote_exit)
            setIconResource(R.drawable.ic_close)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            setOnClickListener { finish() }
        }
        toolbar.addView(exitBtn, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        return toolbar
    }

    // -----------------------------------------------------------------------
    //  Mode switching
    // -----------------------------------------------------------------------

    private fun switchMode(mode: Mode) {
        currentMode = mode
        when (mode) {
            Mode.TRACKPAD -> {
                trackpadView.visibility = View.VISIBLE
                keyboardContainer.visibility = View.GONE
                hideKeyboard()
                btnTrackpad.setStyle(filled = true)
                btnKeyboard.setStyle(filled = false)
            }
            Mode.KEYBOARD -> {
                trackpadView.visibility = View.GONE
                keyboardContainer.visibility = View.VISIBLE
                hiddenInput.setText("")
                hiddenInput.requestFocus()
                hiddenInput.post {
                    showKeyboard(hiddenInput)
                }
                btnTrackpad.setStyle(filled = false)
                btnKeyboard.setStyle(filled = true)
            }
        }
    }

    private fun MaterialButton.setStyle(filled: Boolean) {
        val primary = resolveColor(androidx.appcompat.R.attr.colorPrimary)
        val onPrimary = resolveColor(com.google.android.material.R.attr.colorOnPrimary)
        val surface = resolveColor(com.google.android.material.R.attr.colorSurface)
        val onSurface = resolveColor(com.google.android.material.R.attr.colorOnSurface)
        if (filled) {
            backgroundTintList = ColorStateList.valueOf(primary)
            setTextColor(onPrimary)
            iconTint = ColorStateList.valueOf(onPrimary)
        } else {
            backgroundTintList = ColorStateList.valueOf(surface)
            setTextColor(onSurface)
            iconTint = ColorStateList.valueOf(onSurface)
            strokeColor = ColorStateList.valueOf(resolveColor(com.google.android.material.R.attr.colorOutline))
            strokeWidth = dp(1)
        }
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        currentFocus?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    // -----------------------------------------------------------------------
    //  Car state sync
    // -----------------------------------------------------------------------

    private fun syncCarState() {
        if (WebViewCarScreen.isCarScreenActive()) {
            val wv = WebViewCarScreen.activeWebView!!
            carWidth = wv.width
            carHeight = wv.height
            remoteX = WebViewCarScreen.activePointerX
            remoteY = WebViewCarScreen.activePointerY
            statusText.text = getString(R.string.remote_status_connected, carWidth, carHeight)
            statusText.setTextColor(resolveColor(androidx.appcompat.R.attr.colorPrimary))
        } else {
            statusText.text = getString(R.string.remote_status_disconnected)
            statusText.setTextColor(Color.parseColor("#FF5252"))
        }
    }

    // -----------------------------------------------------------------------
    //  Trackpad touch handling
    // -----------------------------------------------------------------------

    private fun handleTrackpadTouch(event: MotionEvent): Boolean {
        if (!WebViewCarScreen.isCarScreenActive()) {
            if (event.action == MotionEvent.ACTION_DOWN) {
                syncCarState()
                Toast.makeText(this, getString(R.string.remote_not_connected), Toast.LENGTH_SHORT).show()
            }
            return true
        }
        syncCarState()

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                isDragging = false
                dragStartTimeMs = System.currentTimeMillis()
                totalMovement = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                totalMovement += Math.abs(dx) + Math.abs(dy)

                val scaleX = if (trackpadView.width > 0) carWidth.toFloat() / trackpadView.width else 1f
                val scaleY = if (trackpadView.height > 0) carHeight.toFloat() / trackpadView.height else 1f
                val carDx = dx * scaleX
                val carDy = dy * scaleY

                val prevX = remoteX
                val prevY = remoteY
                val maxX = carWidth.toFloat()
                val maxY = carHeight.toFloat()
                remoteX = (remoteX + carDx).coerceIn(0f, maxX)
                remoteY = (remoteY + carDy).coerceIn(0f, maxY)

                if (!isDragging && totalMovement > dp(10)) {
                    isDragging = true
                    WebViewCarScreen.dispatchRemoteDragStart(remoteX, remoteY)
                } else if (isDragging) {
                    // Edge-wrap: if the cursor hit a screen edge during a drag,
                    // end the drag, warp to opposite edge, and restart so
                    // scrolling can continue indefinitely.
                    val hitEdge = (remoteX <= 0f && prevX > 0f) ||
                                  (remoteX >= maxX && prevX < maxX) ||
                                  (remoteY <= 0f && prevY > 0f) ||
                                  (remoteY >= maxY && prevY < maxY)
                    if (hitEdge) {
                        WebViewCarScreen.dispatchRemoteDragEnd(remoteX, remoteY)
                        if (remoteY <= 0f) remoteY = maxY - 1f
                        else if (remoteY >= maxY) remoteY = 1f
                        if (remoteX <= 0f) remoteX = maxX - 1f
                        else if (remoteX >= maxX) remoteX = 1f
                        WebViewCarScreen.dispatchRemoteDragStart(remoteX, remoteY)
                    } else {
                        WebViewCarScreen.dispatchRemoteDragMove(remoteX, remoteY)
                    }
                }

                lastTouchX = event.x
                lastTouchY = event.y

                // Sync pointer bidirectionally
                WebViewCarScreen.activePointerX = remoteX
                WebViewCarScreen.activePointerY = remoteY
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val elapsed = System.currentTimeMillis() - dragStartTimeMs
                if (isDragging) {
                    WebViewCarScreen.dispatchRemoteDragEnd(remoteX, remoteY)
                } else if (elapsed < 300 && totalMovement < dp(10)) {
                    // Move cursor to the tapped position on the car screen
                    val scaleX = if (trackpadView.width > 0) carWidth.toFloat() / trackpadView.width else 1f
                    val scaleY = if (trackpadView.height > 0) carHeight.toFloat() / trackpadView.height else 1f
                    remoteX = (event.x * scaleX).coerceIn(0f, carWidth.toFloat())
                    remoteY = (event.y * scaleY).coerceIn(0f, carHeight.toFloat())
                    WebViewCarScreen.activePointerX = remoteX
                    WebViewCarScreen.activePointerY = remoteY
                    WebViewCarScreen.dispatchRemoteTap(remoteX, remoteY)
                }
                isDragging = false
            }
        }
        trackpadView.invalidate()
        return true
    }

    // -----------------------------------------------------------------------
    //  Custom trackpad surface view
    // -----------------------------------------------------------------------

    private inner class TrackpadSurface(context: Context) : View(context) {

        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#20808080")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2ED3FF")
            style = Paint.Style.FILL
        }
        private val cursorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f * resources.displayMetrics.density
        }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * resources.displayMetrics.density
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 14f * resources.displayMetrics.density
            textAlign = Paint.Align.CENTER
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            return handleTrackpadTouch(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()

            // Grid
            val gridStep = dp(40).toFloat()
            var x = gridStep
            while (x < w) { canvas.drawLine(x, 0f, x, h, gridPaint); x += gridStep }
            var y = gridStep
            while (y < h) { canvas.drawLine(0f, y, w, y, gridPaint); y += gridStep }

            // Cursor position mapped to phone coordinates
            if (carWidth > 0 && carHeight > 0) {
                val phoneX = remoteX / carWidth * w
                val phoneY = remoteY / carHeight * h
                val r = dp(14).toFloat()
                val cross = r * 1.4f

                canvas.drawCircle(phoneX, phoneY, r, cursorPaint)
                canvas.drawCircle(phoneX, phoneY, r, cursorStrokePaint)
                canvas.drawLine(phoneX - cross, phoneY, phoneX + cross, phoneY, crossPaint)
                canvas.drawLine(phoneX, phoneY - cross, phoneX, phoneY + cross, crossPaint)
            }

            if (!WebViewCarScreen.isCarScreenActive()) {
                labelPaint.color = resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
                canvas.drawText(
                    getString(R.string.remote_not_connected),
                    w / 2f, h / 2f, labelPaint)
            }
        }
    }
}
