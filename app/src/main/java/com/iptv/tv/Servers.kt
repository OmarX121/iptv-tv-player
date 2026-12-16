package com.iptv.tv

import android.content.Context

/**
 * The main and backup servers of an Xtream account. Stream addresses are kept as they were loaded;
 * [route] points them at the server in use, and [failover] moves to the other one when a stream stops.
 */
object Servers {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    private fun norm(s: String) = s.trim().trimEnd('/').let { if (it.isBlank() || it.contains("://")) it else "http://$it" }

    /** Configured servers, main first. Empty with an M3U link. */
    fun list(ctx: Context): List<String> {
        val p = prefs(ctx)
        if (p.getString("m3u", "").orEmpty().isNotBlank()) return emptyList()
        return listOf("server", "server2").map { norm(p.getString(it, "").orEmpty()) }.filter { it.isNotBlank() }.distinct()
    }

    fun active(ctx: Context): String? {
        val l = list(ctx)
        return prefs(ctx).getString("activeServer", null)?.takeIf { it in l } ?: l.firstOrNull()
    }

    fun hasBackup(ctx: Context) = list(ctx).size > 1

    /** "الأساسي" or "الاحتياطي", for the quality panel. */
    fun label(ctx: Context): String? {
        val l = list(ctx)
        if (l.isEmpty()) return null
        return if (active(ctx) == l.last() && l.size > 1) "الاحتياطي" else "الأساسي"
    }

    private fun base(url: String, l: List<String>) = l.firstOrNull { url.startsWith("$it/") }

    /** The same stream on the server in use. */
    fun route(ctx: Context, url: String): String {
        val l = list(ctx)
        val from = base(url, l) ?: return url
        val to = active(ctx) ?: return url
        return if (from == to) url else to + url.removePrefix(from)
    }

    /** Switches to the other server and returns the stream's address there, or null when there is no other server. */
    fun failover(ctx: Context, url: String): String? {
        val l = list(ctx)
        if (l.size < 2) return null
        val from = base(url, l) ?: return null
        val to = l[(l.indexOf(from) + 1) % l.size]
        prefs(ctx).edit().putString("activeServer", to).apply()
        return to + url.removePrefix(from)
    }
}
