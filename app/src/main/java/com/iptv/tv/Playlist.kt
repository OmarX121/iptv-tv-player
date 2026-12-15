package com.iptv.tv

import android.content.Context
import java.io.File

data class Channel(val name: String, val url: String, val logo: String, val group: String)

const val USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"

object Playlist {
    private val attr = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name: String? = null
        var logo = ""
        var group = ""
        var extGrp = ""
        text.lineSequence().forEach { raw ->
            val l = raw.trim()
            when {
                l.isEmpty() -> {}
                l.startsWith("#EXTINF") -> {
                    val attrs = attr.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    // channel name follows the last comma that is outside quotes
                    var inQ = false
                    var comma = -1
                    l.forEachIndexed { i, c -> if (c == '"') inQ = !inQ else if (c == ',' && !inQ) comma = i }
                    name = (if (comma >= 0) l.substring(comma + 1).trim() else "").ifEmpty { attrs["tvg-name"] ?: "قناة" }
                    logo = attrs["tvg-logo"] ?: ""
                    group = attrs["group-title"] ?: ""
                }
                l.startsWith("#EXTGRP:") -> extGrp = l.substring(8).trim()
                l.startsWith("#") -> {}
                else -> {
                    val g = group.ifEmpty { extGrp }.ifEmpty { "بدون مجموعة" }
                    out.add(Channel(name ?: l.substringAfterLast('/'), l, logo, g))
                    name = null; logo = ""; group = ""; extGrp = ""
                }
            }
        }
        return out
    }

    fun sourceUrl(ctx: Context): String? = sourceUrls(ctx).firstOrNull()

    /** Main source first, then the backup Xtream server if one is set. */
    fun sourceUrls(ctx: Context): List<String> {
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val m3u = p.getString("m3u", "").orEmpty()
        if (m3u.isNotBlank()) return listOf(withScheme(m3u))
        val u = p.getString("user", "").orEmpty()
        val pw = p.getString("pass", "").orEmpty()
        if (u.isBlank()) return emptyList()
        return listOf("server", "server2")
            .map { withScheme(p.getString(it, "").orEmpty().trim().trimEnd('/')) }
            .filter { it.isNotBlank() }
            .map { "$it/get.php?username=${enc(u)}&password=${enc(pw)}&type=m3u_plus&output=ts" }
    }

    private fun withScheme(u: String) =
        if (u.isBlank() || u.contains("://")) u else "http://$u"

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    /** Downloads the playlist (falls back to the cached copy if offline). Runs on a background thread. */
    fun load(ctx: Context): List<Channel> {
        val cache = File(ctx.filesDir, "playlist.m3u")
        val srcs = sourceUrls(ctx).ifEmpty { throw IllegalStateException("لم يتم إعداد قائمة") }
        var first: Exception? = null
        for (src in srcs) {
            try {
                val text = fetch(ctx, src)
                val list = parse(text)
                if (list.isEmpty()) throw Exception("القائمة فارغة")
                cache.writeText(text)
                return list
            } catch (e: Exception) { if (first == null) first = e }
        }
        if (cache.exists()) return parse(cache.readText())
        throw first!!
    }

    private fun fetch(ctx: Context, u: String): String {
        val req = okhttp3.Request.Builder().url(u).header("User-Agent", USER_AGENT).build()
        Net.client(ctx).newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            return r.body?.string() ?: ""
        }
    }
}
