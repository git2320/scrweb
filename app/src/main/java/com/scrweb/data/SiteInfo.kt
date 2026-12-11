package com.scrweb.data

import org.json.JSONObject

/**
 * One saved snapshot of a website.
 */
data class SiteInfo(
    val id: String,
    val startUrl: String,
    val title: String,
    val host: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pageCount: Int,
    val assetCount: Int,
    val bytes: Long,
    val startPageFile: String,
    val lastPageUrl: String,
    val lastPageFile: String,
    val complete: Boolean = true,
    val customTitle: String = "",
    val wordCount: Int = 0
) {
    /** Title shown in lists; a user-chosen name wins over the scraped title. */
    val displayTitle: String
        get() = customTitle.ifBlank { title }

    /** Rough reading time for the whole saved site, at 220 words per minute. */
    val readingMinutes: Int
        get() = if (wordCount <= 0) 0 else (wordCount / 220).coerceAtLeast(1)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("startUrl", startUrl)
        put("title", title)
        put("host", host)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("pageCount", pageCount)
        put("assetCount", assetCount)
        put("bytes", bytes)
        put("startPageFile", startPageFile)
        put("lastPageUrl", lastPageUrl)
        put("lastPageFile", lastPageFile)
        put("complete", complete)
        put("customTitle", customTitle)
        put("wordCount", wordCount)
    }

    companion object {
        fun fromJson(o: JSONObject): SiteInfo = SiteInfo(
            id = o.optString("id"),
            startUrl = o.optString("startUrl"),
            title = o.optString("title"),
            host = o.optString("host"),
            createdAt = o.optLong("createdAt"),
            updatedAt = o.optLong("updatedAt"),
            pageCount = o.optInt("pageCount"),
            assetCount = o.optInt("assetCount"),
            bytes = o.optLong("bytes"),
            startPageFile = o.optString("startPageFile"),
            lastPageUrl = o.optString("lastPageUrl"),
            lastPageFile = o.optString("lastPageFile"),
            complete = o.optBoolean("complete", true),
            customTitle = o.optString("customTitle"),
            wordCount = o.optInt("wordCount")
        )
    }
}
