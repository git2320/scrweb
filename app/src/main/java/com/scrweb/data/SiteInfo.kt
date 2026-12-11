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
    val complete: Boolean = true
) {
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
            complete = o.optBoolean("complete", true)
        )
    }
}
