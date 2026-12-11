package com.scrweb.crawl

import com.scrweb.data.IndexStore
import com.scrweb.data.SiteInfo
import com.scrweb.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.coroutineContext

data class CrawlOptions(
    val depth: Int = 2,
    val maxPages: Int = 200,
    val useSitemap: Boolean = true,
    val maxAssetBytes: Int = 20 * 1024 * 1024
)

data class CrawlProgress(
    val done: Int,
    val total: Int,
    val assets: Int,
    val bytes: Long,
    val currentUrl: String
)

/**
 * Breadth-first offline mirror. It fetches pages on the same host, saves a
 * cleaned copy of each HTML page plus every same-host image/style/font it
 * references, and rewrites links so the whole snapshot browses offline.
 */
class Crawler(
    private val index: IndexStore,
    private val options: CrawlOptions,
    private val onProgress: (CrawlProgress) -> Unit
) {
    private val http = Http()
    private val siteId = UUID.randomUUID().toString().replace("-", "").take(12)
    private val dir = index.siteDir(siteId).also { it.mkdirs() }

    private val visited = LinkedHashSet<String>()
    private val enqueued = LinkedHashSet<String>()
    private val queue = ArrayDeque<Pair<String, Int>>()

    private var pageCount = 0
    private var assetCount = 0
    private var totalBytes = 0L
    private var siteTitle = ""
    private var startUrl = ""
    private var host = ""
    private var startPageFile = ""
    private var lastPageUrl = ""
    private var lastPageFile = ""
    private val createdAt = System.currentTimeMillis()

    private val assetStore = AssetStore(http, dir, siteId, options.maxAssetBytes) { size ->
        assetCount++
        totalBytes += size
    }

    suspend fun crawl(rawUrl: String): SiteInfo = withContext(Dispatchers.IO) {
        val start = UrlTools.normalize(rawUrl)
            ?: throw IllegalArgumentException("That doesn't look like a web address.")
        host = UrlTools.hostOf(start)
            ?: throw IllegalArgumentException("Could not read the host name.")
        startUrl = start
        enqueue(start, 0)
        if (options.useSitemap) loadSitemap(start)

        while (queue.isNotEmpty() && pageCount < options.maxPages) {
            coroutineContext.ensureActive()
            val (url, depth) = queue.removeFirst()
            if (!visited.add(url)) continue
            report(url)
            try {
                processPage(url, depth)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A single broken page should not abort the whole site.
            }
            index.upsert(snapshot())
            delay(140)
        }

        if (pageCount == 0) {
            index.delete(siteId)
            throw IllegalStateException("Nothing could be downloaded. Check the address and your connection.")
        }

        val site = snapshot().copy(
            updatedAt = System.currentTimeMillis(),
            lastPageUrl = lastPageUrl.ifBlank { start },
            lastPageFile = lastPageFile.ifBlank { startPageFile }
        )
        index.upsert(site)
        report("")
        site
    }

    private fun report(currentUrl: String) {
        onProgress(
            CrawlProgress(
                done = pageCount,
                total = pageCount + queue.size,
                assets = assetCount,
                bytes = totalBytes,
                currentUrl = currentUrl
            )
        )
    }

    private fun snapshot(): SiteInfo = SiteInfo(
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
        lastPageFile = lastPageFile.ifBlank { startPageFile }
    )

    private fun enqueue(url: String, depth: Int): Boolean {
        if (depth > options.depth) return false
        val norm = UrlTools.normalize(url) ?: return false
        if (!UrlTools.isPageUrl(norm) || !UrlTools.sameSite(norm, startUrl)) return false
        if (visited.contains(norm) || enqueued.contains(norm)) return true
        if (visited.size + queue.size >= options.maxPages * 3) return false
        enqueued.add(norm)
        queue.addLast(norm to depth)
        return true
    }

    private suspend fun loadSitemap(start: String) {
        val parsed = start.toHttpUrlOrNull() ?: return
        val origin = "${parsed.scheme}://${parsed.host}"
        val candidates = listOf("$origin/sitemap.xml", "$origin/sitemap_index.xml", "$origin/wp-sitemap.xml")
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

    private suspend fun processPage(url: String, depth: Int) {
        val fetched = http.get(url) ?: return
        if (!fetched.isHtml) return

        val doc = PageProcessor.parse(fetched.bytes, fetched.contentType, fetched.url)
        PageProcessor.prepare(doc)

        if (siteTitle.isBlank()) siteTitle = pageTitle(doc, url)

        val localPageLinks = LinkedHashSet<String>()
        if (depth < options.depth) {
            doc.select("a[href], area[href]").forEach { element ->
                val absolute = absoluteUrl(element, "href", fetched.url) ?: return@forEach
                val norm = UrlTools.normalize(absolute) ?: return@forEach
                if (!UrlTools.isPageUrl(norm) || !UrlTools.sameSite(norm, startUrl)) return@forEach
                if (enqueue(norm, depth + 1)) localPageLinks.add(norm)
            }
        }

        processAssets(doc, fetched.url)

        doc.select("a[href], area[href]").forEach { element ->
            val absolute = absoluteUrl(element, "href", fetched.url) ?: return@forEach
            val norm = UrlTools.normalize(absolute) ?: return@forEach
            if (norm in localPageLinks || visited.contains(norm) || enqueued.contains(norm)) {
                element.attr("href", UrlTools.pageLocalUrl(siteId, norm))
                element.removeAttr("target")
                element.removeAttr("download")
            } else {
                element.attr("href", absolute)
                element.removeAttr("target")
            }
        }

        val fileName = UrlTools.pageFileName(url)
        val outFile = File(dir, fileName)
        outFile.writeText(doc.outerHtml(), Charsets.UTF_8)
        totalBytes += outFile.length()
        pageCount++
        if (startPageFile.isBlank()) startPageFile = fileName
        lastPageUrl = url
        lastPageFile = fileName
        report(url)
    }

    private fun absoluteUrl(element: Element, attribute: String, baseUrl: String): String? {
        val raw = element.attr(attribute).trim()
        if (raw.isEmpty()) return null
        val absolute = element.absUrl(attribute)
        return if (absolute.isNotBlank()) absolute else UrlTools.resolve(baseUrl, raw)
    }

    private suspend fun processAssets(doc: Document, pageUrl: String) {
        val resolved = HashMap<String, String>()

        val localFor: suspend (String) -> String? = { raw ->
            val absolute = UrlTools.resolve(pageUrl, raw)
            val norm = absolute?.let { UrlTools.normalize(it) }
            when {
                norm == null -> null
                !UrlTools.sameSite(norm, pageUrl) -> null
                UrlTools.isBlocked(norm) -> null
                else -> {
                    val cached = resolved[norm]
                    if (cached != null) {
                        cached
                    } else {
                        val saved = assetStore.save(norm)
                        if (saved == null) {
                            null
                        } else {
                            val local = UrlTools.assetLocalUrl(siteId, saved)
                            resolved[norm] = local
                            local
                        }
                    }
                }
            }
        }

        doc.select("link[rel~=(?i)stylesheet][href]").forEach { link ->
            val local = localFor(link.attr("href")) ?: return@forEach
            link.attr("href", local)
        }

        doc.select(
            "img[src], picture source[src], video[poster], input[type=image][src], " +
                "link[rel~=(?i)icon][href], link[rel=apple-touch-icon][href], audio[src], video[src]"
        ).forEach { element ->
            val attribute = when {
                element.hasAttr("poster") -> "poster"
                element.tagName() == "link" -> "href"
                else -> "src"
            }
            val local = localFor(element.attr(attribute)) ?: return@forEach
            element.attr(attribute, local)
        }

        doc.select("img[srcset], picture source[srcset]").forEach { element ->
            PageProcessor.rewriteSrcset(element, "srcset", localFor)
        }

        doc.select("[style*=url]").forEach { element ->
            val style = element.attr("style")
            val rewritten = PageProcessor.rewriteCssUrls(style, localFor)
            if (rewritten != style) element.attr("style", rewritten)
        }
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
}

/**
 * Downloads and stores one resource, rewriting CSS files as they are saved so
 * that fonts and background images referenced from stylesheets also work.
 */
private class AssetStore(
    private val http: Http,
    private val dir: File,
    private val siteId: String,
    private val maxBytes: Int,
    private val onSaved: (Long) -> Unit
) {
    private val saved = HashMap<String, String>()
    private val failed = HashSet<String>()

    suspend fun save(url: String, depth: Int = 0): String? {
        val norm = UrlTools.normalize(url) ?: return null
        saved[norm]?.let { return it }
        if (norm in failed) return null

        val fetched = http.get(norm, maxBytes) ?: run {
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
                if (!UrlTools.sameSite(nested, fetched.url) || UrlTools.isBlocked(nested)) {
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
}
