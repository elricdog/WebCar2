package com.kododake.aabrowser

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.textview.MaterialTextView

/**
 * First-run / recovery guide for the permissions the app needs.
 *
 * Shows one card per permission with its current status and a big button
 * that opens the exact system screen where the user can grant it. The list
 * refreshes automatically when the user comes back from Settings, so a
 * permission that was just granted turns green immediately.
 *
 * Can also be opened any time from the menu ("Permisos") to recover from
 * a permission that got revoked (e.g. after an update or "Info → Permisos").
 */
class PermissionGuideActivity : AppCompatActivity() {

    private lateinit var listContainer: LinearLayout
    private lateinit var statusSummary: MaterialTextView

    private data class PermItem(
        val icon: String,
        val title: String,
        val why: String,
        val runtimePermission: String?,   // null = not a runtime permission
        val kind: ItemKind = ItemKind.RUNTIME
    )

    enum class ItemKind { RUNTIME, OVERLAY, NOTIFICATIONS, ANDROID_AUTO }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        // Re-check statuses every time we come back from a settings screen
        renderList()
    }

    // ── UI construction ──────────────────────────────────────────────────────

    private fun buildUi() {
        val d = resources.displayMetrics.density

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
            setPadding((16 * d).toInt(), (24 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
        }

        root.addView(MaterialTextView(this).apply {
            text = getString(R.string.perm_guide_title)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
            setPadding(0, 0, 0, (4 * d).toInt())
        })

        root.addView(MaterialTextView(this).apply {
            text = getString(R.string.perm_guide_subtitle)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, 0, 0, (12 * d).toInt())
        })

        statusSummary = MaterialTextView(this).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setTextColor(resolveColor(androidx.appcompat.R.attr.colorPrimary))
            setPadding(0, 0, 0, (12 * d).toInt())
        }
        root.addView(statusSummary)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        root.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.perm_guide_close)
            setOnClickListener { finish() }
        })

        setContentView(root)
    }

    private fun permItems(): List<PermItem> {
        val items = mutableListOf(
            PermItem(
                icon = "🎤",
                title = getString(R.string.perm_microphone_title),
                why = getString(R.string.perm_microphone_why),
                runtimePermission = Manifest.permission.RECORD_AUDIO
            ),
            PermItem(
                icon = "📍",
                title = getString(R.string.perm_location_title),
                why = getString(R.string.perm_location_why),
                runtimePermission = Manifest.permission.ACCESS_FINE_LOCATION
            ),
            PermItem(
                icon = "📷",
                title = getString(R.string.perm_camera_title),
                why = getString(R.string.perm_camera_why),
                runtimePermission = Manifest.permission.CAMERA
            ),
            PermItem(
                icon = "🔔",
                title = getString(R.string.perm_notifications_title),
                why = getString(R.string.perm_notifications_why),
                runtimePermission = null,
                kind = ItemKind.NOTIFICATIONS
            ),
            PermItem(
                icon = "🖱️",
                title = getString(R.string.perm_overlay_title),
                why = getString(R.string.perm_overlay_why),
                runtimePermission = null,
                kind = ItemKind.OVERLAY
            ),
            PermItem(
                icon = "🚗",
                title = getString(R.string.perm_android_auto_title),
                why = getString(R.string.perm_android_auto_why),
                runtimePermission = null,
                kind = ItemKind.ANDROID_AUTO
            )
        )
        return items
    }

    private fun renderList() {
        val d = resources.displayMetrics.density
        listContainer.removeAllViews()

        val items = permItems()
        var grantedCount = 0

        items.forEach { item ->
            val granted = isGranted(item)
            if (granted) grantedCount++
            listContainer.addView(buildCard(item, granted, d))
        }

        statusSummary.text = if (grantedCount == items.size) {
            getString(R.string.perm_guide_all_ok)
        } else {
            getString(R.string.perm_guide_pending, grantedCount, items.size)
        }
    }

    private fun buildCard(item: PermItem, granted: Boolean, d: Float): MaterialCardView {
        val card = MaterialCardView(this).apply {
            radius = 18 * d
            setCardBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurfaceContainer))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = (10 * d).toInt()
            }
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        }

        row.addView(MaterialTextView(this).apply {
            text = item.icon
            textSize = 30f
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = (14 * d).toInt()
            }
        })

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        textCol.addView(MaterialTextView(this).apply {
            text = item.title
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        })
        textCol.addView(MaterialTextView(this).apply {
            text = item.why
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        })
        row.addView(textCol)

        row.addView(MaterialButton(this).apply {
            text = if (granted) getString(R.string.perm_granted) else getString(R.string.perm_grant_action)
            isEnabled = !granted
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = (10 * d).toInt()
            }
            setOnClickListener { openGrantScreen(item) }
        })

        card.addView(row)
        return card
    }

    // ── Permission status checks ─────────────────────────────────────────────

    private fun isGranted(item: PermItem): Boolean {
        return when (item.kind) {
            ItemKind.RUNTIME -> {
                val p = item.runtimePermission ?: return true
                ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
            }
            ItemKind.OVERLAY -> Settings.canDrawOverlays(this)
            ItemKind.NOTIFICATIONS -> NotificationManagerCompat.from(this).areNotificationsEnabled()
            ItemKind.ANDROID_AUTO -> isAndroidAutoReady()
        }
    }

    /**
     * Android Auto is "ready" when a head-unit app is installed AND this app
     * is allowed to show up on it. We approximate the second part by checking
     * that the app is enabled and has the Car App Library surface permission
     * declared (it always is, via the manifest) — the real gate is the AA
     * head-unit app being present and able to see us.
     */
    private fun isAndroidAutoReady(): Boolean {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) return false
        val aaPackages = listOf(
            "com.google.android.projection.gearhead",
            "com.google.android.apps.automotive"
        )
        return aaPackages.any { pkg ->
            try {
                packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
    }

    // ── Open the right system screen for each permission ─────────────────────

    private fun openGrantScreen(item: PermItem) {
        when (item.kind) {
            ItemKind.OVERLAY -> {
                safeStart(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            ItemKind.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // Direct app-notification-settings screen (Android 13+)
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    }
                    if (!safeStart(intent)) {
                        openAppDetails()
                    }
                } else {
                    openAppDetails()
                }
            }
            ItemKind.ANDROID_AUTO -> {
                // Android Auto: open the head-unit app so the user can enable this app there
                val aaPackages = listOf(
                    "com.google.android.projection.gearhead",
                    "com.google.android.apps.automotive"
                )
                var opened = false
                for (pkg in aaPackages) {
                    val intent = packageManager.getLaunchIntentForPackage(pkg)
                    if (intent != null) { safeStart(intent); opened = true; break }
                }
                if (!opened) openAppDetails()
            }
            ItemKind.RUNTIME -> {
                // Runtime permission → app details screen (user taps "Permisos")
                openAppDetails()
            }
        }
    }

    private fun openAppDetails() {
        safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun safeStart(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            // Fallback: generic app info screen
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveColor(attrRes: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attrRes, tv, true)
        return tv.data
    }

    companion object {
        /** Convenience: show the guide from any context. */
        fun start(context: Context) {
            context.startActivity(Intent(context, PermissionGuideActivity::class.java))
        }
    }
}