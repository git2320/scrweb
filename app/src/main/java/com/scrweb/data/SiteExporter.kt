package com.scrweb.data

import android.content.Context
import java.io.BufferedOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packs a saved site into a ZIP in the app cache so it can be shared, backed
 * up or opened on another device. The archive starts with an index.html that
 * points at the saved home page.
 */
object SiteExporter {

    fun export(context: Context, site: SiteInfo, siteDir: File): File? {
        if (!siteDir.isDirectory) return null
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { old ->
            // Keep only the file we are about to create, drop stale exports.
            if (old.isFile && old.length() == 0L) old.delete()
        }

        val safeName = site.displayTitle
            .replace(Regex("[^A-Za-z0-9 _-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(40)
            .ifBlank { "scrweb-site" }
        val out = File(dir, "$safeName-${site.id}.zip")

        return try {
            ZipOutputStream(BufferedOutputStream(out.outputStream())).use { zip ->
                val start = site.startPageFile.ifBlank { site.lastPageFile }
                if (start.isNotBlank()) {
                    val index = """
                        <!doctype html>
                        <html><head><meta charset="utf-8">
                        <meta http-equiv="refresh" content="0; url=$start">
                        <title>${site.displayTitle}</title></head>
                        <body><p><a href="$start">Open saved website</a></p></body></html>
                    """.trimIndent()
                    zip.putNextEntry(ZipEntry("index.html"))
                    zip.write(index.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }

                val saved = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(site.updatedAt))
                val readme = buildString {
                    appendLine("scrweb offline copy")
                    appendLine("===================")
                    appendLine("Site:   ${site.displayTitle}")
                    appendLine("Source: ${site.startUrl}")
                    appendLine("Saved:  $saved")
                    appendLine("Pages:  ${site.pageCount}   Files: ${site.assetCount}")
                    appendLine()
                    appendLine("Open index.html in a browser to read the saved copy.")
                    appendLine("Pages were cleaned of scripts, trackers and ads by the scrweb app.")
                }
                zip.putNextEntry(ZipEntry("README.txt"))
                zip.write(readme.toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                siteDir.listFiles()
                    ?.sortedBy { it.name }
                    ?.forEach { file ->
                        if (!file.isFile) return@forEach
                        val extension = file.extension.lowercase(Locale.US)
                        if (extension == "json" || extension == "jsonl") return@forEach
                        zip.putNextEntry(ZipEntry(file.name))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
            }
            out
        } catch (_: Exception) {
            out.delete()
            null
        }
    }
}
