package com.scrweb.crawl

import com.scrweb.data.IndexStore
import com.scrweb.data.PageRecord
import com.scrweb.data.SearchStore
import com.scrweb.data.SiteInfo
import com.scrweb.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

data class CrawlOptions(
    val depth: Int = 2,
    val maxPages: Int = 200,
    val useSitemap: Boolean = true,
    val maxAssetBytes: Int = 20 * 1024 * 1024,
    val downloadVideos: Boolean = false,
    val allowExternalAssets: Boolean = true
)

data class CrawlProgress(
    val done: Int,
    val total: Int,
    val assets: Int,
    val bytes: Long,
    val currentUrl: String
)

private const val PAGE_WORKERS = 3
private const val ASSET_CONCURRENCY = 6
private const val PAGE_DELAY_MS = 120L

/**
 * Parallel, resumable offline mirror.
 *
 * A small pool of workers fetches pages concurrently, and every page's assets
 * (pictures, stylesheets, fonts) are fetched in parallel too. The queue, the
 * set of finished URLs and all counters are written to [CrawlStateStore] after
 * each page, so a cancelled or killed crawl can be resumed later.
 */
class Crawler(
    private val index: IndexStore,
    initialOptions: CrawlOptions,
    private val onProgress: (CrawlProgress) -> Unit,
    private val resumingSiteId: String? = null
) {
    private var options: CrawlOptions = initialOptions
    private val siteId: String = resumingSiteId
        ?: UUID.randomUUID().toString().replace("-", "").take(12)
    private val dir = index.siteDir(siteId).also { it.mkdirs() }
    private val stateStore = CrawlStateStore(dir)
    private val searchStore = SearchStore(dir)
    private val http = Http()
    private var createdAt = System.currentTimeMillis()

    private val lock = Any()
    private val queue = ArrayDeque<QueuedPage>()
    private val visited = LinkedHashSet<String>()
    private val enqueued = LinkedHashSet<String>()
    private val inFlight = LinkedHashMap<String, Int>()

    private var pageCount = 0
    private var assetCount = 0
    private var totalBytes = 0L
    private var wordCount = 0
    private var siteTitle = ""
    private var startUrl = ""
    private var host = ""
    private var startPageFile = ""
    private var lastPageUrl = ""
    private var lastPageFile = ""
    private var completed = false
    private var dropped = false

    private val assetStore = AssetStore(
        http,
        dir,
        siteId,
        initialOptions.maxAssetBytes,
        initialOptions.downloadVideos,
        initialOptions.allowExternalAssets
    ) { size ->
        synchronized(lock) {
            assetCount++
            totalBytes += size
        }
    }

    suspend fun crawl(rawUrl: String?): SiteInfo = withContext(Dispatchers.IO) {
        if (resumingSiteId != null) {
            restore()
        } else {
            val start = UrlTools.normalize(rawUrl.orEmpty())
                ?: throw IllegalArgumentException("That doesn't look like a web address.")
            host = UrlTools.hostOf(start)
                ?: throw IllegalArgumentException("Could not read the host name.")
            startUrl = start
            enqueue(start, 0)
            if (options.useSitemap) loadSitemap(start)
        }

        try {
            val workers = minOf(PAGE_WORKERS, options.maxPages).coerceAtLeast(1)
            coroutineScope {
                repeat(workers) { launch { pageWorker() } }
            }

            if (pageCount == 0 && queue.isEmpty()) {
                dropped = true
                index.delete(siteId)
                dir.deleteRecursively()
                throw IllegalStateException(
                    "Nothing could be downloaded. Check the address and your connection."
                )
            }

            val site = finalize()
            report("")
            site
        } finally {
            if (!completed && !dropped) persist(false)
        }
    }

    private fun restore() {
        val state = stateStore.load()
            ?: throw IllegalStateException("This download has no saved state to resume.")
        if (state.startUrl.isBlank()) {
            throw IllegalStateException("This download has no saved state to resume.")
        }
        options = CrawlOptions(
            depth = state.depth,
            maxPages = state.maxPages,
            useSitemap = state.useSitemap,
            downloadVideos = state.downloadVideos,
            allowExternalAssets = state.allowExternalAssets
        )
        startUrl = state.startUrl
        host = state.host
        siteTitle = state.title
        createdAt = state.createdAt
        pageCount = state.pageCount
        assetCount = state.assetCount
        totalBytes = state.bytes
        wordCount = state.wordCount
        startPageFile = state.startPageFile
        lastPageUrl = state.lastPageUrl
        lastPageFile = state.lastPageFile

        synchronized(lock) {
            state.visited.forEach { visited.add(it) }
            state.queue.forEach { page ->
                if (!visited.contains(page.url) && !enqueued.contains(page.url)) {
                    enqueued.add(page.url)
                    queue.addLast(page)
                }
            }
        }
    }

    private suspend fun pageWorker() {
        while (true) {
            coroutineContext.ensureActive()
            val task = takeNext() ?: break
            report(task.url)
            var saved = false
            var fileName: String? = null
            try {
                fileName = processPage(task.url, task.depth)
                saved = fileName != null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A single broken page should not abort the whole site.
            }
            finishTask(task.url, saved, fileName)
            persist(false)
            delay(PAGE_DELAY_MS)
        }
    }

    private fun takeNext(): QueuedPage? = synchronized(lock) {
        if (pageCount + inFlight.size >= options.maxPages) return null
        if (queue.isEmpty()) return null
        val next = queue.removeFirst()
        enqueued.remove(next.url)
        inFlight[next.url] = next.depth
        next
    }

    private fun finishTask(url: String, saved: Boolean, fileName: String?) = synchronized(lock) {
        inFlight.remove(url)
        if (saved) {
            visited.add(url)
            pageCount++
            lastPageUrl = url
            if (fileName != null) {
                lastPageFile = fileName
                if (url == startUrl) startPageFile = fileName
            }
        }
    }

    private fun enqueue(url: String, depth: Int): Boolean {
        if (depth > options.depth) return false
        val norm = UrlTools.normalize(url) ?: return false
        if (!UrlTools.isPageUrl(norm) || !UrlTools.sameSite(norm, startUrl)) return false
        synchronized(lock) {
            if (visited.contains(norm) || enqueued.contains(norm) || inFlight.containsKey(norm)) {
                return true
            }
            if (visited.size + queue.size + inFlight.size >= options.maxPages * 3) {
                return false
            }
            enqueued.add(norm)
            queue.addLast(QueuedPage(norm, depth))
            return true
        }
    }

    private suspend fun loadSitemap(start: String) {
        val parsed = start.toHttpUrlOrNull() ?: return
        val origin = "${parsed.scheme}://${parsed.host}"
        val candidates = listOf(
            "$origin/sitemap.xml",
            "$origin/sitemap_index.xml",
            "$origin/wp-sitemap.xml"
        )
        val locRegex = Regex("""<loc>\s*([^<\s]+)\s*</loc>""", RegexOption.IGNORE_CASE)

        for (candidate in candidates) {
            val fetched = http.get(candidate, 4 * 1024 * 1024) ?: continue
            val text = String(fetched.bytes, Charsets.UTF_8)
            val locs = locRegex.findAll(text).map { it.groupValues[1].trim() }.toList()
            if (locs.isEmpty()) continue

            if (text.contains("<sitemapindex", ignoreCase = true)) {
                for (child in locs.take(6)) {
                    val childFetched = http.get(child, 4 * 1024 * 1024) ?: continue
                    val childText = String(childFetched.bytes, Charsets.UTF_8)
                    locRegex.findAll(childText).forEach { match ->
                        enqueue(match.groupValues[1].trim(), 0)
                    }
                }
            } else {
                locs.forEach { enqueue(it, 0) }
            }
            return
        }
    }

    private suspend fun processPage(url: String, depth: Int): String? {
        val fetched = http.get(url) ?: return null
        if (!fetched.isHtml) return null

        val doc = PageProcessor.parse(fetched.bytes, fetched.contentType, fetched.url)
        PageProcessor.prepare(doc)

        val title = pageTitle(doc, url)
        if (siteTitle.isBlank()) {
            synchronized(lock) {
                if (siteTitle.isBlank()) siteTitle = title
            }
        }

        if (depth < options.depth) {
            doc.select("a[href], area[href]").forEach { element ->
                val absolute = absoluteUrl(element, "href", fetched.url) ?: return@forEach
                val norm = UrlTools.normalize(absolute) ?: return@forEach
                if (!UrlTools.isPageUrl(norm) || !UrlTools.sameSite(norm, startUrl)) {
                    return@forEach
                }
                enqueue(norm, depth + 1)
            }
        }

        processAssets(doc, fetched.url)

        doc.select("a[href], area[href]").forEach { element ->
            val absolute = absoluteUrl(element, "href", fetched.url) ?: return@forEach
            val norm = UrlTools.normalize(absolute) ?: return@forEach
            val local = synchronized(lock) {
                visited.contains(norm) || enqueued.contains(norm) || inFlight.containsKey(norm)
            }
            if (local) {
                element.attr("href", UrlTools.pageLocalUrl(siteId, norm))
            } else {
                element.attr("href", absolute)
            }
            element.removeAttr("target")
            element.removeAttr("download")
        }

        val fileName = UrlTools.pageFileName(url)
        val outFile = File(dir, fileName)
        outFile.writeText(doc.outerHtml(), Charsets.UTF_8)

        val text = doc.body()?.text().orEmpty()
        searchStore.append(
            PageRecord(url = url, file = fileName, title = title, text = text)
        )

        synchronized(lock) {
            totalBytes += outFile.length()
            if (text.isNotBlank()) wordCount += text.count { it == ' ' } + 1
        }
        return fileName
    }

    private suspend fun processAssets(doc: Document, pageUrl: String) {
        val candidates = LinkedHashSet<String>()

        fun add(raw: String) {
            val absolute = UrlTools.resolve(pageUrl, raw) ?: return
            val norm = UrlTools.normalize(absolute) ?: return
            if (UrlTools.isBlocked(norm)) return
            if (!options.allowExternalAssets && !UrlTools.sameSite(norm, pageUrl)) return
            candidates.add(norm)
        }

        val imageSelector =
            "img[src], picture source[src], video[poster], input[type=image][src], " +
                "link[rel~=(?i)icon][href], link[rel=apple-touch-icon][href]"
        val mediaSelector = "video[src], audio[src], video source[src], audio source[src]"

        doc.select("link[rel~=(?i)stylesheet][href]").forEach { add(it.attr("href")) }
        doc.select(imageSelector).forEach { element ->
            add(element.attr(attributeFor(element)))
        }
        if (options.downloadVideos) {
            doc.select(mediaSelector).forEach { element ->
                add(element.attr(attributeFor(element)))
            }
        }
        doc.select("img[srcset], picture source[srcset]").forEach { element ->
            srcsetUrls(element.attr("srcset")).forEach { add(it) }
        }
        doc.select("[style*=url]").forEach { element ->
            cssUrls(element.attr("style")).forEach { add(it) }
        }

        if (candidates.isEmpty()) return

        val resolved = ConcurrentHashMap<String, String>()
        coroutineScope {
            candidates.map { normalized ->
                async {
                    val fileName = assetStore.save(normalized) ?: return@async
                    resolved[normalized] = UrlTools.assetLocalUrl(siteId, fileName)
                }
            }.awaitAll()
        }

        val resolver: (String) -> String? = resolver@ { raw ->
            val absolute = UrlTools.resolve(pageUrl, raw) ?: return@resolver null
            val norm = UrlTools.normalize(absolute) ?: return@resolver null
            resolved[norm]
        }

        doc.select("link[rel~=(?i)stylesheet][href]").forEach { link ->
            val local = resolver(link.attr("href")) ?: return@forEach
            link.attr("href", local)
        }
        doc.select(imageSelector).forEach { element ->
            val attribute = attributeFor(element)
            val local = resolver(element.attr(attribute)) ?: return@forEach
            element.attr(attribute, local)
        }
        if (options.downloadVideos) {
            doc.select(mediaSelector).forEach { element ->
                val attribute = attributeFor(element)
                val local = resolver(element.attr(attribute)) ?: return@forEach
                element.attr(attribute, local)
            }
        }
        doc.select("img[srcset], picture source[srcset]").forEach { element ->
            PageProcessor.rewriteSrcset(element, "srcset") { raw -> resolver(raw) }
        }
        doc.select("[style*=url]").forEach { element ->
            val style = element.attr("style")
            val rewritten = PageProcessor.rewriteCssUrls(style) { raw -> resolver(raw) }
            if (rewritten != style) element.attr("style", rewritten)
        }
    }

    private fun attributeFor(element: Element): String = when {
        element.hasAttr("poster") -> "poster"
        element.tagName() == "link" -> "href"
        else -> "src"
    }

    private fun srcsetUrls(raw: String): List<String> = raw.split(",").mapNotNull { part ->
        val trimmed = part.trim()
        if (trimmed.isEmpty()) null else trimmed.substringBefore(' ')
    }

    private fun cssUrls(css: String): List<String> =
        cssUrlRegex.findAll(css).map { it.groupValues[2].trim() }.toList()

    private fun absoluteUrl(element: Element, attribute: String, baseUrl: String): String? {
        val raw = element.attr(attribute).trim()
        if (raw.isEmpty()) return null
        val absolute = element.absUrl(attribute)
        return if (absolute.isNotBlank()) absolute else UrlTools.resolve(baseUrl, raw)
    }

    private fun pageTitle(doc: Document, url: String): String {
        val og = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
        val title = doc.title().trim()
        val heading = doc.selectFirst("h1")?.text()?.trim()
        return sequenceOf(og, title, heading)
            .filterNotNull()
            .firstOrNull { it.isNotBlank() }
            ?: UrlTools.hostOf(url)
            ?: url
    }

    private fun report(currentUrl: String) {
        val progress = synchronized(lock) {
            CrawlProgress(
                done = pageCount,
                total = pageCount + queue.size + inFlight.size,
                assets = assetCount,
                bytes = totalBytes,
                currentUrl = currentUrl
            )
        }
        onProgress(progress)
    }

    private fun persist(complete: Boolean) {
        synchronized(lock) {
            val pending = ArrayList<QueuedPage>(queue.size + inFlight.size)
            pending.addAll(queue)
            inFlight.forEach { (url, depth) -> pending.add(QueuedPage(url, depth)) }
            val stillVisited = visited.filterNot { inFlight.containsKey(it) }

            stateStore.save(
                CrawlState(
                    startUrl = startUrl,
                    host = host,
                    title = siteTitle,
                    createdAt = createdAt,
                    depth = options.depth,
                    maxPages = options.maxPages,
                    useSitemap = options.useSitemap,
                    downloadVideos = options.downloadVideos,
                    allowExternalAssets = options.allowExternalAssets,
                    queue = pending,
                    visited = stillVisited,
                    pageCount = pageCount,
                    assetCount = assetCount,
                    bytes = totalBytes,
                    wordCount = wordCount,
                    startPageFile = startPageFile,
                    lastPageUrl = lastPageUrl.ifBlank { startUrl },
                    lastPageFile = lastPageFile
                )
            )
            index.upsert(snapshot(complete))
        }
    }

    private fun finalize(): SiteInfo = synchronized(lock) {
        stateStore.clear()
        searchStore.markComplete()
        val site = snapshot(true)
        index.upsert(site)
        completed = true
        site
    }

    private fun snapshot(complete: Boolean): SiteInfo = SiteInfo(
        id = siteId,
        startUrl = startUrl,
        title = siteTitle.ifBlank { host },
        host = host,
        createdAt = createdAt,
        updatedAt = System.currentTimeMillis(),
        pageCount = pageCount,
        assetCount = assetCount,
        bytes = totalBytes,
        startPageFile = startPageFile,
        lastPageUrl = lastPageUrl.ifBlank { startUrl },
        lastPageFile = lastPageFile.ifBlank { startPageFile },
        complete = complete,
        wordCount = wordCount
    )

    private companion object {
        val cssUrlRegex = Regex("""url\(\s*(['"]?)([^'")]+)\1\s*\)""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Downloads and stores resources. HTTP fetches are bounded by a global
 * semaphore; CSS files are rewritten while saving so nested fonts and
 * background images are saved too.
 */
private class AssetStore(
    private val http: Http,
    private val dir: File,
    private val siteId: String,
    private val maxBytes: Int,
    private val downloadVideos: Boolean,
    private val allowExternalAssets: Boolean,
    private val onSaved: (Long) -> Unit
) {
    private val saved = ConcurrentHashMap<String, String>()
    private val failed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val limit = Semaphore(ASSET_CONCURRENCY)

    suspend fun save(url: String, depth: Int = 0): String? {
        val norm = UrlTools.normalize(url) ?: return null
        saved[norm]?.let { return it }
        if (failed.contains(norm)) return null
        if (!downloadVideos && isMediaUrl(norm)) {
            failed.add(norm)
            return null
        }

        val fetched = limit.withPermit { http.get(norm, maxBytes) } ?: run {
            failed.add(norm)
            return null
        }

        if (!downloadVideos && (fetched.mime.startsWith("video/") || fetched.mime.startsWith("audio/"))) {
            failed.add(norm)
            return null
        }

        val isCss = (fetched.mime.contains("css") ||
            norm.substringBefore('?').lowercase(Locale.US).endsWith(".css")) && depth < 3

        if (fetched.mime.contains("html") && !isCss) {
            failed.add(norm)
            return null
        }

        var data = fetched.bytes
        if (isCss) {
            val css = String(data, Charsets.UTF_8)
            val rewritten = PageProcessor.rewriteCssUrls(css) { raw ->
                val absolute = UrlTools.resolve(fetched.url, raw) ?: return@rewriteCssUrls null
                val nested = UrlTools.normalize(absolute) ?: return@rewriteCssUrls null
                val sameHost = UrlTools.sameSite(nested, fetched.url)
                if (UrlTools.isBlocked(nested) || (!sameHost && !allowExternalAssets)) {
                    null
                } else {
                    save(nested, depth + 1)?.let { UrlTools.assetLocalUrl(siteId, it) }
                }
            }
            data = rewritten.toByteArray(Charsets.UTF_8)
        }

        val extension = UrlTools.extFor(norm, fetched.contentType)
        val fileName = UrlTools.hashName(norm) + "." + extension
        return try {
            File(dir, fileName).writeBytes(data)
            saved[norm] = fileName
            onSaved(data.size.toLong())
            fileName
        } catch (_: Exception) {
            failed.add(norm)
            null
        }
    }

    private fun isMediaUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return mediaExtensions.any { path.endsWith(it) }
    }

    private companion object {
        val mediaExtensions = listOf(
            ".mp4", ".webm", ".mov", ".m4v", ".avi", ".mkv",
            ".mp3", ".m4a", ".ogg", ".oga", ".wav", ".flac", ".aac", ".opus"
        )
    }
}
