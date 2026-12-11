package com.scrweb.crawl

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.util.Locale

object UrlTools {

    const val LOCAL_DOMAIN = "appassets.androidplatform.net"

    private val trackingParams = setOf(
        "fbclid", "gclid", "gclsrc", "dclid", "msclkid", "yclid", "igshid",
        "mc_cid", "mc_eid", "ref", "ref_src", "referrer", "source", "s", "_ga", "_gl"
    )

    private val pageExtBlock = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "avif", "svg", "ico", "bmp", "css",
        "js", "mjs", "json", "xml", "pdf", "zip", "rar", "7z", "gz", "tar", "apk",
        "exe", "dmg", "mp3", "mp4", "m4a", "webm", "ogg", "wav", "mov", "avi",
        "mkv", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "epub", "torrent",
        "woff", "woff2", "ttf", "otf", "rss", "atom"
    )

    private val skipPathParts = listOf(
        "/wp-admin", "/wp-login", "/wp-json", "/xmlrpc.php", "/login",
        "/signin", "/signup", "/register", "/logout", "/cart", "/checkout",
        "/account", "/my-account", "/cdn-cgi/", "/search", "?replytocom="
    )

    private val blockedHostParts = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com",
        "adservice.google.com", "scorecardresearch.com", "quantserve.com",
        "outbrain.com", "taboola.com", "criteo.com", "connect.facebook.net",
        "hotjar.com", "clarity.ms", "ads-twitter.com", "adnxs.com",
        "rubiconproject.com", "pubmatic.com", "openx.net", "zedo.com",
        "adform.net", "smartadserver.com", "moatads.com", "casalemedia.com",
        "3lift.com", "sharethrough.com", "mgid.com", "revcontent.com",
        "popads.net", "propellerads.com", "onclickads.net", "amazon-adsystem.com"
    )

    private val knownExts = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "avif", "svg", "ico", "bmp", "css",
        "js", "mjs", "woff", "woff2", "ttf", "otf", "eot", "mp4", "webm",
        "m4a", "mp3", "ogg", "wav", "pdf"
    )

    /** Normalises a user supplied address and drops tracking parameters. */
    fun normalize(raw: String): String? {
        var input = raw.trim()
        if (input.isEmpty()) return null
        if (input.startsWith("//")) input = "https:$input"
        if (!input.contains("://")) input = "https://$input"
        val parsed = input.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null

        val builder = parsed.newBuilder().fragment(null)
        val keep = parsed.queryParameterNames.filterNot { name ->
            val lowered = name.lowercase(Locale.US)
            lowered.startsWith("utm_") || lowered in trackingParams
        }
        builder.query(null)
        keep.forEach { name ->
            parsed.queryParameterValues(name).forEach { value ->
                builder.addQueryParameter(name, value)
            }
        }
        return builder.build().toString()
    }

    fun hostOf(url: String): String? = url.toHttpUrlOrNull()?.host

    fun sameSite(a: String, b: String): Boolean {
        val hostA = hostOf(a) ?: return false
        val hostB = hostOf(b) ?: return false
        return stripWww(hostA) == stripWww(hostB)
    }

    private fun stripWww(host: String): String = host.removePrefix("www.")

    fun isHttp(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    /** Resolves a possibly relative reference against the page or stylesheet URL. */
    fun resolve(base: String, ref: String): String? {
        if (ref.isBlank()) return null
        val lowered = ref.lowercase(Locale.US)
        if (lowered.startsWith("data:") || lowered.startsWith("javascript:") ||
            lowered.startsWith("mailto:") || lowered.startsWith("tel:") ||
            lowered.startsWith("blob:") || lowered.startsWith("#")
        ) return null
        val baseUrl = base.toHttpUrlOrNull() ?: return null
        return try {
            baseUrl.resolve(ref)?.toString()
        } catch (_: Exception) {
            null
        }
    }

    fun hashName(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        val sb = StringBuilder(32)
        digest.take(16).forEach { byte -> sb.append(String.format(Locale.US, "%02x", byte.toInt() and 0xff)) }
        return sb.toString()
    }

    fun pageFileName(url: String): String = hashName(url) + ".html"

    fun pageLocalUrl(siteId: String, url: String): String =
        "https://$LOCAL_DOMAIN/site/$siteId/${pageFileName(url)}"

    fun assetLocalUrl(siteId: String, fileName: String): String =
        "https://$LOCAL_DOMAIN/site/$siteId/$fileName"

    fun isPageUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        val path = parsed.encodedPath.lowercase(Locale.US)
        val ext = path.substringAfterLast('/', "").substringAfterLast('.', "")
        if (ext.isNotEmpty() && ext in pageExtBlock) return false
        val query = parsed.query?.let { "?$it" } ?: ""
        val full = (parsed.encodedPath + query).lowercase(Locale.US)
        if (skipPathParts.any { full.contains(it) }) return false
        return true
    }

    fun isBlocked(url: String): Boolean {
        val host = hostOf(url)?.lowercase(Locale.US) ?: return true
        return blockedHostParts.any { blocked -> host == blocked || host.endsWith(".$blocked") }
    }

    fun extFor(url: String, contentType: String?): String {
        val path = url.substringBefore('#').substringBefore('?')
        val fromUrl = path.substringAfterLast('/', "").substringAfterLast('.', "").lowercase(Locale.US)
        if (fromUrl in knownExts) return fromUrl
        val mime = (contentType ?: "").lowercase(Locale.US)
        return when {
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            mime.contains("png") -> "png"
            mime.contains("gif") -> "gif"
            mime.contains("webp") -> "webp"
            mime.contains("avif") -> "avif"
            mime.contains("svg") -> "svg"
            mime.contains("icon") -> "ico"
            mime.contains("css") -> "css"
            mime.contains("javascript") || mime.contains("ecmascript") -> "js"
            mime.contains("woff2") -> "woff2"
            mime.contains("woff") -> "woff"
            mime.contains("opentype") -> "otf"
            mime.contains("truetype") -> "ttf"
            mime.contains("pdf") -> "pdf"
            mime.contains("mp4") -> "mp4"
            mime.contains("webm") -> "webm"
            mime.contains("mpeg") && mime.contains("audio") -> "mp3"
            mime.contains("ogg") -> "ogg"
            else -> "bin"
        }
    }
}
