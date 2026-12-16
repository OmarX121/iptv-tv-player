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
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlin.concurrent.thread

/** Movies or series: categories on the side, a poster grid, and search. */
class CatalogActivity : Activity() {
    companion object {
        fun start(ctx: Context, series: Boolean) =
            ctx.startActivity(Intent(ctx, CatalogActivity::class.java).putExtra("series", series))
        const val ALL = "__all"
        const val FAV = "__fav"
        fun favKey(series: Boolean) = if (series) "fav_series" else "fav_vod"
    }

    private var series = false
    private var items: List<Item> = emptyList()
    private var cats: List<Category> = emptyList()
    private var shown: List<Item> = emptyList()
    private var cat = ALL
    private var query = ""
    private lateinit var grid: RecyclerView
    private lateinit var catsRv: RecyclerView
    private lateinit var msg: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private fun favs(): Set<String> = prefs.getStringSet(favKey(series), emptySet())!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_catalog)
        series = intent.getBooleanExtra("series", false)
        findViewById<TextView>(R.id.heading).text = if (series) "المسلسلات" else "الأفلام"
        grid = findViewById(R.id.grid)
        catsRv = findViewById(R.id.cats)
        msg = findViewById(R.id.msg)
        catsRv.layoutManager = LinearLayoutManager(this)
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        grid.layoutManager = GridLayoutManager(this, ((widthDp - 290) / 135).toInt().coerceIn(3, 9))
        grid.adapter = PosterAdapter()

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
        cats = listOf(Category(ALL, "الكل"), Category(FAV, "★ المفضلة")) + cats.filter { it.id in used }
        catsRv.adapter = CatAdapter()
        apply()
        catsRv.post { catsRv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun apply() {
        val q = query.lowercase()
        shown = when {
            q.isNotEmpty() -> items.filter { it.name.lowercase().contains(q) }
            cat == ALL -> items
            cat == FAV -> favs().let { f -> items.filter { it.id in f } }
            else -> items.filter { it.category == cat }
        }
        val name = if (q.isNotEmpty()) "نتائج البحث: $query" else cats.firstOrNull { it.id == cat }?.name.orEmpty()
        findViewById<TextView>(R.id.catTitle).text = "$name  (${shown.size})"
        msg.text = if (shown.isEmpty()) (if (cat == FAV && q.isEmpty()) "لا توجد مفضلة بعد\nاضغط ضغطة طويلة على أي بوستر" else "لا توجد نتائج") else ""
        grid.adapter?.notifyDataSetChanged()
        grid.scrollToPosition(0)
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
    }

    inner class PosterAdapter : RecyclerView.Adapter<Card>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            Card(LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false)).also { it.itemView.zoomOnFocus() }
        override fun onBindViewHolder(h: Card, i: Int) {
            val it = shown[i]
            val fav = it.id in favs()
            h.name.text = (if (fav) "★ " else "") + it.name
            val r = it.rating.toDoubleOrNull()
            h.badge.visibility = if (r != null && r > 0) View.VISIBLE else View.GONE
            h.badge.text = if (r != null) "★ %.1f".format(r) else ""
            if (it.poster.isNotBlank()) h.img.load(it.poster) { crossfade(false) } else h.img.setImageDrawable(null)
            h.itemView.setOnClickListener { _ -> DetailActivity.start(this@CatalogActivity, it, series) }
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
