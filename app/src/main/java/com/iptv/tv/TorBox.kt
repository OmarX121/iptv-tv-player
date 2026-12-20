package com.iptv.tv

import android.content.Context
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plays the files already in the owner's own TorBox cloud account.
 * This is a playback client for what is in the account; it does not search for or add content —
 * the owner adds files on torbox.app, and OR only lists and streams their direct links.
 *
 * API: https://api.torbox.app/v1/api — Bearer key. Each source (torrents, usenet, web downloads)
 * has a mylist endpoint and a requestdl endpoint that returns a direct, playable URL.
 */
object TorBox {
    /** Overridable so tests can point at a mock server. */
    var base = "https://api.torbox.app/v1/api"

    private val VIDEO = setOf("mkv", "mp4", "avi", "mov", "m4v", "ts", "webm", "wmv", "flv", "mpg", "mpeg")

    /** One playable file inside a cloud item. */
    data class File(val source: String, val itemId: Long, val fileId: Long, val name: String, val size: Long)
    /** A cloud item (a torrent / usenet / web download) with its video files. */
    data class Entry(val source: String, val id: Long, val title: String, val files: List<File>, val ready: Boolean)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    fun key(ctx: Context): String = prefs(ctx).getString("torboxKey", "").orEmpty().trim()
    fun configured(ctx: Context) = key(ctx).isNotBlank()
    fun saveKey(ctx: Context, k: String) = prefs(ctx).edit().putString("torboxKey", k.trim()).apply()
    fun clear(ctx: Context) = prefs(ctx).edit().remove("torboxKey").apply()

    private fun get(ctx: Context, url: String): JSONObject {
        val r = Net.client(ctx).newCall(
            Request.Builder().url(url).header("Authorization", "Bearer ${key(ctx)}").build()
        ).execute()
        r.use {
            val body = it.body?.string().orEmpty()
            if (it.code == 401 || it.code == 403) throw TorBoxAuth("المفتاح غير صحيح أو منتهي")
            if (!it.isSuccessful) throw Exception("HTTP ${it.code}")
            return JSONObject(body)
        }
    }

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    /** The three cloud sources, each with its list endpoint and the id field its links need. */
    private val sources = listOf(
        Triple("torrents", "torrents/mylist", "torrent_id"),
        Triple("usenet", "usenet/mylist", "usenet_id"),
        Triple("webdl", "webdl/mylist", "web_id"),
    )

    /** Everything playable in the account, newest first; sources that error are skipped. */
    fun library(ctx: Context): List<Entry> {
        val out = ArrayList<Entry>()
        for ((source, path, _) in sources) {
            val data = try {
                get(ctx, "$base/$path?bypass_cache=true").optJSONArray("data")
            } catch (e: TorBoxAuth) {
                throw e                        // a bad key fails every source: say so, don't show an empty list
            } catch (e: Exception) {
                continue                       // one source down (e.g. not enabled on the plan): skip it
            } ?: continue
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val id = o.optLong("id")
                val title = o.optString("name").ifBlank { "عنصر $id" }
                val ready = o.optBoolean("download_present", true) && o.optBoolean("download_finished", true)
                val files = parseFiles(source, id, o.optJSONArray("files"))
                if (files.isNotEmpty()) out += Entry(source, id, title, files, ready)
            }
        }
        return out
    }

    private fun parseFiles(source: String, itemId: Long, arr: JSONArray?): List<File> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = f.optString("short_name").ifBlank { f.optString("name") }
            if (ext(name) !in VIDEO) return@mapNotNull null
            File(source, itemId, f.optLong("id"), name.substringAfterLast('/'), f.optLong("size"))
        }.sortedByDescending { it.size }
    }

    /** A direct, playable URL for one file (the key goes as a query token on this endpoint). */
    fun link(ctx: Context, f: File): String {
        val idField = sources.first { it.first == f.source }.third
        val url = "$base/${f.source}/requestdl?token=${enc(key(ctx))}&$idField=${f.itemId}&file_id=${f.fileId}&redirect=false"
        val o = get(ctx, url)
        val link = o.opt("data")
        if (link is String && link.startsWith("http")) return link
        throw Exception("تعذّر الحصول على رابط التشغيل")
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}

/** The key was rejected. */
class TorBoxAuth(msg: String) : Exception(msg)
