package com.scrweb.data

import org.jsoup.Jsoup
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** One indexed article/page inside a saved site. */
data class PageRecord(
    val url: String,
    val file: String,
    val title: String,
    val text: String
)

/** A search result shown on the home screen. */
data class SearchHit(
    val siteId: String,
    val siteTitle: String,
    val file: String,
    val url: String,
    val title: String,
    val snippet: String,
    val score: Int
)

/**
 * Append-only full-text index for one saved site. Each finished page is one
 * JSON line, so adding a page never rewrites the whole index, and a partially
 * saved site can still be searched.
 */
class SearchStore(private val siteDir: File) {

    private val file = File(siteDir, "search.jsonl")
    private val completeMarker = File(siteDir, "search.complete")

    fun append(record: PageRecord) {
        val line = try {
            JSONObject().apply {
                put("url", record.url)
                put("file", record.file)
                put("title", record.title)
                put("text", record.text.take(MAX_TEXT_CHARS))
            }.toString()
        } catch (_: Exception) {
            return
        }
        synchronized(LOCK) {
            try {
                file.parentFile?.mkdirs()
                file.appendText(line + "\n", Charsets.UTF_8)
            } catch (_: Exception) {
                // Search is a convenience; never break a download over it.
            }
        }
    }

    fun pages(): List<PageRecord> = synchronized(LOCK) {
        if (!file.isFile) return emptyList()
        val byFile = LinkedHashMap<String, PageRecord>()
        try {
            file.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                runCatching {
                    val o = JSONObject(line)
                    val url = o.optString("url")
                    val pageFile = o.optString("file")
                    if (pageFile.isBlank()) return@runCatching
                    byFile[pageFile] = PageRecord(
                        url = url,
                        file = pageFile,
                        title = o.optString("title").ifBlank { url },
                        text = o.optString("text")
                    )
                }
            }
        } catch (_: Exception) {
            // Return whatever was parsed before the error.
        }
        byFile.values.toList()
    }

    fun urlForFile(fileName: String): String? =
        pages().firstOrNull { it.file == fileName }?.url?.takeIf { it.isNotBlank() }

    /** Marks the index as finished so searches never rescan the saved HTML. */
    fun markComplete() {
        try {
            completeMarker.writeText("1")
        } catch (_: Exception) {
            // ignored
        }
    }

    /**
     * Builds an index for sites saved by older versions of the app by reading
     * their saved HTML once. New downloads are indexed while downloading.
     */
    fun backfillIfNeeded(): List<PageRecord> {
        val existing = pages()
        if (completeMarker.isFile) return existing

        val knownFiles = existing.map { it.file }.toHashSet()
        val htmlFiles = siteDir.listFiles { entry ->
            entry.isFile && entry.extension.equals("html", true)
        } ?: return existing

        for (html in htmlFiles) {
            if (!knownFiles.add(html.name)) continue
            val doc = runCatching { Jsoup.parse(html.readText()) }.getOrNull() ?: continue
            val title = doc.title().ifBlank { html.name }
            append(
                PageRecord(
                    url = "",
                    file = html.name,
                    title = title,
                    text = doc.body()?.text().orEmpty()
                )
            )
        }
        markComplete()
        return pages()
    }

    private companion object {
        const val MAX_TEXT_CHARS = 40_000
        val LOCK = Any()
    }
}

object SiteSearch {

    fun search(
        sites: List<SiteInfo>,
        siteDir: (String) -> File,
        rawQuery: String,
        limit: Int = 40
    ): List<SearchHit> {
        val terms = rawQuery.trim()
            .lowercase(Locale.US)
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
            .distinct()
        if (terms.isEmpty()) return emptyList()

        val hits = ArrayList<SearchHit>()
        for (site in sites) {
            val pages = try {
                SearchStore(siteDir(site.id)).backfillIfNeeded()
            } catch (_: Exception) {
                continue
            }
            for (page in pages) {
                val titleLower = page.title.lowercase(Locale.US)
                val textLower = page.text.lowercase(Locale.US)
                var score = 0
                var matchesAll = true
                for (term in terms) {
                    val inTitle = countOccurrences(titleLower, term)
                    val inText = countOccurrences(textLower, term)
                    if (inTitle == 0 && inText == 0) {
                        matchesAll = false
                        break
                    }
                    score += inTitle * 4 + inText
                }
                if (!matchesAll) continue

                val snippet = buildSnippet(page.text, textLower, terms.first())
                hits.add(
                    SearchHit(
                        siteId = site.id,
                        siteTitle = site.displayTitle,
                        file = page.file,
                        url = page.url,
                        title = page.title,
                        snippet = snippet,
                        score = score
                    )
                )
            }
        }
        return hits.sortedByDescending { it.score }.take(limit)
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0 && count < 50) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    private fun buildSnippet(text: String, textLower: String, term: String): String {
        val compact = text.replace(Regex("\\s+"), " ").trim()
        if (compact.isEmpty()) return ""
        val lowerCompact = compact.lowercase(Locale.US)
        val found = lowerCompact.indexOf(term)
        if (found < 0) return compact.take(160).let { if (compact.length > 160) "$it…" else it }
        val start = (found - 70).coerceAtLeast(0)
        val end = (found + term.length + 140).coerceAtMost(compact.length)
        return buildString {
            if (start > 0) append("…")
            append(compact, start, end)
            if (end < compact.length) append("…")
        }
    }
}
