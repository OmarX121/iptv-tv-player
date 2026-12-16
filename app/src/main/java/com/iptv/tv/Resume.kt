package com.iptv.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One movie or episode the viewer started. */
data class Watched(val key: String, val title: String, val subtitle: String, val poster: String, val url: String,
                   val pos: Long, val dur: Long, val kind: String, val itemId: String, val at: Long)

/** Playback positions and the "continue watching" row, kept on the device. */
object Resume {
    private const val MAX = 30
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("resume", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Watched> = runCatching {
        val a = JSONArray(prefs(ctx).getString("list", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Watched(it.getString("key"), it.optString("title"), it.optString("sub"), it.optString("poster"),
                it.getString("url"), it.optLong("pos"), it.optLong("dur"), it.optString("kind"),
                it.optString("item"), it.optLong("at"))
        }
    }.getOrDefault(emptyList())

    /** Unfinished items, newest first. */
    fun continueList(ctx: Context) = all(ctx).filter { it.pos > 30_000 && (it.dur <= 0 || it.pos < it.dur * 0.95) }

    fun position(ctx: Context, key: String): Long =
        all(ctx).firstOrNull { it.key == key }?.takeIf { it.dur <= 0 || it.pos < it.dur * 0.95 }?.pos ?: 0L

    fun save(ctx: Context, w: Watched) {
        val list = listOf(w.copy(at = System.currentTimeMillis())) + all(ctx).filter { it.key != w.key }
        val a = JSONArray()
        list.take(MAX).forEach {
            a.put(JSONObject().put("key", it.key).put("title", it.title).put("sub", it.subtitle).put("poster", it.poster)
                .put("url", it.url).put("pos", it.pos).put("dur", it.dur).put("kind", it.kind)
                .put("item", it.itemId).put("at", it.at))
        }
        prefs(ctx).edit().putString("list", a.toString()).apply()
    }
}
