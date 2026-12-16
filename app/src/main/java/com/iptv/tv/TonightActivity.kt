package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import kotlin.concurrent.thread

/** One suggestion at a time, picked for the viewer; "another one" draws again. */
class TonightActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private var movies: List<Item> = emptyList()
    private var series: List<Item> = emptyList()
    private var catNames: Map<String, String> = emptyMap()
    private var taste: Tonight.Taste? = null
    private var kind = Tonight.BOTH
    private val shown = HashSet<String>()
    private var pick: Tonight.Pick? = null
    private lateinit var msg: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tonight)
        topBar("وش أشوف الليلة؟", R.drawable.ic_spark)
        msg = findViewById(R.id.msg)
        findViewById<View>(R.id.poster).clipToOutline = true
        kind = prefs.getInt("tonightKind", Tonight.BOTH)
        mapOf(R.id.kAll to Tonight.BOTH, R.id.kMovies to Tonight.MOVIES, R.id.kSeries to Tonight.SERIES).forEach { (id, k) ->
            findViewById<View>(id).setOnClickListener { kind = k; prefs.edit().putInt("tonightKind", k).apply(); marks(); next() }
        }
        marks()
        findViewById<View>(R.id.another).setOnClickListener { next() }
        findViewById<View>(R.id.details).setOnClickListener { pick?.let { DetailActivity.start(this, it.item, it.series) } }
        findViewById<View>(R.id.play).setOnClickListener { play() }
        load()
    }

    private fun marks() {
        listOf(R.id.kAll to Tonight.BOTH, R.id.kMovies to Tonight.MOVIES, R.id.kSeries to Tonight.SERIES).forEach { (id, k) ->
            findViewById<Button>(id).alpha = if (k == kind) 1f else 0.55f
        }
    }

    private fun load() {
        val c = Xtream.creds(this)
        if (c == null) { msg.text = "الاقتراحات تحتاج اشتراك Xtream (أفلام ومسلسلات)"; return }
        msg.text = "OR يدوّر لك على شي يناسبك…"
        thread {
            for (s in listOf(false, true)) {
                if (Catalog.items[s] == null) runCatching { Catalog.items[s] = Xtream.items(this, c, s) }
                if (Catalog.cats[s] == null) runCatching {
                    Catalog.cats[s] = Xtream.categories(this, c, if (s) "get_series_categories" else "get_vod_categories")
                }
            }
            // IMDb gives genres the movie lists lack, and a fairer rating
            fun enrich(list: List<Item>, s: Boolean): List<Item> {
                val r = Catalog.rated[s] ?: runCatching { Ratings.rate(this, list, s) }.getOrDefault(emptyMap())
                    .also { if (it.isNotEmpty()) Catalog.rated[s] = it }
                if (r.isEmpty()) return list
                return list.map { i ->
                    val x = r[i.id] ?: return@map i
                    i.copy(rating = "%.1f".format(java.util.Locale.US, x.score),
                        genre = i.genre.ifBlank { Ratings.arabicGenres(x).joinToString(", ") })
                }
            }
            val m = enrich(Catalog.items[false].orEmpty(), false)
            val sr = enrich(Catalog.items[true].orEmpty(), true)
            val names = HashMap<String, String>()
            Catalog.cats[false].orEmpty().forEach { names["m:${it.id}"] = it.name }
            Catalog.cats[true].orEmpty().forEach { names["s:${it.id}"] = it.name }
            val t = Tonight.taste(m, sr, Resume.all(this),
                prefs.getStringSet(CatalogActivity.favKey(false), emptySet())!!,
                prefs.getStringSet(CatalogActivity.favKey(true), emptySet())!!)
            ui.post {
                if (isFinishing || isDestroyed) return@post
                movies = m; series = sr; catNames = names; taste = t
                if (m.isEmpty() && sr.isEmpty()) { msg.text = "تعذّر تحميل المكتبة — تأكد من الاتصال"; return@post }
                next()
                findViewById<View>(R.id.play).requestFocus()
            }
        }
    }

    private fun next() {
        val t = taste ?: return
        var p = Tonight.pick(movies, series, kind, t, shown, catNames)
        if (p == null && shown.isNotEmpty()) { shown.clear(); p = Tonight.pick(movies, series, kind, t, shown, catNames) }
        pick = p
        val card = findViewById<View>(R.id.card)
        if (p == null) { card.visibility = View.INVISIBLE; msg.text = "ما فيه شي جديد هنا — جرّب نوع ثاني"; return }
        shown += (if (p.series) "s:" else "m:") + p.item.id
        msg.text = ""
        card.visibility = View.VISIBLE
        card.alpha = 0f
        card.animate().alpha(1f).setDuration(250).start()
        val i = p.item
        findViewById<TextView>(R.id.title).text = i.name
        findViewById<TextView>(R.id.reason).text = p.reason
        val r = i.rating.toDoubleOrNull()?.takeIf { it > 0 }
        findViewById<TextView>(R.id.meta).text = listOfNotNull(
            if (p.series) "مسلسل" else "فيلم", i.year.takeIf { it.isNotBlank() },
            Catalog.rated[p.series]?.get(i.id)?.let { "IMDb %.1f (${it.votesText} تقييم)".format(it.rating) } ?: r?.let { "★ %.1f".format(it) },
            catNames[(if (p.series) "s:" else "m:") + i.category], i.genre.takeIf { it.isNotBlank() },
        ).joinToString("  ·  ")
        val plot = findViewById<TextView>(R.id.plot)
        plot.text = i.plot
        findViewById<Button>(R.id.play).text = if (p.series) "افتح المسلسل" else "شغّل الآن"
        findViewById<ImageView>(R.id.poster).poster(i.poster)
        findViewById<ImageView>(R.id.backdrop).poster(i.poster)
        if (!p.series) {
            // a movie's story and wide picture come from its own page
            val c = Xtream.creds(this) ?: return
            thread {
                val d = runCatching { Xtream.movieDetails(this, c, i) }.getOrNull()
                ui.post {
                    if (pick !== p || d == null || isDestroyed) return@post
                    if (d.plot.isNotBlank()) plot.text = d.plot
                    if (d.backdrop.isNotBlank()) findViewById<ImageView>(R.id.backdrop).poster(d.backdrop)
                }
            }
        }
    }

    private fun play() {
        val p = pick ?: return
        if (p.series) { DetailActivity.start(this, p.item, true); return }
        val c = Xtream.creds(this) ?: return
        val i = p.item
        val e = PlayerActivity.Entry("vod:${i.id}", c.movie(i.id, i.ext), i.name, "", i.poster, "movie", i.id)
        if (Resume.position(this, e.key) == 0L) Resume.save(this, Watched(e.key, e.title, "", e.poster, e.url, 0, 0, "movie", i.id, 0))
        PlayerActivity.start(this, listOf(e), 0)
    }

    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null) }
}
