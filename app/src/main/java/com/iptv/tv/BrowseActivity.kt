package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.concurrent.thread

/** One grid over everything: search, favorites, or continue watching. */
class BrowseActivity : Activity() {
    companion object {
        const val SEARCH = "search"; const val FAVS = "favs"; const val CONTINUE = "continue"; const val TOP = "top"
        fun start(ctx: Context, mode: String) = ctx.startActivity(Intent(ctx, BrowseActivity::class.java).putExtra("mode", mode))
    }

    /** A card in the grid. */
    private class Entry(val kind: String, val title: String, val sub: String, val image: String, val rating: String,
                        val progress: Int = -1, val channel: Channel? = null, val item: Item? = null, val watched: Watched? = null,
                        val imdb: Rated? = null)

    private lateinit var mode: String
    private lateinit var grid: RecyclerView
    private lateinit var msg: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private var channels: List<Channel> = emptyList()
    private var shown: List<Entry> = emptyList()
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browse)
        mode = intent.getStringExtra("mode") ?: SEARCH
        when (mode) {
            SEARCH -> topBar("البحث", R.drawable.ic_search)
            FAVS -> topBar("المفضلة", R.drawable.ic_fav)
            TOP -> topBar("تستاهل المشاهدة · IMDb", R.drawable.ic_star)
            else -> topBar("متابعة المشاهدة", R.drawable.ic_history)
        }
        grid = findViewById(R.id.grid)
        msg = findViewById(R.id.msg)
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        grid.layoutManager = GridLayoutManager(this, ((widthDp - 60) / 140).toInt().coerceIn(3, 10))
        grid.adapter = Adapter()
        val search = findViewById<EditText>(R.id.search)
        if (mode != SEARCH) search.visibility = View.GONE
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { query = s.toString().trim(); ui.removeCallbacks(fill); ui.postDelayed(fill, 400) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        intent.getStringExtra("q")?.takeIf { it.isNotBlank() }?.let { search.setText(it); search.setSelection(it.length) }
        load()
    }

    override fun onResume() { super.onResume(); if (mode != SEARCH && mode != TOP) fill.run() }
    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null) }

    /** Loads what the grid draws from: the saved channel list and, with an Xtream account, movies and series. */
    private fun load() {
        if (mode == CONTINUE) { fill.run(); return }
        if (mode == TOP) { loadTop(); return }
        msg.text = "جارٍ التحميل…"
        thread {
            val ch = runCatching { Playlist.cached(this) }.getOrDefault(emptyList())
            val c = Xtream.creds(this)
            if (c != null) for (series in listOf(false, true)) if (Catalog.items[series] == null) {
                runCatching { Catalog.items[series] = Xtream.items(this, c, series) }
            }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                channels = ch
                fill.run()
                if (mode == SEARCH) findViewById<EditText>(R.id.search).requestFocus()
            }
        }
    }

    // ---- worth watching: the library's strongest titles on IMDb, by kind and genre ----
    private var topKind = 0           // 0 all, 1 movies, 2 series
    private var topGenre: String? = null
    private var top: List<Entry> = emptyList()

    private fun loadTop() {
        msg.text = "جارٍ تجهيز تقييمات IMDb…"
        thread {
            val all = ArrayList<Pair<Entry, Rated>>()
            for (s in listOf(false, true)) {
                val its = runCatching { Catalog.ensure(this, s) }.getOrNull().orEmpty()
                val r = runCatching { Catalog.ensureRated(this, s) }.getOrDefault(emptyMap())
                for (i in its) r[i.id]?.let { all += itEntry(i, s).let { e -> Entry(e.kind, e.title, e.sub, e.image, "", item = i, imdb = it) } to it }
            }
            val sorted = all.sortedByDescending { it.second.score }.map { it.first }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                top = sorted
                if (top.isEmpty()) {
                    msg.text = Ratings.lastError?.let { "تعذّر تحميل تقييمات IMDb\n($it)\nتأكد من الاتصال وارجع لها بعد شوي" }
                        ?: "ما لقينا أفلام أو مسلسلات من مكتبتك في قائمة IMDb"
                    return@post
                }
                filters()
                fill.run()
                grid.post { grid.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
            }
        }
    }

    /** Chips: all / movies / series, then the genres found. */
    private fun filters() {
        val box = findViewById<android.widget.LinearLayout>(R.id.filters)
        box.removeAllViews()
        findViewById<View>(R.id.filtersBox).visibility = View.VISIBLE
        val count = HashMap<String, Int>()
        top.forEach { e -> e.imdb!!.genres.forEach { count[it] = (count[it] ?: 0) + 1 } }
        val genres = Ratings.GENRES.keys.filter { (count[it] ?: 0) >= 6 }.sortedByDescending { count[it] }.take(12)
        val chips = listOf("الكل" to { topKind = 0; topGenre = null }, "أفلام" to { topKind = 1; topGenre = null },
            "مسلسلات" to { topKind = 2; topGenre = null }) +
            genres.map { g -> Ratings.GENRES[g]!! to { topGenre = g } }
        val views = ArrayList<android.widget.Button>()
        fun mark() = views.forEachIndexed { n, b ->
            b.alpha = if ((n < 3 && n == topKind && topGenre == null) || (n >= 3 && genres[n - 3] == topGenre)) 1f else 0.6f
        }
        for ((label, act) in chips) {
            val b = android.widget.Button(this, null, 0, R.style.Chip)
            b.text = label
            b.layoutParams = android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (10 * resources.displayMetrics.density).toInt() }
            b.setOnClickListener { act(); mark(); fill.run(); grid.scrollToPosition(0) }
            views += b; box.addView(b)
        }
        mark()
    }

    private val fill = Runnable {
        val q = query.lowercase()
        shown = when (mode) {
            TOP -> top.asSequence().filter { e ->
                (topKind == 0 || (topKind == 1) == (e.kind == "movie")) && (topGenre == null || topGenre in e.imdb!!.genres)
            }.take(300).toList()
            CONTINUE -> Resume.continueList(this).map {
                Entry(it.kind, it.title, it.subtitle, it.poster, "", if (it.dur > 0) (it.pos * 1000 / it.dur).toInt() else -1, watched = it)
            }
            FAVS -> {
                val fc = prefs.getStringSet("favs", emptySet())!!
                val fm = prefs.getStringSet(CatalogActivity.favKey(false), emptySet())!!
                val fs = prefs.getStringSet(CatalogActivity.favKey(true), emptySet())!!
                channels.filter { it.url in fc }.map { chEntry(it) } +
                    Catalog.items[false].orEmpty().filter { it.id in fm }.map { itEntry(it, false) } +
                    Catalog.items[true].orEmpty().filter { it.id in fs }.map { itEntry(it, true) }
            }
            else -> if (q.length < 2) emptyList() else
                channels.asSequence().filter { it.name.lowercase().contains(q) }.take(60).map { chEntry(it) }.toList() +
                    Catalog.items[false].orEmpty().asSequence().filter { it.name.lowercase().contains(q) }.take(120).map { itEntry(it, false) }.toList() +
                    Catalog.items[true].orEmpty().asSequence().filter { it.name.lowercase().contains(q) }.take(120).map { itEntry(it, true) }.toList()
        }
        msg.text = when {
            shown.isNotEmpty() -> ""
            mode == TOP -> "لا يوجد في هذا النوع"
            mode == SEARCH && q.length < 2 -> "اكتب اسم قناة أو فيلم أو مسلسل"
            mode == SEARCH -> "لا توجد نتائج لـ «$query»"
            mode == FAVS -> "لا توجد مفضلة بعد\nضغطة طويلة على أي قناة أو بوستر تضيفه هنا"
            else -> "لا يوجد شيء لمتابعته بعد"
        }
        grid.adapter?.notifyDataSetChanged()
    }

    private fun chEntry(c: Channel) = Entry("live", c.name, c.group, c.logo, "", channel = c)
    private fun itEntry(i: Item, series: Boolean) =
        Entry(if (series) "series" else "movie", i.name, i.year, i.poster, i.rating, item = i, imdb = Catalog.rated[series]?.get(i.id))

    private fun open(e: Entry) {
        when {
            e.channel != null -> startActivity(Intent(this, MainActivity::class.java).putExtra("play", e.channel.url))
            e.item != null -> DetailActivity.start(this, e.item, e.kind == "series")
            e.watched != null -> e.watched.let {
                PlayerActivity.start(this, listOf(PlayerActivity.Entry(it.key, it.url, it.title, it.subtitle, it.poster, it.kind, it.itemId)), 0)
            }
        }
    }

    inner class Adapter : RecyclerView.Adapter<CatalogActivity.Card>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            CatalogActivity.Card(LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false)).also { it.itemView.zoomOnFocus(1.07f) }
        override fun onBindViewHolder(h: CatalogActivity.Card, i: Int) {
            val e = shown[i]
            h.img.ratio = if (e.kind == "live") 0.75f else 1.5f
            h.img.scaleType = if (e.kind == "live") ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            h.img.poster(e.image)
            h.name.text = e.title
            h.year.text = e.sub
            h.type.text = when (e.kind) { "live" -> "قناة"; "series", "episode" -> "مسلسل"; else -> "فيلم" }
            val b = e.imdb?.let { "IMDb %.1f".format(it.rating) } ?: e.rating.toDoubleOrNull()?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }
            h.badge.visibility = if (b != null) View.VISIBLE else View.GONE
            h.badge.text = b.orEmpty()
            h.itemView.findViewById<ProgressBar>(R.id.prog).apply {
                visibility = if (e.progress >= 0) View.VISIBLE else View.GONE
                if (e.progress >= 0) progress = e.progress
            }
            h.itemView.setOnClickListener { open(e) }
        }
    }
}
