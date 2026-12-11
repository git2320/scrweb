package com.scrweb.crawl

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class QueuedPage(val url: String, val depth: Int) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("url", url)
        put("depth", depth)
    }

    companion object {
        fun fromJson(o: JSONObject): QueuedPage =
            QueuedPage(o.optString("url"), o.optInt("depth"))
    }
}

/**
 * The full state of an unfinished crawl. Saved after every page so a download
 * can be paused (cancelled, app killed) and continued later without re-fetching
 * pages that are already on disk.
 */
data class CrawlState(
    val startUrl: String,
    val host: String,
    val title: String,
    val createdAt: Long,
    val depth: Int,
    val maxPages: Int,
    val useSitemap: Boolean,
    val downloadVideos: Boolean,
    val allowExternalAssets: Boolean,
    val queue: List<QueuedPage>,
    val visited: List<String>,
    val pageCount: Int,
    val assetCount: Int,
    val bytes: Long,
    val wordCount: Int,
    val startPageFile: String,
    val lastPageUrl: String,
    val lastPageFile: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("startUrl", startUrl)
        put("host", host)
        put("title", title)
        put("createdAt", createdAt)
        put("depth", depth)
        put("maxPages", maxPages)
        put("useSitemap", useSitemap)
        put("downloadVideos", downloadVideos)
        put("allowExternalAssets", allowExternalAssets)
        put("queue", JSONArray().apply { queue.forEach { put(it.toJson()) } })
        put("visited", JSONArray(visited))
        put("pageCount", pageCount)
        put("assetCount", assetCount)
        put("bytes", bytes)
        put("wordCount", wordCount)
        put("startPageFile", startPageFile)
        put("lastPageUrl", lastPageUrl)
        put("lastPageFile", lastPageFile)
    }

    companion object {
        fun fromJson(o: JSONObject): CrawlState {
            val queueArray = o.optJSONArray("queue") ?: JSONArray()
            val queue = buildList {
                for (i in 0 until queueArray.length()) {
                    val item = queueArray.optJSONObject(i) ?: continue
                    val url = item.optString("url")
                    if (url.isNotBlank()) add(QueuedPage(url, item.optInt("depth")))
                }
            }
            val visitedArray = o.optJSONArray("visited") ?: JSONArray()
            val visited = buildList {
                for (i in 0 until visitedArray.length()) {
                    val url = visitedArray.optString(i)
                    if (url.isNotBlank()) add(url)
                }
            }
            return CrawlState(
                startUrl = o.optString("startUrl"),
                host = o.optString("host"),
                title = o.optString("title"),
                createdAt = o.optLong("createdAt"),
                depth = o.optInt("depth", 2).coerceIn(1, 4),
                maxPages = o.optInt("maxPages", 200).coerceIn(1, 2000),
                useSitemap = o.optBoolean("useSitemap", true),
                downloadVideos = o.optBoolean("downloadVideos", false),
                allowExternalAssets = o.optBoolean("allowExternalAssets", true),
                queue = queue,
                visited = visited,
                pageCount = o.optInt("pageCount"),
                assetCount = o.optInt("assetCount"),
                bytes = o.optLong("bytes"),
                wordCount = o.optInt("wordCount"),
                startPageFile = o.optString("startPageFile"),
                lastPageUrl = o.optString("lastPageUrl"),
                lastPageFile = o.optString("lastPageFile")
            )
        }
    }
}

class CrawlStateStore(siteDir: File) {

    private val dir = siteDir
    private val file = File(siteDir, "crawl_state.json")

    fun exists(): Boolean = file.isFile

    fun load(): CrawlState? = try {
        if (!file.isFile) null else CrawlState.fromJson(JSONObject(file.readText()))
    } catch (_: Exception) {
        null
    }

    fun save(state: CrawlState) {
        try {
            dir.mkdirs()
            val text = state.toJson().toString()
            val tmp = File(dir, "crawl_state.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        } catch (_: Exception) {
            // A failed state write must never break an active download.
        }
    }

    fun clear() {
        try {
            file.delete()
        } catch (_: Exception) {
            // ignored
        }
    }
}
