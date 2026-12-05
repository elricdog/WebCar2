package com.kododake.aabrowser.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.kododake.aabrowser.R
import com.kododake.aabrowser.data.BrowserPreferences
import com.kododake.aabrowser.model.AaTouchMode
import com.kododake.aabrowser.model.UserAgentProfile

object SettingsViews {
    fun createSettingsContent(context: Context, includeDragHandle: Boolean = true, onClose: () -> Unit = {},
                              onExportBookmarks: (() -> Unit)? = null,
                              onImportBookmarks: (() -> Unit)? = null): View {
        fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

        fun getColorFromAttr(attrResId: Int): Int {
            val tv = TypedValue()
            context.theme.resolveAttribute(attrResId, tv, true)
            return tv.data
        }

        val smallIconSize = context.resources.getDimensionPixelSize(R.dimen.icon_size_small)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(16), 0, dp(16), dp(24))
        }

        if (includeDragHandle) {
            val handleFrame = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, dp(12), 0, dp(16))
            }
            handleFrame.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp(48), dp(5)).apply { gravity = Gravity.CENTER }
                setBackgroundResource(R.drawable.drag_handle_background)
            })
            container.addView(handleFrame)
        }

        val brightOnPrimary = getColorFromAttr(com.google.android.material.R.attr.colorOnPrimary)
        val onSurfaceColor = getColorFromAttr(com.google.android.material.R.attr.colorOnSurface)
        val primaryColor = getColorFromAttr(androidx.appcompat.R.attr.colorPrimary)

        // --- Header Section ---
        val headerCard = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            radius = dp(16).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(getColorFromAttr(com.google.android.material.R.attr.colorPrimaryContainer))
            strokeWidth = 0
        }
        val headerInner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            id = R.id.settingsHeaderTitle
            text = context.getString(R.string.settings_title)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setTextColor(brightOnPrimary)
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(context).apply {
            text = "Browser Preferences"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(brightOnPrimary)
            alpha = 0.8f
        })
        val backBtn = MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            id = R.id.buttonSettingsBack
            text = context.getString(R.string.menu_back)
            setTextColor(brightOnPrimary)
            setIconResource(R.drawable.arrow_back_24px)
            iconTint = ColorStateList.valueOf(brightOnPrimary)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconSize = smallIconSize
            iconPadding = dp(8)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setOnClickListener { onClose() }
        }
        headerInner.addView(titleCol)
        headerInner.addView(backBtn)
        headerCard.addView(headerInner)
        container.addView(headerCard)

        fun createStyledCard(): MaterialCardView = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = getColorFromAttr(com.google.android.material.R.attr.colorOutlineVariant)
            setCardBackgroundColor(getColorFromAttr(com.google.android.material.R.attr.colorSurfaceContainerLow))
        }

        fun createSectionTitle(
            titleText: String,
            iconRes: Int,
            iconWidthDp: Int = 20,
            iconHeightDp: Int = 20,
            tintIcon: Boolean = true,
            bottomPaddingDp: Int = 0
        ): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                if (bottomPaddingDp > 0) {
                    setPadding(0, 0, 0, dp(bottomPaddingDp))
                }

                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(iconWidthDp), dp(iconHeightDp)).apply {
                        marginEnd = dp(10)
                    }
                    setImageResource(iconRes)
                    if (tintIcon) {
                        imageTintList = ColorStateList.valueOf(primaryColor)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                })

                addView(TextView(context).apply {
                    text = titleText
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
                    typeface = Typeface.DEFAULT_BOLD
                })
            }
        }

        // --- User Agent ---
        val uaCard = createStyledCard()
        val uaInner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        uaInner.addView(createSectionTitle(context.getString(R.string.settings_user_agent), R.drawable.devices_other_24px, bottomPaddingDp = 4))
        val uaGroup = RadioGroup(context).apply {
            id = R.id.userAgentGroup
            orientation = RadioGroup.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        uaGroup.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = R.id.userAgentAndroid
            text = context.getString(R.string.settings_user_agent_android)
        })
        uaGroup.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = R.id.userAgentSafari
            text = context.getString(R.string.settings_user_agent_safari)
        })
        uaInner.addView(uaGroup)
        uaCard.addView(uaInner)
        container.addView(uaCard)

        val aaTouchCard = createStyledCard()
        val aaTouchInner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        aaTouchInner.addView(createSectionTitle(context.getString(R.string.settings_aa_touch_mode_title), R.drawable.computer_24, bottomPaddingDp = 4))
        aaTouchInner.addView(TextView(context).apply {
            text = context.getString(R.string.settings_aa_touch_mode_description)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(onSurfaceColor)
            setPadding(0, dp(4), 0, dp(8))
        })
        val aaTouchGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val aaCursorSpeedLabel = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(onSurfaceColor)
            setPadding(0, dp(12), 0, dp(4))
        }
        val aaCursorSpeedSlider = Slider(context).apply {
            valueFrom = 0.25f
            valueTo = 3.0f
            stepSize = 0.05f
        }
        val aaScrollSpeedLabel = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(onSurfaceColor)
            setPadding(0, dp(8), 0, dp(4))
        }
        val aaScrollSpeedSlider = Slider(context).apply {
            valueFrom = 0.25f
            valueTo = 3.0f
            stepSize = 0.05f
        }
        val aaClassicId = View.generateViewId()
        val aaCursorId = View.generateViewId()
        aaTouchGroup.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = aaClassicId
            text = context.getString(
                R.string.settings_aa_touch_mode_option_template,
                context.getString(R.string.settings_aa_touch_mode_classic),
                context.getString(R.string.settings_aa_touch_mode_classic_summary)
            )
            isSingleLine = false
        })
        aaTouchGroup.addView(com.google.android.material.radiobutton.MaterialRadioButton(context).apply {
            id = aaCursorId
            text = context.getString(
                R.string.settings_aa_touch_mode_option_template,
                context.getString(R.string.settings_aa_touch_mode_cursor),
                context.getString(R.string.settings_aa_touch_mode_cursor_summary)
            )
            isSingleLine = false
        })
        aaTouchInner.addView(aaTouchGroup)
        aaTouchInner.addView(aaCursorSpeedLabel)
        aaTouchInner.addView(aaCursorSpeedSlider)
        aaTouchInner.addView(aaScrollSpeedLabel)
        aaTouchInner.addView(aaScrollSpeedSlider)
        aaTouchCard.addView(aaTouchInner)
        container.addView(aaTouchCard)

        fun createListButton(idRes: Int, textStr: String, iconRes: Int): MaterialButton {
            return MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                id = idRes
                text = textStr
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(onSurfaceColor)
                setIconResource(iconRes)
                iconSize = smallIconSize
                iconPadding = dp(12)
                iconTint = ColorStateList.valueOf(primaryColor)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                iconTintMode = android.graphics.PorterDuff.Mode.SRC_IN
                backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                alpha = 1.0f
                isClickable = true
                isFocusable = true
            }
        }
        //SiteData
        fun showSuccessDialog(title: String, message: String) {
            MaterialAlertDialogBuilder(context, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }

        fun showConfirmationDialog(
            title: String,
            message: String,
            onConfirm: () -> Unit
        ) {
            MaterialAlertDialogBuilder(context, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.settings_action_delete) { _, _ -> onConfirm() }
                .show()
        }

        val siteDataCard = createStyledCard()
        val siteDataInner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        siteDataInner.addView(createSectionTitle(context.getString(R.string.settings_site_data_title), R.drawable.security_24px, bottomPaddingDp = 4))
        siteDataInner.addView(TextView(context).apply {
            text = context.getString(R.string.settings_site_data_description)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(onSurfaceColor)
            setPadding(0, dp(4), 0, dp(8))
        })
        siteDataInner.addView(
            createListButton(
                R.id.buttonClearSitePermissions,
                context.getString(R.string.settings_clear_site_permissions),
                R.drawable.lock_reset_24px
            )
        )
        siteDataInner.addView(
            createListButton(
                R.id.buttonClearCookies,
                context.getString(R.string.settings_clear_cookies),
                R.drawable.delete_forever_24px
            )
        )
        siteDataCard.addView(siteDataInner)
        container.addView(siteDataCard)

        // --- Bookmarks ---
        val bookmarksCard = createStyledCard()
        val bookmarksInner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        bookmarksInner.addView(createSectionTitle(context.getString(R.string.settings_bookmarks_section_title), R.drawable.ic_bookmark_add, bottomPaddingDp = 4))
        bookmarksInner.addView(
            createListButton(
                R.id.buttonExportBookmarks,
                context.getString(R.string.settings_export_bookmarks),
                R.drawable.file_upload_24px
            )
        )
        bookmarksInner.addView(
            createListButton(
                R.id.buttonImportBookmarks,
                context.getString(R.string.settings_import_bookmarks),
                R.drawable.file_download_24px
            )
        )
        bookmarksCard.addView(bookmarksInner)
        container.addView(bookmarksCard)

        container.findViewById<View>(R.id.buttonExportBookmarks)?.setOnClickListener {
            onExportBookmarks?.invoke()
        }
        container.findViewById<View>(R.id.buttonImportBookmarks)?.setOnClickListener {
            onImportBookmarks?.invoke()
        }

        val currentProfile = BrowserPreferences.getUserAgentProfile(context)
        val currentAaTouchMode = BrowserPreferences.getAaTouchMode(context)
        val currentAaCursorSpeed = BrowserPreferences.getAaCursorSpeed(context)
        val currentAaCursorScrollSpeed = BrowserPreferences.getAaCursorScrollSpeed(context)
        val androidId = R.id.userAgentAndroid
        val safariId = R.id.userAgentSafari
        if (currentProfile == UserAgentProfile.SAFARI) uaGroup.check(safariId) else uaGroup.check(androidId)
        uaGroup.setOnCheckedChangeListener { _, checkedId ->
            val profile = if (checkedId == safariId) UserAgentProfile.SAFARI else UserAgentProfile.ANDROID_CHROME
            BrowserPreferences.setUserAgentProfile(context, profile)
        }
        aaTouchGroup.check(if (currentAaTouchMode == AaTouchMode.CURSOR_TRACKPAD) aaCursorId else aaClassicId)
        aaCursorSpeedLabel.text = context.getString(R.string.settings_aa_cursor_speed_value, currentAaCursorSpeed)
        aaCursorSpeedSlider.value = currentAaCursorSpeed
        aaScrollSpeedLabel.text = context.getString(R.string.settings_aa_cursor_scroll_speed_value, currentAaCursorScrollSpeed)
        aaScrollSpeedSlider.value = currentAaCursorScrollSpeed
        aaTouchGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = if (checkedId == aaCursorId) AaTouchMode.CURSOR_TRACKPAD else AaTouchMode.RELATIVE_TOUCH
            BrowserPreferences.setAaTouchMode(context, mode)
            Toast.makeText(context, context.getString(R.string.settings_aa_touch_mode_changed), Toast.LENGTH_SHORT).show()
        }
        aaCursorSpeedSlider.addOnChangeListener { _, value, fromUser ->
            aaCursorSpeedLabel.text = context.getString(R.string.settings_aa_cursor_speed_value, value)
            if (fromUser) BrowserPreferences.setAaCursorSpeed(context, value)
        }
        aaScrollSpeedSlider.addOnChangeListener { _, value, fromUser ->
            aaScrollSpeedLabel.text = context.getString(R.string.settings_aa_cursor_scroll_speed_value, value)
            if (fromUser) BrowserPreferences.setAaCursorScrollSpeed(context, value)
        }

        container.findViewById<View>(R.id.buttonClearSitePermissions)?.setOnClickListener {
            showConfirmationDialog(
                title = context.getString(R.string.settings_clear_site_permissions_title),
                message = context.getString(R.string.settings_clear_site_permissions_message)
            ) {
                BrowserPreferences.clearSavedSitePermissions(context)
                showSuccessDialog(
                    title = context.getString(R.string.settings_clear_site_permissions_success_title),
                    message = context.getString(R.string.settings_clear_site_permissions_success_message)
                )
            }
        }

        container.findViewById<View>(R.id.buttonClearCookies)?.setOnClickListener {
            showConfirmationDialog(
                title = context.getString(R.string.settings_clear_cookies_title),
                message = context.getString(R.string.settings_clear_cookies_message)
            ) {
                WebStorage.getInstance().deleteAllData()
                WebViewDatabase.getInstance(context).apply {
                    clearHttpAuthUsernamePassword()
                }
                runCatching { context.deleteDatabase("webview.db") }
                runCatching { context.deleteDatabase("webviewCache.db") }
                val cookieManager = CookieManager.getInstance()
                cookieManager.removeAllCookies {
                    cookieManager.flush()
                    showSuccessDialog(
                        title = context.getString(R.string.settings_clear_cookies_success_title),
                        message = context.getString(R.string.settings_clear_cookies_success_message)
                    )
                }
            }
        }

        // --- Debug Console ---
        val debugCard = createStyledCard()
        val debugInner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        debugInner.addView(createSectionTitle(context.getString(R.string.settings_debug_mode_title), R.drawable.bug_report_24px, bottomPaddingDp = 4))
        debugInner.addView(TextView(context).apply {
            text = context.getString(R.string.settings_debug_mode_description)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(onSurfaceColor)
            setPadding(0, dp(4), 0, dp(8))
        })
        val debugSwitch = MaterialSwitch(context).apply {
            id = R.id.switchDebugMode
            text = context.getString(R.string.settings_debug_mode_title)
            isChecked = BrowserPreferences.isDebugMode(context)
            setTextColor(onSurfaceColor)
            setPadding(0, dp(4), 0, dp(4))
            setOnCheckedChangeListener { _, isChecked ->
                BrowserPreferences.setDebugMode(context, isChecked)
            }
        }
        debugInner.addView(debugSwitch)
        debugCard.addView(debugInner)
        container.addView(debugCard)

        return container
    }

    fun createSettingsActivityView(context: Context): View = createSettingsContent(context, false)
}