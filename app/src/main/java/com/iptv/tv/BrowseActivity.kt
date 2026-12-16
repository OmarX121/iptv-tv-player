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
        const val SEARCH = "search"; const val FAVS = "favs"; const val CONTINUE = "continue"
        fun start(ctx: Context, mode: String) = ctx.startActivity(Intent(ctx, BrowseActivity::class.java).putExtra("mode", mode))
    }

    /** A card in the grid. */
    private class Entry(val kind: String, val title: String, val sub: String, val image: String, val rating: String,
                        val progress: Int = -1, val channel: Channel? = null, val item: Item? = null, val watched: Watched? = null)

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

    override fun onResume() { super.onResume(); if (mode != SEARCH) fill.run() }
    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null) }

    /** Loads what the grid draws from: the saved channel list and, with an Xtream account, movies and series. */
    private fun load() {
        if (mode == CONTINUE) { fill.run(); return }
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

    private val fill = Runnable {
        val q = query.lowercase()
        shown = when (mode) {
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
            mode == SEARCH && q.length < 2 -> "اكتب اسم قناة أو فيلم أو مسلسل"
            mode == SEARCH -> "لا توجد نتائج لـ «$query»"
            mode == FAVS -> "لا توجد مفضلة بعد\nضغطة طويلة على أي قناة أو بوستر تضيفه هنا"
            else -> "لا يوجد شيء لمتابعته بعد"
        }
        grid.adapter?.notifyDataSetChanged()
    }

    private fun chEntry(c: Channel) = Entry("live", c.name, c.group, c.logo, "", channel = c)
    private fun itEntry(i: Item, series: Boolean) =
        Entry(if (series) "series" else "movie", i.name, i.year, i.poster, i.rating, item = i)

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
            val r = e.rating.toDoubleOrNull()
            h.badge.visibility = if (r != null && r > 0) View.VISIBLE else View.GONE
            h.badge.text = if (r != null) "★ %.1f".format(r) else ""
            h.itemView.findViewById<ProgressBar>(R.id.prog).apply {
                visibility = if (e.progress >= 0) View.VISIBLE else View.GONE
                if (e.progress >= 0) progress = e.progress
            }
            h.itemView.setOnClickListener { open(e) }
        }
    }
}
