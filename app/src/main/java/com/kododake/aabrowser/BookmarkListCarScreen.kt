package com.kododake.aabrowser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import com.kododake.aabrowser.data.BrowserPreferences

/**
 * Shows saved bookmarks as a grid on the car screen — icon on top, label below,
 * like Windows desktop shortcuts.
 */
class BookmarkListCarScreen(carContext: CarContext) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val bookmarks = BrowserPreferences.getBookmarks(carContext)

        val gridBuilder = ItemList.Builder()

        // "Open Browser" button — opens the default URL on the car screen
        gridBuilder.addItem(
            GridItem.Builder()
                .setTitle(carContext.getString(R.string.lobby_open_browser))
                .setImage(CarIcon.APP_ICON, GridItem.IMAGE_TYPE_LARGE)
                .setOnClickListener {
                    if (!CarDisplayBrowserLauncher.launch(carContext, BrowserPreferences.defaultUrl())) {
                        screenManager.push(
                            WebViewCarScreen(carContext, BrowserPreferences.defaultUrl())
                        )
                    }
                }
                .build()
        )

        bookmarks.forEach { bookmark ->
            val displayLabel = bookmark.label.ifEmpty { bookmark.url }
            val itemBuilder = GridItem.Builder()
                .setTitle(displayLabel)
                .setOnClickListener {
                    if (!CarDisplayBrowserLauncher.launch(carContext, bookmark.url, bookmark.videoMode)) {
                        screenManager.push(WebViewCarScreen(carContext, bookmark.url, bookmark.videoMode))
                    }
                }
            val icon = emojiToCarIcon(bookmark.icon)
            if (icon != null) {
                itemBuilder.setImage(icon, GridItem.IMAGE_TYPE_LARGE)
            } else {
                itemBuilder.setImage(CarIcon.APP_ICON, GridItem.IMAGE_TYPE_LARGE)
            }
            gridBuilder.addItem(itemBuilder.build())
        }

        val version = try {
            val pInfo = carContext.packageManager.getPackageInfo(carContext.packageName, 0)
            "  v${pInfo.versionName}"
        } catch (_: Exception) { "" }

        return GridTemplate.Builder()
            .setHeader(
                Header.Builder()
                    .setTitle(carContext.getString(R.string.menu_title) + version)
                    .setStartHeaderAction(Action.APP_ICON)
                    .build()
            )
            .setSingleList(gridBuilder.build())
            .build()
    }

    private fun emojiToCarIcon(emoji: String): CarIcon? {
        return runCatching {
            val sizePx = 128
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = sizePx * 0.72f
                textAlign = Paint.Align.CENTER
            }
            val y = sizePx / 2f - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(emoji, sizePx / 2f, y, paint)
            CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()
        }.getOrNull()
    }
}
