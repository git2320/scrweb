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
}
