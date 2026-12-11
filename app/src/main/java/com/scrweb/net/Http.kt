package com.scrweb.net

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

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
    private val userAgent: String = USER_AGENT
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun get(url: String, maxBytes: Int = DEFAULT_MAX_BYTES): Fetched? =
        suspendCancellableCoroutine { continuation ->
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

            val call = client.newCall(request)
            continuation.invokeOnCancellation {
                try {
                    call.cancel()
                } catch (_: Exception) {
                    // ignored
                }
            }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { resp ->
                            if (!resp.isSuccessful) {
                                null
                            } else {
                                val body = resp.body
                                if (body == null || body.contentLength() > maxBytes) {
                                    null
                                } else {
                                    val bytes = readLimited(body.byteStream(), maxBytes)
                                    if (bytes == null || bytes.isEmpty()) {
                                        null
                                    } else {
                                        Fetched(
                                            url = resp.request.url.toString(),
                                            contentType = body.contentType()?.toString(),
                                            bytes = bytes
                                        )
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                        null
                    }
                    if (continuation.isActive) continuation.resume(result)
                }
            })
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
    }
}

const val USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36 Scrweb/1.0"
