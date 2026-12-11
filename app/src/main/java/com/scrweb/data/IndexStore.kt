package com.scrweb.data

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * Tiny JSON-file index of saved sites. No database needed: the index stays
 * small and every saved page is just a file on disk.
 */
class IndexStore(context: Context) {

    private val root = File(context.filesDir, "scrweb")
    private val sitesDir = File(root, "sites")
    private val indexFile = File(root, "index.json")

    init {
        root.mkdirs()
        sitesDir.mkdirs()
    }

    fun siteDir(id: String): File = File(sitesDir, id)

    fun list(): List<SiteInfo> = synchronized(LOCK) {
        readLocked().sortedByDescending { it.updatedAt }
    }

    fun get(id: String): SiteInfo? = synchronized(LOCK) {
        readLocked().firstOrNull { it.id == id }
    }

    fun upsert(site: SiteInfo) = synchronized(LOCK) {
        val all = readLocked().toMutableList()
        val index = all.indexOfFirst { it.id == site.id }
        if (index >= 0) all[index] = site else all.add(site)
        writeLocked(all)
    }

    fun rename(id: String, name: String) = synchronized(LOCK) {
        val all = readLocked().toMutableList()
        val index = all.indexOfFirst { it.id == id }
        if (index >= 0) {
            all[index] = all[index].copy(customTitle = name.trim())
            writeLocked(all)
        }
        Unit
    }

    fun delete(id: String) = synchronized(LOCK) {
        writeLocked(readLocked().filterNot { it.id == id })
        siteDir(id).deleteRecursively()
        Unit
    }

    private fun readLocked(): List<SiteInfo> {
        if (!indexFile.isFile) return emptyList()
        return try {
            val array = JSONArray(indexFile.readText())
            buildList {
                for (i in 0 until array.length()) {
                    add(SiteInfo.fromJson(array.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeLocked(sites: List<SiteInfo>) {
        try {
            val array = JSONArray()
            sites.forEach { array.put(it.toJson()) }
            val text = array.toString()
            val tmp = File(root, "index.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(indexFile)) {
                indexFile.writeText(text)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Keep the previous index rather than crashing.
        }
    }

    private companion object {
        val LOCK = Any()
    }
}
