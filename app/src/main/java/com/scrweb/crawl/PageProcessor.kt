package com.scrweb.crawl

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale

/**
 * Turns a remote HTML page into a self-contained, script-free document.
 * Links and resources are rewritten later by the crawler; this class only
 * cleans up markup that would either require JavaScript or show ads.
 */
object PageProcessor {

    private val adSelectors = listOf(
        ".adsbygoogle", ".advertisement", ".advertising", ".ad-container",
        ".ad-wrapper", ".ad-slot", ".ad-banner", ".ad_unit", ".adunit",
        ".sponsored", ".sponsored-content", ".promoted", ".newsletter-signup",
        ".cookie-banner", ".cookie-consent", ".gdpr", ".paywall",
        "[id^=div-gpt-ad]", "[id^=google_ads]", "[id^=ad-slot]", "[id^=ad_slot]",
        "[data-ad-slot]", "[data-ad-client]", "[aria-label=Advertisement]",
        "ins.adsbygoogle", "iframe[src*=ads]", "iframe[src*=doubleclick]"
    )

    fun parse(bytes: ByteArray, contentType: String?, baseUrl: String): Document {
        return Jsoup.parse(bytes.inputStream(), headerCharset(contentType), baseUrl)
    }

    private fun headerCharset(contentType: String?): String? {
        val value = contentType ?: return null
        val index = value.lowercase(Locale.US).indexOf("charset=")
        if (index < 0) return null
        return value.substring(index + 8)
            .trim()
            .trim('"', '\'')
            .substringBefore(';')
            .trim()
            .ifBlank { null }
    }

    fun prepare(doc: Document) {
        doc.select(
            "script, noscript, iframe, object, embed, ins, form, base, " +
                "link[rel=preload], link[rel=prefetch], link[rel=preconnect], " +
                "link[rel=dns-prefetch], link[rel=manifest], link[rel=modulepreload], " +
                "meta[http-equiv=refresh]"
        ).remove()

        for (selector in adSelectors) doc.select(selector).remove()

        for (element in doc.getAllElements()) {
            for (key in element.attributes().asList().map { it.key }) {
                val lowered = key.lowercase(Locale.US)
                if (lowered.startsWith("on") || lowered == "integrity" ||
                    lowered == "crossorigin" || lowered == "nonce" ||
                    lowered == "ping" || lowered == "srcdoc"
                ) {
                    element.removeAttr(key)
                }
            }
        }

        promoteLazyImages(doc)
        ensureViewport(doc)
        doc.head().appendElement("style").appendText(READABILITY_CSS)
    }

    private fun promoteLazyImages(doc: Document) {
        val lazyAttrs = listOf("data-src", "data-original", "data-lazy-src", "data-lazyload", "data-url", "data-img")
        doc.select("img").forEach { img ->
            val src = img.attr("src").trim()
            val looksLikePlaceholder = src.isEmpty() ||
                src.startsWith("data:image/gif") ||
                src.contains("blank.gif") ||
                src.contains("placeholder") ||
                src.contains("spacer.gif")
            if (looksLikePlaceholder) {
                for (attribute in lazyAttrs) {
                    val value = img.attr(attribute).trim()
                    if (value.isNotEmpty() && !value.startsWith("data:")) {
                        img.attr("src", value)
                        break
                    }
                }
            }
            img.removeAttr("loading")
        }
        doc.select("source").forEach { source ->
            if (source.attr("srcset").isBlank()) {
                for (attribute in listOf("data-srcset", "data-lazy-srcset")) {
                    val value = source.attr(attribute).trim()
                    if (value.isNotEmpty()) {
                        source.attr("srcset", value)
                        break
                    }
                }
            }
        }
    }

    private fun ensureViewport(doc: Document) {
        if (doc.select("meta[name=viewport]").isEmpty()) {
            doc.head().appendElement("meta")
                .attr("name", "viewport")
                .attr("content", "width=device-width, initial-scale=1")
        }
    }

    /**
     * Rewrites every url(...) and @import reference inside a CSS document.
     * The resolver returns null when a resource should be left untouched.
     */
    suspend fun rewriteCssUrls(css: String, resolver: suspend (String) -> String?): String {
        val withUrls = rewriteUrlFunctions(css, resolver)
        return rewriteImports(withUrls, resolver)
    }

    private suspend fun rewriteUrlFunctions(
        css: String,
        resolver: suspend (String) -> String?
    ): String {
        val regex = Regex("""url\(\s*(['"]?)([^'")]+)\1\s*\)""", RegexOption.IGNORE_CASE)
        val builder = StringBuilder(css.length)
        var last = 0
        for (match in regex.findAll(css)) {
            if (match.range.first < last) continue
            builder.append(css, last, match.range.first)
            val raw = match.groupValues[2].trim()
            val replacement = resolver(raw)
            if (replacement == null) {
                builder.append(css, match.range.first, match.range.last + 1)
            } else {
                builder.append("url(\"").append(replacement).append("\")")
            }
            last = match.range.last + 1
        }
        builder.append(css, last, css.length)
        return builder.toString()
    }

    private suspend fun rewriteImports(
        css: String,
        resolver: suspend (String) -> String?
    ): String {
        val regex = Regex("""@import\s+(['"])([^'"]+)\1""", RegexOption.IGNORE_CASE)
        val builder = StringBuilder(css.length)
        var last = 0
        for (match in regex.findAll(css)) {
            if (match.range.first < last) continue
            builder.append(css, last, match.range.first)
            val raw = match.groupValues[2].trim()
            val replacement = resolver(raw)
            if (replacement == null) {
                builder.append(css, match.range.first, match.range.last + 1)
            } else {
                builder.append("@import url(\"").append(replacement).append("\");")
            }
            last = match.range.last + 1
        }
        builder.append(css, last, css.length)
        return builder.toString()
    }

    /** Rewrites srcset="a.jpg 1x, b.jpg 2x" entries. */
    suspend fun rewriteSrcset(
        element: Element,
        attribute: String,
        resolver: suspend (String) -> String?
    ) {
        val raw = element.attr(attribute)
        if (raw.isBlank()) return
        val rewritten = raw.split(",").mapNotNull { part ->
            val trimmed = part.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val space = trimmed.indexOf(' ')
            val url = if (space > 0) trimmed.substring(0, space) else trimmed
            val descriptor = if (space > 0) trimmed.substring(space) else ""
            val resolved = resolver(url)
            if (resolved == null) trimmed else resolved + descriptor
        }
        element.attr(attribute, rewritten.joinToString(", "))
    }

    const val READABILITY_CSS = """
        img,video{max-width:100%!important;height:auto!important}
        pre,code{white-space:pre-wrap!important;word-wrap:break-word!important}
        body{overflow-x:hidden!important}
        .adsbygoogle,.advertisement,.ad-container,.ad-slot,.ad-banner,[id^=div-gpt-ad]{display:none!important}
    """
}
