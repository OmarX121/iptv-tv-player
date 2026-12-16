package com.iptv.tv

import android.content.Context
import android.util.JsonReader
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.text.Normalizer
import java.util.zip.GZIPInputStream

/** A title's standing on IMDb. */
data class Rated(val imdb: Int, val rating: Double, val votes: Int, val genres: List<String>, val year: Int, val series: Boolean) {
    /** Rating pulled toward the average when few people voted, so well-known strong titles come first. */
    val score: Double get() {
        val m = if (series) 10_000.0 else 25_000.0
        val c = if (series) 7.2 else 6.8
        return (votes * rating + m * c) / (votes + m)
    }
    val votesText: String get() = when {
        votes >= 1_000_000 -> "%.1fM".format(votes / 1_000_000.0)
        votes >= 1_000 -> "${votes / 1000}K"
        else -> votes.toString()
    }
}

/**
 * "Worth watching": IMDb ratings (rebuilt weekly from IMDb's public data and published next to the app updates)
 * matched against the provider's movies and series by name and year.
 */
object Ratings {
    private const val URL = "https://raw.githubusercontent.com/OmarX121/iptv-tv-player/updates/imdb.json.gz"
    private const val MAX_AGE = 3 * 86_400_000L
    /** Where the list is read from; tests point it elsewhere. */
    @Volatile var url = URL

    val GENRES = linkedMapOf(
        "Action" to "أكشن", "Drama" to "دراما", "Comedy" to "كوميديا", "Thriller" to "إثارة", "Crime" to "جريمة",
        "Horror" to "رعب", "Sci-Fi" to "خيال علمي", "Adventure" to "مغامرة", "Romance" to "رومانسي",
        "Mystery" to "غموض", "Fantasy" to "فانتازيا", "Animation" to "أنيميشن", "Family" to "عائلي",
        "War" to "حرب", "History" to "تاريخي", "Biography" to "سيرة", "Documentary" to "وثائقي",
        "Sport" to "رياضة", "Music" to "موسيقى", "Musical" to "استعراضي", "Western" to "ويسترن",
    )

    /** Normalized title -> titles with that name, most voted first. */
    class Table(val movies: Map<String, List<Rated>>, val series: Map<String, List<Rated>>)

    @Volatile private var table: Table? = null
    /** Why the list could not be had, for the screen to say. */
    @Volatile var lastError: String? = null
    fun reset() { table = null; lastError = null }

    /** The list: from memory, the saved copy, or downloaded when the copy is old. Null when there is none yet. */
    fun table(ctx: Context): Table? {
        table?.let { return it }
        val f = File(ctx.filesDir, "imdb.json.gz")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE) runCatching {
            lastError = null
            (if (url == URL) Updater.open(ctx, "imdb.json.gz") else Net.client(ctx).newCall(Request.Builder().url(url).build()).execute()).use { r ->
                if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                val tmp = File(ctx.filesDir, "imdb.tmp")
                tmp.outputStream().use { r.body!!.byteStream().copyTo(it) }
                parse(GZIPInputStream(tmp.inputStream()))   // only keep a copy that reads
                tmp.renameTo(f)
            }
        }.onFailure { lastError = it.message ?: it.javaClass.simpleName }
        if (!f.exists()) return null
        return runCatching { parse(GZIPInputStream(f.inputStream())) }.getOrNull()?.also { table = it }
    }

    fun parse(inp: InputStream): Table {
        val movies = HashMap<String, MutableList<Rated>>()
        val series = HashMap<String, MutableList<Rated>>()
        JsonReader(InputStreamReader(inp, Charsets.UTF_8)).use { j ->
            j.beginObject()
            while (j.hasNext()) {
                val name = j.nextName()
                if (name != "m" && name != "s") { j.skipValue(); continue }
                val isSeries = name == "s"
                val into = if (isSeries) series else movies
                j.beginArray()
                while (j.hasNext()) {
                    j.beginArray()
                    val id = j.nextInt(); val title = j.nextString(); val year = j.nextInt()
                    val rating = j.nextDouble(); val votes = j.nextInt()
                    val genres = j.nextString().split(',').filter { it.isNotBlank() }
                    val names = mutableListOf(title)
                    if (j.hasNext()) { j.beginArray(); while (j.hasNext()) names += j.nextString(); j.endArray() }
                    while (j.hasNext()) j.skipValue()
                    j.endArray()
                    val r = Rated(id, rating, votes, genres, year, isSeries)
                    names.map(::norm).filter { it.isNotEmpty() }.distinct().forEach { into.getOrPut(it) { ArrayList(1) }.add(r) }
                }
                j.endArray()
            }
            j.endObject()
        }
        return Table(movies, series)
    }

    // ---- matching provider names ----
    // every bracket escaped: Android's regex engine (ICU) refuses a bare "}" or "]"
    private val brackets = Regex("""\[[^\]]*\]|\{[^\}]*\}""")
    private val yearRe = Regex("""(?:^|[\s(.\-_])((?:19|20)\d\d)(?:[)\s.\-_]|$)""")
    // provider codes are upper case ("AR - ", "|EN| ", "4K-"); "Dune: Part Two" keeps its "Dune:"
    private val prefix = Regex("""^\s*(?:\|?\s*[A-Z0-9+]{2,4}\s*\|\s*|[A-Z0-9+]{2,4}\s*[-:]\s+|[A-Z0-9+]{2,4}-(?=\S))""")
    private val tags = Regex("""(?i)\b(?:4k|uhd|fhd|hd|sd|1080p|720p|2160p|hevc|x265|x264|hdr|multi[- ]?sub(?:s)?|vip|dubbed|subbed|nf|netflix)\b|مدبلج(?:ة)?|مترجم(?:ة)?""")
    private val marks = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val notWord = Regex("[^\\p{L}\\p{Nd}]+")

    /** Lower case, no accents, Arabic letter forms unified, only letters and digits. */
    fun norm(s: String): String {
        var t = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        t = t.replace(Regex("[\\u0300-\\u036f]"), "").replace(marks, "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
            .replace("&", "and")
        return t.replace(notWord, "")
    }

    /** The bare title and the year found in a provider's name, e.g. "AR - The Dark Knight (2008) [4K]". */
    fun clean(name: String): Pair<String, Int?> {
        var t = brackets.replace(name, " ").replace('_', ' ')
        if (!t.contains(' ') && t.count { it == '.' } >= 2) t = t.replace('.', ' ')
        while (true) { val n = prefix.replaceFirst(t, ""); if (n == t) break; t = n }
        var year: Int? = null
        yearRe.findAll(t).lastOrNull()?.let { m ->
            // a year that is the whole name ("2012", "1917") is the title, not the year
            val rest = t.removeRange(m.groups[1]!!.range)
            if (norm(rest).isNotEmpty()) { year = m.groupValues[1].toInt(); t = rest }
        }
        t = tags.replace(t, " ").replace(Regex("\\(\\s*\\)"), " ").trim().trim('-', '|', ':', ' ')
        return t to year
    }

    fun match(t: Table, item: Item, series: Boolean): Rated? {
        val (title, nameYear) = clean(item.name)
        val year = item.year.take(4).toIntOrNull()?.takeIf { it > 1900 } ?: nameYear
        val list = (if (series) t.series else t.movies)[norm(title)] ?: return null
        if (year == null) return list.first()
        return if (!series) list.filter { kotlin.math.abs(it.year - year) <= 1 }.minByOrNull { kotlin.math.abs(it.year - year) }
        // a series' year may be a later season's
        else list.filter { year >= it.year - 1 && year <= it.year + 25 }.minByOrNull { kotlin.math.abs(it.year - year) }
    }

    /** Ratings for a catalog, by item id. */
    fun rate(ctx: Context, items: List<Item>, series: Boolean): Map<String, Rated> {
        val t = table(ctx) ?: return emptyMap()
        val out = HashMap<String, Rated>()
        for (i in items) match(t, i, series)?.let { out[i.id] = it }
        return out
    }

    fun arabicGenres(r: Rated) = r.genres.mapNotNull { GENRES[it] }
}
