package com.scrweb.net

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class Fetched(
    val url: String,
    val contentType: String?,
    val bytes: ByteArray
) {
    val mime: String
        get() = (contentType ?: "").substringBefore(';').trim().lowercase()

    val isHtml: Boolean
        get() = mime.contains("html") ||
            url.substringBefore('?').endsWith("/") ||
            startsWithAscii("<!doctype html") ||
            startsWithAscii("<html")

    private fun startsWithAscii(prefix: String): Boolean {
        val len = minOf(bytes.size, prefix.length)
        if (len < prefix.length) return false
        return String(bytes, 0, len, Charsets.ISO_8859_1).startsWith(prefix, ignoreCase = true)
    }
}

class Http(
    private val userAgent: String = DEFAULT_USER_AGENT
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun get(url: String, maxBytes: Int = DEFAULT_MAX_BYTES): Fetched? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9," +
                        "image/avif,image/webp,image/apng,*/*;q=0.8"
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                if (body.contentLength() > maxBytes) return null
                val bytes = readLimited(body.byteStream(), maxBytes) ?: return null
                if (bytes.isEmpty()) return null
                Fetched(
                    url = response.request.url.toString(),
                    contentType = body.contentType()?.toString(),
                    bytes = bytes
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readLimited(input: java.io.InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > max) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 12 * 1024 * 1024
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36 Scrweb/1.0"
    }
}
