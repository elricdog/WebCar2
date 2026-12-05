package com.kododake.aabrowser.data

import android.content.Context
import android.net.Uri
import android.util.Patterns
import com.kododake.aabrowser.model.Bookmark
import com.kododake.aabrowser.model.AaTouchMode
import com.kododake.aabrowser.model.UaMode
import com.kododake.aabrowser.model.UserAgentProfile
import org.json.JSONArray
import org.json.JSONObject

object BrowserPreferences {
    private const val PREFS_NAME = "browser_prefs"
    private const val KEY_LAST_URL = "last_url"
    private const val KEY_DESKTOP_MODE = "desktop_mode"
    private const val KEY_USER_AGENT_PROFILE = "user_agent_profile"
    private const val KEY_AA_TOUCH_MODE = "aa_touch_mode"
    private const val KEY_AA_CURSOR_SPEED = "aa_cursor_speed"
    private const val KEY_AA_CURSOR_SCROLL_SPEED = "aa_cursor_scroll_speed"
    private const val KEY_AA_CURSOR_DRAG_SPEED_LEGACY = "aa_cursor_drag_speed"
    private const val KEY_BOOKMARKS = "bookmarks"
    private const val KEY_ALLOWED_CLEAR_HOSTS = "allowed_clear_hosts"
    private const val KEY_ALLOWED_MICROPHONE_HOSTS = "allowed_microphone_hosts"
    private const val KEY_DEBUG_MODE = "debug_mode"
    private const val DEFAULT_URL = "https://www.google.com"
    private const val SEARCH_TEMPLATE = "https://www.google.com/search?q=%s"
    private const val DEFAULT_AA_CURSOR_SPEED = 1.0f
    private const val DEFAULT_AA_CURSOR_SCROLL_SPEED = 0.7f

    fun getBool(context: Context, key: String, default: Boolean): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(key, default)
    }

    fun setBool(context: Context, key: String, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(key, value)
            .apply()
    }

    fun getLong(context: Context, key: String, default: Long): Long {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(key, default)
    }

    fun setLong(context: Context, key: String, value: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(key, value)
            .apply()
    }

    fun getString(context: Context, key: String, default: String): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, default) ?: default
    }

    fun setString(context: Context, key: String, value: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, value)
            .apply()
    }

    fun getUserAgentProfile(context: Context): UserAgentProfile {
        val key = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_USER_AGENT_PROFILE, null)
        return UserAgentProfile.fromKey(key)
    }

    fun setUserAgentProfile(context: Context, profile: UserAgentProfile) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_USER_AGENT_PROFILE, profile.storageKey)
            .apply()
    }

    fun getAaTouchMode(context: Context): AaTouchMode {
        val key = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_AA_TOUCH_MODE, null)
        return AaTouchMode.fromKey(key)
    }

    fun setAaTouchMode(context: Context, mode: AaTouchMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_AA_TOUCH_MODE, mode.storageKey)
            .commit()
    }

    fun getAaCursorSpeed(context: Context): Float {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat(KEY_AA_CURSOR_SPEED, DEFAULT_AA_CURSOR_SPEED)
            .coerceIn(0.25f, 3.0f)
    }

    fun setAaCursorSpeed(context: Context, value: Float) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_AA_CURSOR_SPEED, value.coerceIn(0.25f, 3.0f))
            .apply()
    }

    fun getAaCursorScrollSpeed(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val value = if (prefs.contains(KEY_AA_CURSOR_SCROLL_SPEED)) {
            prefs.getFloat(KEY_AA_CURSOR_SCROLL_SPEED, DEFAULT_AA_CURSOR_SCROLL_SPEED)
        } else {
            prefs.getFloat(KEY_AA_CURSOR_DRAG_SPEED_LEGACY, DEFAULT_AA_CURSOR_SCROLL_SPEED)
        }
        return value.coerceIn(0.25f, 3.0f)
    }

    fun setAaCursorScrollSpeed(context: Context, value: Float) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_AA_CURSOR_SCROLL_SPEED, value.coerceIn(0.25f, 3.0f))
            .apply()
    }

    fun isDebugMode(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEBUG_MODE, false)
    }

    fun setDebugMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DEBUG_MODE, enabled)
            .apply()
    }

    fun resolveInitialUrl(context: Context, fallback: String = DEFAULT_URL): String {
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_URL, null)
        if (stored.isNullOrBlank()) return fallback

        val uri = runCatching { Uri.parse(stored) }.getOrNull() ?: return fallback
        val scheme = uri.scheme?.lowercase() ?: return fallback
        if (scheme == "http") {
            val host = uri.host?.lowercase() ?: return fallback
            if (!isHostAllowedCleartext(context, host)) return fallback
        }
        return stored
    }

    fun persistUrl(context: Context, url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase() ?: return
        if (scheme == "about") return
        if (scheme != "http" && scheme != "https") return
        if (scheme == "http") {
            val host = uri.host?.lowercase() ?: return
            if (!isHostAllowedCleartext(context, host)) return
        }

        val normalized = trimmed
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_URL, normalized)
            .apply()
    }

    fun shouldUseDesktopMode(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DESKTOP_MODE, false)
    }

    fun toggleDesktopMode(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val useDesktop = !prefs.getBoolean(KEY_DESKTOP_MODE, false)
        prefs.edit().putBoolean(KEY_DESKTOP_MODE, useDesktop).apply()
        return useDesktop
    }

    fun setDesktopMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DESKTOP_MODE, enabled)
            .apply()
    }

    fun getBookmarks(context: Context): List<Bookmark> {
        val bookmarks = loadBookmarks(context)
        if (bookmarks.isEmpty()) {
            val defaults = listOf(
                Bookmark("https://www.google.com", "🔍", "Google"),
                Bookmark("https://www.youtube.com", "🎬", "YouTube"),
                Bookmark("https://nonnontv.com/", "📺", "NonnonTV"),
                Bookmark("https://keepandroidopen.org/", "🤖", "Keep Android Open"),
                Bookmark("https://downloads.smi2000.net/intranet/webcar/plugins", "🔌", "Plugins"),
                Bookmark("file:///android_asset/touch_test.html", "🧪", "Touch Test")
            )
            persistBookmarks(context, defaults)
            return defaults
        }
        return bookmarks
    }

    fun addBookmark(context: Context, url: String, icon: String = Bookmark.DEFAULT_ICON, label: String = ""): Boolean {
        val navigable = formatNavigableUrl(url)
        val bookmarks = loadBookmarks(context)
        if (bookmarks.any { it.url.equals(navigable, ignoreCase = false) }) {
            return false
        }
        val updated = mutableListOf(Bookmark(navigable, icon, label))
        updated.addAll(bookmarks)
        persistBookmarks(context, updated)
        return true
    }

    fun removeBookmark(context: Context, url: String): Boolean {
        val bookmarks = loadBookmarks(context).toMutableList()
        val removed = bookmarks.removeAll { it.url == url }
        if (removed) {
            persistBookmarks(context, bookmarks)
        }
        return removed
    }

    fun updateBookmarkIcon(context: Context, url: String, newIcon: String): Boolean {
        val bookmarks = loadBookmarks(context).toMutableList()
        val idx = bookmarks.indexOfFirst { it.url == url }
        if (idx < 0) return false
        bookmarks[idx] = bookmarks[idx].copy(icon = newIcon)
        persistBookmarks(context, bookmarks)
        return true
    }

    fun updateBookmarkLabel(context: Context, url: String, newLabel: String): Boolean {
        val bookmarks = loadBookmarks(context).toMutableList()
        val idx = bookmarks.indexOfFirst { it.url == url }
        if (idx < 0) return false
        bookmarks[idx] = bookmarks[idx].copy(label = newLabel)
        persistBookmarks(context, bookmarks)
        return true
    }

    fun reorderBookmarks(context: Context, fromUrl: String, toUrl: String): Boolean {
        val bookmarks = loadBookmarks(context).toMutableList()
        val fromIdx = bookmarks.indexOfFirst { it.url == fromUrl }
        val toIdx   = bookmarks.indexOfFirst { it.url == toUrl }
        if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) return false
        val item = bookmarks.removeAt(fromIdx)
        bookmarks.add(toIdx, item)
        persistBookmarks(context, bookmarks)
        return true
    }

    fun updateBookmarkUaMode(context: Context, url: String, mode: UaMode): Boolean {
        val bookmarks = loadBookmarks(context).toMutableList()
        val idx = bookmarks.indexOfFirst { it.url == url }
        if (idx < 0) return false
        bookmarks[idx] = bookmarks[idx].copy(uaMode = mode)
        persistBookmarks(context, bookmarks)
        return true
    }

    fun updateBookmarkVideoMode(context: Context, url: String, enabled: Boolean): Boolean {
        val bookmarks = loadBookmarks(context).toMutableList()
        val idx = bookmarks.indexOfFirst { it.url == url }
        if (idx < 0) return false
        bookmarks[idx] = bookmarks[idx].copy(videoMode = enabled)
        persistBookmarks(context, bookmarks)
        return true
    }

    /** Returns a pretty-printed JSON string of all current bookmarks. */
    fun exportBookmarksAsJson(context: Context): String {
        val bookmarks = loadBookmarks(context)
        val array = JSONArray()
        bookmarks.forEach { bookmark ->
            val obj = JSONObject()
            obj.put("url", bookmark.url)
            obj.put("icon", bookmark.icon)
            obj.put("label", bookmark.label)
            if (bookmark.uaMode != UaMode.NULL_OVERRIDE) obj.put("ua_mode", bookmark.uaMode.storageKey)
            if (bookmark.videoMode) obj.put("video_mode", true)
            array.put(obj)
        }
        return array.toString(2)
    }

    /**
     * Merges [jsonString] (array of bookmark objects) into the stored list.
     * If a URL already exists, only icon / label / uaMode are updated (no duplicate added).
     * Returns Pair(added, updated).
     */
    fun importBookmarksFromJson(context: Context, jsonString: String): Pair<Int, Int> {
        val incoming = runCatching {
            val array = JSONArray(jsonString)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val element = array.optJSONObject(i) ?: continue
                    val url = element.optString("url").trim()
                    if (url.isEmpty()) continue
                    val icon = element.optString("icon").ifEmpty { Bookmark.DEFAULT_ICON }
                    val label = element.optString("label", "")
                    val uaMode = UaMode.fromKey(element.optString("ua_mode"))
                    val videoMode = element.optBoolean("video_mode", false)
                    add(Bookmark(url, icon, label, uaMode, videoMode))
                }
            }
        }.getOrElse { return Pair(0, 0) }
        val current = loadBookmarks(context).toMutableList()
        var added = 0
        var updated = 0
        for (newBm in incoming) {
            val idx = current.indexOfFirst { it.url == newBm.url }
            if (idx < 0) {
                current.add(newBm)
                added++
            } else {
                current[idx] = current[idx].copy(
                    icon = newBm.icon,
                    label = newBm.label,
                    uaMode = newBm.uaMode,
                    videoMode = newBm.videoMode
                )
                updated++
            }
        }
        persistBookmarks(context, current)
        return Pair(added, updated)
    }

    fun formatNavigableUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return DEFAULT_URL
        val lower = trimmed.lowercase()
        val hasProtocol = lower.startsWith("http://") || lower.startsWith("https://")
        val candidate = if (hasProtocol) trimmed else "https://$trimmed"
        return if (Patterns.WEB_URL.matcher(candidate).matches()) {
            candidate
        } else {
            toSearchUrl(trimmed)
        }
    }

    fun toSearchUrl(query: String): String = SEARCH_TEMPLATE.format(Uri.encode(query))

    fun defaultUrl(): String = DEFAULT_URL

    fun isHostAllowedCleartext(context: Context, host: String?): Boolean {
        return isHostAllowed(context, KEY_ALLOWED_CLEAR_HOSTS, host)
    }

    fun addAllowedCleartextHost(context: Context, host: String) {
        addAllowedHost(context, KEY_ALLOWED_CLEAR_HOSTS, host)
    }

    fun isHostAllowedMicrophone(context: Context, host: String?): Boolean {
        return isHostAllowed(context, KEY_ALLOWED_MICROPHONE_HOSTS, host)
    }

    fun addAllowedMicrophoneHost(context: Context, host: String) {
        addAllowedHost(context, KEY_ALLOWED_MICROPHONE_HOSTS, host)
    }

    fun clearSavedSitePermissions(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ALLOWED_CLEAR_HOSTS)
            .remove(KEY_ALLOWED_MICROPHONE_HOSTS)
            .apply()
    }

    private fun isHostAllowed(context: Context, key: String, host: String?): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val normalizedHost = host?.trim()?.lowercase()
        if (normalizedHost.isNullOrEmpty()) return false
        val serialized = prefs.getString(key, null) ?: return false
        return runCatching {
            val array = JSONArray(serialized)
            for (i in 0 until array.length()) {
                if (array.optString(i).equals(normalizedHost, ignoreCase = true)) return true
            }
            false
        }.getOrDefault(false)
    }

    private fun addAllowedHost(context: Context, key: String, host: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val normalizedHost = host.trim().lowercase()
        if (normalizedHost.isEmpty()) return
        val current = prefs.getString(key, null)
        val list = runCatching {
            val arr = JSONArray(current)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) add(arr.optString(i))
            }.toMutableList()
        }.getOrDefault(mutableListOf())
        if (list.any { it.equals(normalizedHost, ignoreCase = true) }) return
        list.add(normalizedHost)
        val out = JSONArray()
        list.forEach { out.put(it) }
        prefs.edit().putString(key, out.toString()).apply()
    }

    private fun loadBookmarks(context: Context): List<Bookmark> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val serialized = prefs.getString(KEY_BOOKMARKS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(serialized)
            buildList(array.length()) {
                for (index in 0 until array.length()) {
                    val element = array.opt(index) ?: continue
                    when (element) {
                        // New format: {"url":"...","icon":"..."}
                        is JSONObject -> {
                            val url = element.optString("url").trim()
                            val icon = element.optString("icon").ifEmpty { Bookmark.DEFAULT_ICON }
                            val label = element.optString("label", "")
                            val uaMode = UaMode.fromKey(element.optString("ua_mode"))
                            val videoMode = element.optBoolean("video_mode", false)
                            if (url.isNotEmpty()) add(Bookmark(url, icon, label, uaMode, videoMode))
                        }
                        // Old format: plain string URL (migration)
                        else -> {
                            val url = array.optString(index).trim()
                            if (url.isNotEmpty()) add(Bookmark(url, Bookmark.DEFAULT_ICON))
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistBookmarks(context: Context, bookmarks: List<Bookmark>) {
        val array = JSONArray()
        bookmarks.forEach { bookmark ->
            val obj = JSONObject()
            obj.put("url", bookmark.url)
            obj.put("icon", bookmark.icon)
            obj.put("label", bookmark.label)
            if (bookmark.uaMode != UaMode.NULL_OVERRIDE) obj.put("ua_mode", bookmark.uaMode.storageKey)
            if (bookmark.videoMode) obj.put("video_mode", true)
            array.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BOOKMARKS, array.toString())
            .apply()
    }
}
