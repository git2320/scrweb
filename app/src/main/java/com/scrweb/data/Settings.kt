package com.scrweb.data

import android.content.Context

class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("scrweb_settings", Context.MODE_PRIVATE)

    var depth: Int
        get() = prefs.getInt("depth", 2).coerceIn(1, 4)
        set(value) = prefs.edit().putInt("depth", value.coerceIn(1, 4)).apply()

    var maxPages: Int
        get() = prefs.getInt("max_pages", 200).coerceIn(20, 2000)
        set(value) = prefs.edit().putInt("max_pages", value.coerceIn(20, 2000)).apply()

    var sitemap: Boolean
        get() = prefs.getBoolean("sitemap", true)
        set(value) = prefs.edit().putBoolean("sitemap", value).apply()

    var downloadVideos: Boolean
        get() = prefs.getBoolean("download_videos", false)
        set(value) = prefs.edit().putBoolean("download_videos", value).apply()

    /** Save pictures, icons, fonts and styles that live on other domains (CDNs). */
    var crossHostAssets: Boolean
        get() = prefs.getBoolean("cross_host_assets", true)
        set(value) = prefs.edit().putBoolean("cross_host_assets", value).apply()

    /** Refuse to start or resume a download unless connected to Wi-Fi/Ethernet. */
    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi_only", false)
        set(value) = prefs.edit().putBoolean("wifi_only", value).apply()

    /** Reader text zoom, in percent. */
    var readerScale: Int
        get() = prefs.getInt("reader_scale", 100).coerceIn(80, 200)
        set(value) = prefs.edit().putInt("reader_scale", value.coerceIn(80, 200)).apply()

    /** Reader page theme: original, light, sepia or dark. */
    var readerTheme: String
        get() = prefs.getString("reader_theme", ReaderThemeValue.ORIGINAL) ?: ReaderThemeValue.ORIGINAL
        set(value) = prefs.edit().putString("reader_theme", value).apply()

    fun lastPage(siteId: String): String =
        prefs.getString("read_page_$siteId", "").orEmpty()

    fun lastScroll(siteId: String): Int = prefs.getInt("read_scroll_$siteId", 0)

    fun saveReadingPosition(siteId: String, file: String, scroll: Int) {
        prefs.edit()
            .putString("read_page_$siteId", file)
            .putInt("read_scroll_$siteId", scroll.coerceAtLeast(0))
            .apply()
    }
}

/** Theme identifiers stored in settings and understood by the reader's style injection. */
object ReaderThemeValue {
    const val ORIGINAL = "original"
    const val LIGHT = "light"
    const val SEPIA = "sepia"
    const val DARK = "dark"
}
