package com.scrweb.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import com.scrweb.crawl.UrlTools
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.URLConnection
import java.util.Locale

/**
 * Serves saved files from the app's private storage through the secure
 * appassets origin so that relative links, images and styles keep working.
 *
 * HTML pages get the current reading theme injected while they are served, so
 * changing font size or theme never touches the saved files on disk.
 */
class LocalPathHandler(
    private val root: File,
    private val siteId: String,
    private val styleProvider: () -> String = { "" }
) : WebViewAssetLoader.PathHandler {

    override fun handle(path: String): WebResourceResponse? {
        var relative = path.replace('\\', '/')
        val prefix = "/site/$siteId/"
        if (relative.startsWith(prefix)) relative = relative.removePrefix(prefix)
        relative = relative.trimStart('/')

        val canonicalRoot = try {
            root.canonicalFile
        } catch (_: Exception) {
            return notFound("")
        }
        val file = try {
            File(root, relative).canonicalFile
        } catch (_: Exception) {
            return notFound("")
        }
        if (!file.path.startsWith(canonicalRoot.path + File.separator)) {
            return notFound(file.name)
        }
        if (!file.isFile) return notFound(file.name)

        val mime = mimeFor(file.name)
        if (mime == "text/html") {
            return serveHtml(file)
        }

        val encoding = if (mime.startsWith("text/") || mime.contains("javascript") ||
            mime.contains("json") || mime.contains("svg")
        ) "utf-8" else null
        return try {
            WebResourceResponse(mime, encoding, FileInputStream(file))
        } catch (_: Exception) {
            notFound(file.name)
        }
    }

    private fun serveHtml(file: File): WebResourceResponse {
        val bytes = try {
            file.readBytes()
        } catch (_: Exception) {
            return notFound(file.name)
        }
        val html = String(bytes, Charsets.UTF_8)
        val style = styleProvider()
        val body = if (style.isBlank()) html else injectStyle(html, style)
        return WebResourceResponse(
            "text/html",
            "utf-8",
            200,
            "OK",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
        )
    }

    private fun injectStyle(html: String, style: String): String {
        val tag = "<style id=\"scrweb-reader\">$style</style>"
        val headEnd = html.indexOf("</head>", ignoreCase = true)
        return if (headEnd >= 0) {
            html.substring(0, headEnd) + tag + html.substring(headEnd)
        } else {
            tag + html
        }
    }

    private fun notFound(name: String): WebResourceResponse {
        if (name.endsWith(".html", ignoreCase = true)) {
            val html = """
                <!doctype html>
                <html><head>
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                body{font-family:system-ui,sans-serif;margin:0;padding:36px 24px;color:#202124;background:#fff;line-height:1.5}
                h1{font-size:20px;margin:0 0 8px}
                p{color:#5f6368;font-size:15px}
                a{color:#0b57d0}
                </style></head><body>
                <h1>Not saved offline</h1>
                <p>This page was not part of the downloaded copy. Wait for the download to finish, or use “Open original online” from the menu.</p>
                <p><a href="javascript:history.back()">Go back</a></p>
                </body></html>
            """.trimIndent()
            return WebResourceResponse(
                "text/html",
                "utf-8",
                404,
                "Not Found",
                mapOf("Cache-Control" to "no-store"),
                ByteArrayInputStream(html.toByteArray(Charsets.UTF_8))
            )
        }
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            404,
            "Not Found",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    private fun mimeFor(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
        mimeTypes[extension]?.let { return it }
        return runCatching { URLConnection.guessContentTypeFromName(name) }
            .getOrNull()
            ?: "application/octet-stream"
    }

    companion object {
        private val mimeTypes = mapOf(
            "html" to "text/html",
            "htm" to "text/html",
            "css" to "text/css",
            "js" to "application/javascript",
            "mjs" to "application/javascript",
            "json" to "application/json",
            "txt" to "text/plain",
            "xml" to "application/xml",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "avif" to "image/avif",
            "svg" to "image/svg+xml",
            "ico" to "image/x-icon",
            "bmp" to "image/bmp",
            "woff" to "font/woff",
            "woff2" to "font/woff2",
            "ttf" to "font/ttf",
            "otf" to "font/otf",
            "mp4" to "video/mp4",
            "webm" to "video/webm",
            "mp3" to "audio/mpeg",
            "ogg" to "audio/ogg",
            "wav" to "audio/wav",
            "pdf" to "application/pdf"
        )
    }
}

/**
 * Blocks every network request. Only files served by [loader] are allowed,
 * which is what makes the reader truly offline and ad-free.
 */
class OfflineWebViewClient(
    private val loader: WebViewAssetLoader,
    private val onPageFinishedCallback: (String) -> Unit,
    private val onExternalUrl: (String) -> Unit
) : WebViewClient() {

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val url = request.url
        if (url.host == UrlTools.LOCAL_DOMAIN) {
            return loader.shouldInterceptRequest(url) ?: emptyResponse()
        }
        return emptyResponse()
    }

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest
    ): Boolean {
        val url = request.url
        if (url.host == UrlTools.LOCAL_DOMAIN) return false
        val text = url.toString()
        if (text.startsWith("http://") || text.startsWith("https://")) {
            onExternalUrl(text)
        }
        return true
    }

    override fun onPageFinished(view: WebView, url: String) {
        onPageFinishedCallback(url)
    }

    private fun emptyResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        204,
        "No Content",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )
}

fun openExternal(context: Context, url: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        // No browser installed.
    }
}
