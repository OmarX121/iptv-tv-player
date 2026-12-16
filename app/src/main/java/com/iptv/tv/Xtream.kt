package com.iptv.tv

import android.content.Context
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class Account(val status: String, val expires: Long?, val maxConnections: String, val activeConnections: String)
data class Category(val id: String, val name: String)
/** A movie or a series in a catalog grid. */
data class Item(val id: String, val name: String, val poster: String, val rating: String, val category: String, val ext: String,
                val year: String = "", val genre: String = "", val plot: String = "", val added: Long = 0)
data class Episode(val id: String, val season: Int, val num: Int, val title: String, val ext: String,
                   val plot: String, val duration: String, val image: String)
data class Details(val title: String, val plot: String, val year: String, val genre: String, val rating: String,
                   val duration: String, val cast: String, val director: String, val poster: String, val backdrop: String,
                   val episodes: List<Episode> = emptyList())
data class Program(val title: String, val desc: String, val start: Long, val end: Long)

/** Client for the Xtream Codes player API that IPTV panels expose. */
object Xtream {
    class Creds(val server: String, val user: String, val pass: String) {
        private fun e(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        val api get() = "$server/player_api.php?username=${e(user)}&password=${e(pass)}"
        fun live(id: String, ext: String = "ts") = "$server/live/${e(user)}/${e(pass)}/$id.$ext"
        fun movie(id: String, ext: String) = "$server/movie/${e(user)}/${e(pass)}/$id.${ext.ifBlank { "mp4" }}"
        fun episode(id: String, ext: String) = "$server/series/${e(user)}/${e(pass)}/$id.${ext.ifBlank { "mp4" }}"
    }

    /** Null in M3U mode: movies, series and the guide need an Xtream account. */
    fun creds(ctx: Context): Creds? {
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        if (p.getString("m3u", "").orEmpty().isNotBlank()) return null
        val u = p.getString("user", "").orEmpty().trim()
        if (u.isBlank()) return null
        val s = p.getString("activeServer", null) ?: p.getString("server", "").orEmpty().trim().trimEnd('/')
            .let { if (it.contains("://")) it else "http://$it" }
        return Creds(s, u, p.getString("pass", "").orEmpty().trim())
    }

    private fun open(ctx: Context, url: String) =
        Net.client(ctx).newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute()

    private fun text(ctx: Context, url: String): String = open(ctx, url).use { r ->
        if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
        r.body!!.string()
    }

    private fun str(j: JsonReader): String = when (j.peek()) {
        JsonToken.NULL -> { j.nextNull(); "" }
        JsonToken.STRING, JsonToken.NUMBER -> j.nextString()
        JsonToken.BOOLEAN -> j.nextBoolean().toString()
        else -> { j.skipValue(); "" }
    }

    private fun JSONObject.s(k: String) = optString(k, "").let { if (it == "null") "" else it }

    fun account(ctx: Context, c: Creds): Account {
        val ui = JSONObject(text(ctx, c.api)).optJSONObject("user_info") ?: JSONObject()
        return Account(ui.s("status"), ui.s("exp_date").toLongOrNull()?.times(1000),
            ui.s("max_connections"), ui.s("active_cons"))
    }

    fun categories(ctx: Context, c: Creds, action: String): List<Category> {
        val a = runCatching { JSONArray(text(ctx, "${c.api}&action=$action")) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Category(it.s("category_id"), it.s("category_name")) }
    }

    /** get_vod_streams / get_series, read as a stream: these lists can hold tens of thousands of entries. */
    fun items(ctx: Context, c: Creds, series: Boolean, progress: (Int) -> Unit = {}): List<Item> {
        val out = ArrayList<Item>()
        open(ctx, "${c.api}&action=${if (series) "get_series" else "get_vod_streams"}").use { r ->
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            JsonReader(r.body!!.charStream()).use { j ->
                if (j.peek() != JsonToken.BEGIN_ARRAY) { j.skipValue(); return@use }
                j.beginArray()
                while (j.hasNext()) {
                    var id = ""; var name = ""; var poster = ""; var rating = ""; var cat = ""; var ext = ""
                    var year = ""; var genre = ""; var plot = ""; var added = 0L
                    j.beginObject()
                    while (j.hasNext()) when (j.nextName()) {
                        "stream_id", "series_id" -> id = str(j)
                        "name" -> name = str(j)
                        "stream_icon", "cover" -> poster = str(j)
                        "rating" -> rating = str(j)
                        "category_id" -> cat = str(j)
                        "container_extension" -> ext = str(j)
                        "year", "releaseDate", "release_date" -> str(j).take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }?.let { year = it }
                        "genre" -> genre = str(j)
                        "plot" -> plot = str(j)
                        "added", "last_modified" -> str(j).toLongOrNull()?.let { if (it > added) added = it }
                        else -> j.skipValue()
                    }
                    j.endObject()
                    if (year.isEmpty()) yearInName.find(name)?.let { year = it.groupValues[1] }
                    if (id.isNotEmpty()) out.add(Item(id, name.trim(), poster, rating, cat, ext, year, genre, plot, added))
                    if (out.size % 2000 == 0) progress(out.size)
                }
                j.endArray()
            }
        }
        return out
    }

    private val yearInName = Regex("""\((\d{4})\)""")

    fun movieDetails(ctx: Context, c: Creds, it: Item): Details {
        val o = JSONObject(text(ctx, "${c.api}&action=get_vod_info&vod_id=${it.id}"))
        val i = o.optJSONObject("info") ?: JSONObject()
        return Details(i.s("name").ifBlank { it.name }, i.s("plot").ifBlank { i.s("description") },
            (i.s("releasedate").ifBlank { i.s("release_date") }).take(4), i.s("genre"), i.s("rating").ifBlank { it.rating },
            i.s("duration"), i.s("cast").ifBlank { i.s("actors") }, i.s("director"),
            i.s("movie_image").ifBlank { it.poster }, firstOf(i.opt("backdrop_path")))
    }

    fun seriesDetails(ctx: Context, c: Creds, it: Item): Details {
        val o = JSONObject(text(ctx, "${c.api}&action=get_series_info&series_id=${it.id}"))
        val i = o.optJSONObject("info") ?: JSONObject()
        val eps = ArrayList<Episode>()
        val e = o.opt("episodes")
        // "episodes" is an object keyed by season number on most panels, an array of arrays on some
        val seasons: List<JSONArray> = when (e) {
            is JSONObject -> e.keys().asSequence().mapNotNull { e.optJSONArray(it) }.toList()
            is JSONArray -> (0 until e.length()).mapNotNull { e.optJSONArray(it) }
            else -> emptyList()
        }
        for (arr in seasons) for (k in 0 until arr.length()) {
            val x = arr.optJSONObject(k) ?: continue
            val inf = x.optJSONObject("info") ?: JSONObject()
            eps.add(Episode(x.s("id"), x.s("season").toIntOrNull() ?: 1, x.s("episode_num").toIntOrNull() ?: (k + 1),
                x.s("title"), x.s("container_extension"), inf.s("plot"), inf.s("duration"), inf.s("movie_image")))
        }
        eps.sortWith(compareBy({ it.season }, { it.num }))
        return Details(i.s("name").ifBlank { it.name }, i.s("plot"), (i.s("releaseDate").ifBlank { i.s("release_date") }).take(4),
            i.s("genre"), i.s("rating").ifBlank { it.rating }, i.s("episode_run_time"), i.s("cast"), i.s("director"),
            i.s("cover").ifBlank { it.poster }, firstOf(i.opt("backdrop_path")), eps)
    }

    private fun firstOf(v: Any?): String = when (v) {
        is JSONArray -> if (v.length() > 0) v.optString(0) else ""
        is String -> v
        else -> ""
    }

    private val epgCache = HashMap<String, Pair<Long, List<Program>>>()

    /** Now and next for a live channel (get_short_epg). Titles arrive base64-encoded. Cached 5 minutes. */
    fun shortEpg(ctx: Context, c: Creds, streamId: String): List<Program> {
        synchronized(epgCache) {
            epgCache[streamId]?.let { if (System.currentTimeMillis() - it.first < 300_000) return it.second }
        }
        val o = JSONObject(text(ctx, "${c.api}&action=get_short_epg&stream_id=$streamId&limit=4"))
        val a = o.optJSONArray("epg_listings") ?: JSONArray()
        val now = System.currentTimeMillis()
        val list = (0 until a.length()).map { a.getJSONObject(it) }.map {
            val start = it.s("start_timestamp").toLongOrNull()?.times(1000) ?: parseTime(it.s("start"))
            val end = it.s("stop_timestamp").toLongOrNull()?.times(1000) ?: parseTime(it.s("end"))
            Program(b64(it.s("title")), b64(it.s("description")), start, end)
        }.filter { it.end > now }.sortedBy { it.start }
        synchronized(epgCache) { epgCache[streamId] = now to list }
        return list
    }

    private fun b64(s: String): String =
        runCatching { String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8) }.getOrDefault(s).trim()

    private fun parseTime(s: String): Long = runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)!!.time
    }.getOrDefault(0L)

    private val liveId = Regex("""/live/[^/]+/[^/]+/(\d+)(\.\w+)?$""")
    /** Stream id of an Xtream live URL, for the guide. */
    fun streamIdOf(url: String): String? = liveId.find(url)?.groupValues?.get(1)

    fun fmtTime(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
}
