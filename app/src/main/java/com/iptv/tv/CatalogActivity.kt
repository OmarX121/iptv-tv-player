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
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.concurrent.thread

/** Movies or series: categories on the side, a featured card for the focused title, a poster grid, and search. */
class CatalogActivity : Activity() {
    companion object {
        fun start(ctx: Context, series: Boolean) =
            ctx.startActivity(Intent(ctx, CatalogActivity::class.java).putExtra("series", series))
        const val ALL = "__all"
        const val FAV = "__fav"
        const val NEW = "__new"
        fun favKey(series: Boolean) = if (series) "fav_series" else "fav_vod"
    }

    private var series = false
    private var items: List<Item> = emptyList()
    private var cats: List<Category> = emptyList()
    private var catNames: Map<String, String> = emptyMap()
    private var shown: List<Item> = emptyList()
    private var cat = ALL
    private var query = ""
    private lateinit var grid: RecyclerView
    private lateinit var catsRv: RecyclerView
    private lateinit var msg: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private fun favs(): Set<String> = prefs.getStringSet(favKey(series), emptySet())!!
    private val plots = HashMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_catalog)
        series = intent.getBooleanExtra("series", false)
        topBar(if (series) "المسلسلات" else "الأفلام", if (series) R.drawable.ic_series else R.drawable.ic_movie)
        findViewById<TextView>(R.id.catsTitle).text = if (series) "أقسام المسلسلات" else "أقسام الأفلام"
        findViewById<EditText>(R.id.search).hint = if (series) "ابحث عن أي مسلسل…" else "ابحث عن أي فيلم…"
        findViewById<TextView>(R.id.fType).text = if (series) "SERIES" else "MOVIE"
        grid = findViewById(R.id.grid)
        catsRv = findViewById(R.id.cats)
        msg = findViewById(R.id.msg)
        catsRv.layoutManager = LinearLayoutManager(this)
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        grid.layoutManager = GridLayoutManager(this, ((widthDp - 330) / 128).toInt().coerceIn(3, 9))
        grid.adapter = PosterAdapter()
        findViewById<View>(R.id.feature).visibility = View.INVISIBLE

        findViewById<EditText>(R.id.search).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                ui.removeCallbacks(applyR)
                query = s.toString().trim()
                ui.postDelayed(applyR, 350)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        load()
    }

    private val applyR = Runnable { apply() }

    override fun onResume() {
        super.onResume()
        if (cat == FAV) apply() else grid.adapter?.notifyDataSetChanged()
    }

    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null) }

    private fun load() {
        val cached = Catalog.items[series]
        if (cached != null) { items = cached; cats = Catalog.cats[series] ?: emptyList(); ready(); return }
        val c = Xtream.creds(this) ?: run { msg.text = "الأفلام والمسلسلات تحتاج اشتراك Xtream"; return }
        msg.text = "جارٍ التحميل…"
        thread {
            val r = runCatching {
                val cs = Xtream.categories(this, c, if (series) "get_series_categories" else "get_vod_categories")
                val its = Xtream.items(this, c, series) { n -> ui.post { msg.text = "جارٍ التحميل… $n" } }
                cs to its
            }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                r.onSuccess { (cs, its) ->
                    Catalog.items[series] = its; Catalog.cats[series] = cs
                    items = its; cats = cs; ready()
                }.onFailure { msg.text = "تعذّر التحميل: ${it.message}" }
            }
        }
    }

    private fun ready() {
        val used = items.mapTo(HashSet()) { it.category }
        catNames = cats.associate { it.id to it.name }
        val fixed = mutableListOf(Category(ALL, "الكل (${items.size})"))
        if (items.any { it.added > 0 }) fixed.add(Category(NEW, "✦ أُضيف حديثاً"))
        fixed.add(Category(FAV, "★ المفضلة"))
        cats = fixed + cats.filter { it.id in used }
        catsRv.adapter = CatAdapter()
        apply()
        catsRv.post { catsRv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun apply() {
        val q = query.lowercase()
        shown = when {
            q.isNotEmpty() -> items.filter { it.name.lowercase().contains(q) }
            cat == ALL -> items
            cat == NEW -> items.sortedByDescending { it.added }.take(300)
            cat == FAV -> favs().let { f -> items.filter { it.id in f } }
            else -> items.filter { it.category == cat }
        }
        msg.text = if (shown.isEmpty()) (if (cat == FAV && q.isEmpty()) "لا توجد مفضلة بعد\nاضغط ضغطة طويلة على أي بوستر" else "لا توجد نتائج") else ""
        grid.adapter?.notifyDataSetChanged()
        grid.scrollToPosition(0)
        shown.firstOrNull()?.let { feature(it) } ?: run { findViewById<View>(R.id.feature).visibility = View.INVISIBLE }
    }

    /** Shows the focused title in the card above the grid; movie plots are fetched after a short pause. */
    private var featured: Item? = null
    private fun feature(it: Item) {
        featured = it
        findViewById<View>(R.id.feature).visibility = View.VISIBLE
        findViewById<ImageView>(R.id.fImg).poster(it.poster)
        findViewById<TextView>(R.id.fTitle).text = it.name
        findViewById<TextView>(R.id.fCat).text = catNames[it.category].orEmpty()
        val r = it.rating.toDoubleOrNull()?.takeIf { x -> x > 0 }?.let { x -> "★ %.1f".format(x) }
        findViewById<TextView>(R.id.fMeta).text = listOfNotNull(it.year.ifBlank { null }, it.genre.ifBlank { null }, r).joinToString("  ·  ")
        val plot = it.plot.ifBlank { plots[it.id].orEmpty() }
        findViewById<TextView>(R.id.fPlot).text = plot
        ui.removeCallbacks(plotR)
        if (plot.isBlank() && !series) ui.postDelayed(plotR, 700)
    }
    private val plotR = Runnable {
        val it = featured ?: return@Runnable
        val c = Xtream.creds(this) ?: return@Runnable
        thread {
            val d = runCatching { Xtream.movieDetails(this, c, it) }.getOrNull() ?: return@thread
            ui.post {
                plots[it.id] = d.plot
                if (featured == it && !isFinishing) {
                    findViewById<TextView>(R.id.fPlot).text = d.plot
                    if (it.genre.isBlank() && d.genre.isNotBlank())
                        findViewById<TextView>(R.id.fMeta).text = listOfNotNull(it.year.ifBlank { d.year.ifBlank { null } }, d.genre,
                            d.duration.ifBlank { null }).joinToString("  ·  ")
                }
            }
        }
    }

    inner class CatAdapter : RecyclerView.Adapter<MainActivity.Row>() {
        override fun getItemCount() = cats.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            MainActivity.Row(LayoutInflater.from(p.context).inflate(R.layout.item_row, p, false)).also {
                it.num.visibility = View.GONE; it.logo.visibility = View.GONE
            }
        override fun onBindViewHolder(h: MainActivity.Row, i: Int) {
            val c = cats[i]
            h.name.text = c.name
            h.extra.text = ""
            h.itemView.isSelected = c.id == cat
            h.itemView.setOnClickListener {
                cat = c.id; query = ""; findViewById<EditText>(R.id.search).setText("")
                notifyDataSetChanged(); apply()
                grid.post { grid.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
            }
        }
    }

    class Card(v: View) : RecyclerView.ViewHolder(v) {
        val img: RatioImageView = v.findViewById(R.id.img)
        val name: TextView = v.findViewById(R.id.name)
        val badge: TextView = v.findViewById(R.id.badge)
        val year: TextView = v.findViewById(R.id.year)
        val type: TextView = v.findViewById(R.id.type)
    }

    inner class PosterAdapter : RecyclerView.Adapter<Card>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            Card(LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false)).also { it.itemView.zoomOnFocus() }
        override fun onBindViewHolder(h: Card, i: Int) {
            val it = shown[i]
            val fav = it.id in favs()
            h.name.text = it.name
            h.year.text = it.year
            h.type.text = if (fav) "★" else if (series) "مسلسل" else "فيلم"
            val r = it.rating.toDoubleOrNull()
            h.badge.visibility = if (r != null && r > 0) View.VISIBLE else View.GONE
            h.badge.text = if (r != null) "★ %.1f".format(r) else ""
            h.img.poster(it.poster)
            h.itemView.setOnClickListener { _ -> DetailActivity.start(this@CatalogActivity, it, series) }
            h.itemView.setOnFocusChangeListener { v, has ->
                v.animate().scaleX(if (has) 1.07f else 1f).scaleY(if (has) 1.07f else 1f).setDuration(120).start()
                v.elevation = if (has) 12f else 0f
                if (has) feature(it)
            }
            h.itemView.setOnLongClickListener { _ ->
                val f = favs().toMutableSet()
                if (!f.remove(it.id)) f.add(it.id)
                prefs.edit().putStringSet(favKey(series), f).apply()
                notifyItemChanged(i)
                true
            }
        }
    }
}
