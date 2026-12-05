package com.kododake.aabrowser

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.textview.MaterialTextView
import com.kododake.aabrowser.data.BrowserPreferences
import com.kododake.aabrowser.model.Bookmark

class LobbyActivity : AppCompatActivity() {

    private lateinit var gridContainer: GridLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        buildUi()
        maybeShowFirstRunPermissionDialog()
    }

    override fun onResume() {
        super.onResume()
        if (::gridContainer.isInitialized) refreshGrid()
        updatePermBadge()
    }

    // ── First-run permission guide ───────────────────────────────────────────

    companion object {
        private const val PERM_GUIDE_SHOWN_KEY = "perm_guide_shown"
    }

    private fun missingCriticalPermissions(): Int {
        var missing = 0
        val granted = android.content.pm.PackageManager.PERMISSION_GRANTED
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != granted) missing++
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != granted) missing++
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != granted) missing++
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != granted) missing++
        return missing
    }

    private fun maybeShowFirstRunPermissionDialog() {
        val shownBefore = BrowserPreferences.getBool(this, PERM_GUIDE_SHOWN_KEY, false)
        if (shownBefore) return
        if (missingCriticalPermissions() == 0) {
            // Everything already granted — mark as seen and stay quiet
            BrowserPreferences.setBool(this, PERM_GUIDE_SHOWN_KEY, true)
            return
        }
        BrowserPreferences.setBool(this, PERM_GUIDE_SHOWN_KEY, true)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.perm_first_run_title)
            .setMessage(R.string.perm_first_run_message)
            .setPositiveButton(R.string.perm_first_run_open) { _, _ ->
                PermissionGuideActivity.start(this)
            }
            .setNegativeButton(R.string.perm_first_run_skip, null)
            .show()
    }

    // 🔐 badge button shown in the header row; hidden when all good
    private var permBadge: MaterialButton? = null

    private fun updatePermBadge() {
        val badge = permBadge ?: return
        val missing = missingCriticalPermissions()
        if (missing == 0) {
            badge.visibility = View.GONE
        } else {
            badge.visibility = View.VISIBLE
            badge.text = "🔐$missing"
        }
    }

    // ── UI construction ──────────────────────────────────────────────────────

    private fun buildUi() {
        val d = resources.displayMetrics.density

        val root = FrameLayout(this).apply {
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        }

        // Scrollable content area
        val contentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
        }

        // Title
        contentLayout.addView(MaterialTextView(this).apply {
            text = "WebCar2"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineLarge)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = (4 * d).toInt()
            }
        })

        // Subtitle
        contentLayout.addView(MaterialTextView(this).apply {
            text = getString(R.string.lobby_select_bookmark)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = (12 * d).toInt()
            }
        })

        // Button row: "Open Browser" + "☰ Menu" side by side
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = (4 * d).toInt()
            }
        }
        btnRow.addView(MaterialButton(this).apply {
            text = getString(R.string.lobby_open_browser)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = (4 * d).toInt()
            }
            setOnClickListener {
                startActivity(Intent(this@LobbyActivity, MainActivity::class.java))
            }
        })
        btnRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "☰"
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            setOnClickListener {
                val intent = Intent(this@LobbyActivity, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_MENU, true)
                    // Reuse any already-running MainActivity instance
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                startActivity(intent)
            }
        })
        // Permissions shortcut (visible only when something is missing)
        btnRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId()
            text = "🔐"
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = (4 * resources.displayMetrics.density).toInt()
            }
            setOnClickListener { PermissionGuideActivity.start(this@LobbyActivity) }
            permBadge = this
        })
        contentLayout.addView(btnRow)

        // Version label below the button
        val versionText = MaterialTextView(this).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall)
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            alpha = 0.6f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = (16 * d).toInt()
            }
        }
        try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            versionText.text = "v${pInfo.versionName}"
        } catch (_: Exception) {}
        contentLayout.addView(versionText)

        // Bookmark grid inside a scroll view
        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        gridContainer = GridLayout(this).apply {
            columnCount = 3
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        scrollView.addView(gridContainer)
        contentLayout.addView(scrollView)

        root.addView(contentLayout)

        setContentView(root)
    }

    // ── Grid population ───────────────────────────────────────────────────────

    private fun refreshGrid() {
        val d = resources.displayMetrics.density
        gridContainer.removeAllViews()
        val bookmarks = BrowserPreferences.getBookmarks(this)

        if (bookmarks.isEmpty()) {
            val emptyText = MaterialTextView(this).apply {
                text = getString(R.string.lobby_no_bookmarks)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
                gravity = Gravity.CENTER
                setPadding((24 * d).toInt(), (48 * d).toInt(), (24 * d).toInt(), (48 * d).toInt())
            }
            // Span all 3 columns
            val params = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 3, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                setMargins(0, 0, 0, 0)
            }
            emptyText.layoutParams = params
            gridContainer.addView(emptyText)
            return
        }

        bookmarks.forEach { bookmark ->
            val card = buildBookmarkTile(bookmark, d)
            card.layoutParams = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                height = WRAP_CONTENT
                setMargins((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
            }
            gridContainer.addView(card)
        }
    }

    private fun buildBookmarkTile(bookmark: Bookmark, d: Float): MaterialCardView {
        val card = MaterialCardView(this).apply {
            radius = 20 * d
            elevation = 3 * d
            setCardBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurfaceContainer))
            isClickable = true
            isFocusable = true
            tag = bookmark.url
        }

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((12 * d).toInt(), (20 * d).toInt(), (12 * d).toInt(), (16 * d).toInt())
        }

        // Large emoji icon
        inner.addView(MaterialTextView(this).apply {
            text = bookmark.icon
            textSize = 44f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = (8 * d).toInt()
            }
        })

        // Domain / custom label
        inner.addView(MaterialTextView(this).apply {
            val domain = try {
                java.net.URI(bookmark.url).host?.removePrefix("www.") ?: bookmark.url
            } catch (_: Exception) { bookmark.url }
            text = bookmark.label.ifEmpty { domain }
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        card.addView(inner)

        // ── Long-press (3 s) drag-to-reorder ──────────────────────────────────
        val holdHandler = Handler(Looper.getMainLooper())
        var holdRunnable: Runnable? = null
        var dragStarted = false
        var downX = 0f
        var downY = 0f
        val tapSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()

        fun cancelHold() {
            holdRunnable?.let { holdHandler.removeCallbacks(it) }
            holdRunnable = null
            card.animate().scaleX(1f).scaleY(1f).setDuration(150L).start()
        }

        card.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x; downY = event.y
                    dragStarted = false
                    holdRunnable = Runnable {
                        dragStarted = true
                        v.animate().cancel()
                        v.scaleX = 1f; v.scaleY = 1f
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        val data = ClipData.newPlainText("bookmark_url", bookmark.url)
                        v.startDragAndDrop(data, View.DragShadowBuilder(v), null, 0)
                    }.also { holdHandler.postDelayed(it, 3000L) }
                    // Slowly scale up as visual progress indicator
                    card.animate().scaleX(1.08f).scaleY(1.08f).setDuration(3000L).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragStarted) {
                        val dx = kotlin.math.abs(event.x - downX)
                        val dy = kotlin.math.abs(event.y - downY)
                        if (dx > tapSlop || dy > tapSlop) cancelHold()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragStarted) {
                        cancelHold()
                        val dx = kotlin.math.abs(event.x - downX)
                        val dy = kotlin.math.abs(event.y - downY)
                        if (dx < tapSlop && dy < tapSlop) {
                            // Short tap — open in browser
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(bookmark.url))
                            intent.setClass(this@LobbyActivity, MainActivity::class.java)
                            startActivity(intent)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> { cancelHold(); true }
                else -> false
            }
        }

        // Drop target: highlight on hover, reorder on drop
        val primaryColor = resolveColor(androidx.appcompat.R.attr.colorPrimary)
        card.setOnDragListener { v, event ->
            val targetUrl = v.tag as? String ?: return@setOnDragListener false
            val mv = v as MaterialCardView
            when (event.action) {
                DragEvent.ACTION_DRAG_ENTERED -> {
                    mv.strokeWidth = (3 * d).toInt()
                    mv.strokeColor = primaryColor
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    mv.strokeWidth = 0
                    true
                }
                DragEvent.ACTION_DROP -> {
                    mv.strokeWidth = 0
                    val sourceUrl = event.clipData?.getItemAt(0)?.text?.toString()
                        ?: return@setOnDragListener false
                    if (sourceUrl != targetUrl) {
                        BrowserPreferences.reorderBookmarks(this, sourceUrl, targetUrl)
                        refreshGrid()
                    }
                    true
                }
                else -> true
            }
        }

        return card
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun resolveColor(attrRes: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attrRes, tv, true)
        return tv.data
    }
}
