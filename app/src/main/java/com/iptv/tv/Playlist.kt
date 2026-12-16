package com.iptv.tv

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import okhttp3.Request
import java.io.File
import java.io.Reader

data class Channel(val name: String, val url: String, val logo: String, val group: String)

const val USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"

/** Thrown when the server answers but refuses the account (wrong login, expired, banned). */
class AccountException(msg: String) : Exception(msg)

object Playlist {
    private val attr = Regex("""([\w-]+)="([^"]*)"""")

    // ---------- configuration ----------

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    private fun withScheme(u: String) =
        if (u.isBlank() || u.contains("://")) u else "http://$u"

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    fun isConfigured(ctx: Context): Boolean {
        val p = prefs(ctx)
        return p.getString("m3u", "").orEmpty().isNotBlank() ||
            (p.getString("server", "").orEmpty().isNotBlank() && p.getString("user", "").orEmpty().isNotBlank())
    }

    private fun servers(ctx: Context): List<String> {
        val p = prefs(ctx)
        return listOf("server", "server2")
            .map { withScheme(p.getString(it, "").orEmpty().trim().trimEnd('/')) }
            .filter { it.isNotBlank() }
    }

    // ---------- loading ----------

    /**
     * Loads the channel list on a background thread. [progress] receives short status texts.
     * Xtream accounts use the player API (live channels only, read as a stream so huge lists fit in memory);
     * plain M3U links are downloaded to a file and parsed line by line.
     * Falls back to the last good copy on disk if every source fails.
     */
    fun load(ctx: Context, progress: (String) -> Unit): List<Channel> {
        val cache = File(ctx.filesDir, "playlist.m3u")
        val p = prefs(ctx)
        val m3u = withScheme(p.getString("m3u", "").orEmpty().trim())
        var first: Exception? = null

        if (m3u.isNotBlank()) {
            try { return stamp(ctx, loadM3u(ctx, m3u, cache, progress)) } catch (e: Exception) { first = e }
        } else {
            val u = p.getString("user", "").orEmpty().trim()
            val pw = p.getString("pass", "").orEmpty().trim()
            for (s in servers(ctx)) {
                try {
                    val list = loadXtream(ctx, s, u, pw, progress)
                    p.edit().putString("activeServer", s).apply()
                    writeCache(list, cache)
                    return stamp(ctx, list)
                } catch (e: AccountException) {
                    throw e // the server answered: trying the backup or the cache would hide the real problem
                } catch (e: Exception) {
                    if (first == null) first = e
                    // API not available on this server: try its plain M3U export
                    try {
                        val url = "$s/get.php?username=${enc(u)}&password=${enc(pw)}&type=m3u_plus&output=ts"
                        return stamp(ctx, loadM3u(ctx, url, cache, progress))
                    } catch (_: Exception) {}
                }
            }
        }
        if (cache.exists() && cache.length() > 0) {
            progress("السيرفر لا يستجيب — عرض آخر نسخة محفوظة")
            return cache.bufferedReader().use { parse(it) }
        }
        throw first ?: IllegalStateException("لم يتم إعداد قائمة")
    }

    /** Notes when the channels last came fresh from the provider (shown in the settings). */
    private fun stamp(ctx: Context, list: List<Channel>): List<Channel> {
        prefs(ctx).edit().putLong("chUpdated", System.currentTimeMillis()).putInt("chCount", list.size).apply()
        return list
    }

    fun lastUpdate(ctx: Context): Pair<Long, Int> = prefs(ctx).let { it.getLong("chUpdated", 0) to it.getInt("chCount", 0) }

    private fun get(ctx: Context, url: String) =
        Net.client(ctx).newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute()

    private fun loadXtream(ctx: Context, server: String, user: String, pass: String, progress: (String) -> Unit): List<Channel> {
        val base = "$server/player_api.php?username=${enc(user)}&password=${enc(pass)}"
        progress("جارٍ تسجيل الدخول…")
        get(ctx, base).use { r ->
            if (r.code == 401 || r.code == 403) throw AccountException("اسم المستخدم أو كلمة المرور غير صحيحة")
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            JsonReader(r.body!!.charStream()).use { checkAccount(it) }
        }

        progress("جارٍ تحميل المجموعات…")
        val cats = HashMap<String, String>()
        get(ctx, "$base&action=get_live_categories").use { r ->
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            JsonReader(r.body!!.charStream()).use { j ->
                if (j.peek() != JsonToken.BEGIN_ARRAY) { j.skipValue(); return@use }
                j.beginArray()
                while (j.hasNext()) {
                    var id = ""; var name = ""
                    j.beginObject()
                    while (j.hasNext()) when (j.nextName()) {
                        "category_id" -> id = str(j)
                        "category_name" -> name = str(j)
                        else -> j.skipValue()
                    }
                    j.endObject()
                    cats[id] = name
                }
                j.endArray()
            }
        }

        progress("جارٍ تحميل القنوات…")
        val out = ArrayList<Channel>()
        get(ctx, "$base&action=get_live_streams").use { r ->
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            JsonReader(r.body!!.charStream()).use { j ->
                j.beginArray()
                while (j.hasNext()) {
                    var name = ""; var id = ""; var icon = ""; var cat = ""; var ext = ""
                    j.beginObject()
                    while (j.hasNext()) when (j.nextName()) {
                        "name" -> name = str(j)
                        "stream_id" -> id = str(j)
                        "stream_icon" -> icon = str(j)
                        "category_id" -> cat = str(j)
                        "container_extension" -> ext = str(j)
                        else -> j.skipValue()
                    }
                    j.endObject()
                    if (id.isEmpty()) continue
                    val e = if (ext == "m3u8") "m3u8" else "ts"
                    out.add(Channel(name.ifBlank { "قناة $id" }, "$server/live/${enc(user)}/${enc(pass)}/$id.$e",
                        icon, cats[cat]?.ifBlank { null } ?: "بدون مجموعة"))
                    if (out.size % 2000 == 0) progress("جارٍ تحميل القنوات… ${out.size}")
                }
                j.endArray()
            }
        }
        if (out.isEmpty()) throw Exception("لا توجد قنوات مباشرة في هذا الاشتراك")
        return out
    }

    private fun str(j: JsonReader): String = when (j.peek()) {
        JsonToken.NULL -> { j.nextNull(); "" }
        JsonToken.STRING, JsonToken.NUMBER -> j.nextString()
        JsonToken.BOOLEAN -> j.nextBoolean().toString()
        else -> { j.skipValue(); "" }
    }

    /** Reads {"user_info":{"auth":1,"status":"Active",...}} and throws AccountException if refused. */
    private fun checkAccount(j: JsonReader) {
        if (j.peek() != JsonToken.BEGIN_OBJECT) throw Exception("رد غير متوقع من السيرفر")
        var auth = ""; var status = ""; var msg = ""
        j.beginObject()
        while (j.hasNext()) {
            if (j.nextName() == "user_info" && j.peek() == JsonToken.BEGIN_OBJECT) {
                j.beginObject()
                while (j.hasNext()) when (j.nextName()) {
                    "auth" -> auth = str(j)
                    "status" -> status = str(j)
                    "message" -> msg = str(j)
                    else -> j.skipValue()
                }
                j.endObject()
            } else j.skipValue()
        }
        j.endObject()
        if (auth == "0" || auth == "false") throw AccountException("اسم المستخدم أو كلمة المرور غير صحيحة")
        when (status.lowercase()) {
            "", "active" -> {}
            "expired" -> throw AccountException("الاشتراك منتهي")
            "banned" -> throw AccountException("الحساب محظور من المزوّد")
            "disabled" -> throw AccountException("الحساب موقوف من المزوّد")
            else -> throw AccountException("حالة الحساب: $status ${msg}".trim())
        }
    }

    private fun loadM3u(ctx: Context, url: String, cache: File, progress: (String) -> Unit): List<Channel> {
        val tmp = File(ctx.filesDir, "playlist.tmp")
        progress("جارٍ تحميل القائمة…")
        get(ctx, url).use { r ->
            if (r.code == 401 || r.code == 403) throw AccountException("السيرفر رفض الدخول (HTTP ${r.code})")
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            r.body!!.byteStream().use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L; var lastMb = -1L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val mb = done / (1024 * 1024)
                        if (mb != lastMb) { lastMb = mb; progress("جارٍ تحميل القائمة… $mb ميجا") }
                    }
                }
            }
        }
        progress("جارٍ ترتيب القنوات…")
        val list = tmp.bufferedReader().use { parse(it) }
        if (list.isEmpty()) { tmp.delete(); throw Exception("القائمة فارغة") }
        tmp.renameTo(cache)
        return list
    }

    private fun writeCache(list: List<Channel>, cache: File) {
        runCatching {
            cache.bufferedWriter().use { w ->
                w.write("#EXTM3U\n")
                for (c in list) {
                    w.write("#EXTINF:-1 tvg-logo=\"${c.logo.replace("\"", "")}\" group-title=\"${c.group.replace("\"", "")}\",${c.name}\n")
                    w.write(c.url); w.write("\n")
                }
            }
        }
    }

    /** The last channel list saved on the device, without touching the network. */
    fun cached(ctx: Context): List<Channel> {
        val f = File(ctx.filesDir, "playlist.m3u")
        return if (f.exists()) f.bufferedReader().use { parse(it) } else emptyList()
    }

    // ---------- M3U parsing (streaming) ----------

    fun parse(text: String): List<Channel> = parse(text.reader())

    /**
     * Parses line by line. Movies and series entries of Xtream exports are skipped:
     * this player lists live channels only, and those entries are most of a big list.
     */
    fun parse(reader: Reader): List<Channel> {
        val out = ArrayList<Channel>()
        var name: String? = null
        var logo = ""
        var group = ""
        var extGrp = ""
        val groupNames = HashMap<String, String>() // share one String per group to save memory
        reader.buffered().useLines { lines ->
            lines.forEach { raw ->
                val l = raw.trim()
                when {
                    l.isEmpty() -> {}
                    l.startsWith("#EXTINF") -> {
                        var g = ""; var lg = ""; var tvgName = ""
                        attr.findAll(l).forEach {
                            when (it.groupValues[1].lowercase()) {
                                "group-title" -> g = it.groupValues[2]
                                "tvg-logo" -> lg = it.groupValues[2]
                                "tvg-name" -> tvgName = it.groupValues[2]
                            }
                        }
                        var inQ = false
                        var comma = -1
                        l.forEachIndexed { i, c -> if (c == '"') inQ = !inQ else if (c == ',' && !inQ) comma = i }
                        name = (if (comma >= 0) l.substring(comma + 1).trim() else "").ifEmpty { tvgName.ifEmpty { "قناة" } }
                        logo = lg; group = g
                    }
                    l.startsWith("#EXTGRP:") -> extGrp = l.substring(8).trim()
                    l.startsWith("#") -> {}
                    else -> {
                        if (!l.contains("/movie/") && !l.contains("/series/")) {
                            val g = group.ifEmpty { extGrp }.ifEmpty { "بدون مجموعة" }
                            out.add(Channel(name ?: l.substringAfterLast('/'), l, logo, groupNames.getOrPut(g) { g }))
                        }
                        name = null; logo = ""; group = ""; extGrp = ""
                    }
                }
            }
        }
        return out
    }
}
