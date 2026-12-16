package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlin.concurrent.thread

/** A movie or a series: poster, story, play/resume, and for series the seasons and episodes. */
class DetailActivity : Activity() {
    companion object {
        private var pending: Item? = null
        fun start(ctx: Context, item: Item, series: Boolean) {
            pending = item
            ctx.startActivity(Intent(ctx, DetailActivity::class.java).putExtra("series", series))
        }
    }

    private lateinit var item: Item
    private var series = false
    private var details: Details? = null
    private var season = 1
    private var seasonList: List<Int> = emptyList()
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private lateinit var c: Xtream.Creds

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        item = pending ?: run { finish(); return }
        c = Xtream.creds(this) ?: run { finish(); return }
        series = intent.getBooleanExtra("series", false)

        findViewById<TextView>(R.id.title).text = item.name
        findViewById<ImageView>(R.id.poster).clipToOutline = true
        if (item.poster.isNotBlank()) {
            findViewById<ImageView>(R.id.poster).load(item.poster)
            findViewById<ImageView>(R.id.backdrop).load(item.poster)
        }
        findViewById<Button>(R.id.fav).setOnClickListener { toggleFav() }
        updateFav()
        val play = findViewById<Button>(R.id.play)
        play.setOnClickListener { playFrom(resume = false) }
        findViewById<Button>(R.id.resume).setOnClickListener { playFrom(resume = true) }
        play.requestFocus()

        findViewById<TextView>(R.id.msg).text = "جارٍ تحميل التفاصيل…"
        thread {
            val r = runCatching { if (series) Xtream.seriesDetails(this, c, item) else Xtream.movieDetails(this, c, item) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                r.onSuccess { show(it) }.onFailure {
                    findViewById<TextView>(R.id.msg).text = "تعذّر تحميل التفاصيل: ${it.message}"
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshResume()
        findViewById<RecyclerView>(R.id.episodes).adapter?.notifyDataSetChanged()
    }

    private fun show(d: Details) {
        details = d
        findViewById<TextView>(R.id.msg).text = ""
        findViewById<TextView>(R.id.title).text = d.title
        val r = Catalog.rated[series]?.get(item.id)?.let { "IMDb %.1f (${it.votesText} تقييم)".format(it.rating) }
            ?: d.rating.toDoubleOrNull()?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }
        findViewById<TextView>(R.id.meta).text =
            listOfNotNull(d.year.ifBlank { null }, d.genre.ifBlank { null }, d.duration.ifBlank { null }, r).joinToString("  ·  ")
        findViewById<TextView>(R.id.plot).text = d.plot
        findViewById<TextView>(R.id.people).text = listOfNotNull(
            d.director.ifBlank { null }?.let { "إخراج: $it" }, d.cast.ifBlank { null }?.let { "بطولة: $it" }).joinToString("\n")
        if (d.poster.isNotBlank()) findViewById<ImageView>(R.id.poster).load(d.poster)
        (d.backdrop.ifBlank { d.poster }).takeIf { it.isNotBlank() }?.let { findViewById<ImageView>(R.id.backdrop).load(it) }

        if (series) {
            if (d.episodes.isEmpty()) { findViewById<TextView>(R.id.msg).text = "لا توجد حلقات"; return }
            seasonList = d.episodes.map { it.season }.distinct()
            // open on the season of the last episode watched
            val last = Resume.all(this).firstOrNull { it.kind == "episode" && it.itemId == item.id }
            season = d.episodes.firstOrNull { epKey(it) == last?.key }?.season ?: seasonList.first()
            val sv = findViewById<RecyclerView>(R.id.seasons)
            sv.visibility = if (seasonList.size > 1) View.VISIBLE else View.GONE
            sv.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
            sv.adapter = SeasonAdapter()
            val ev = findViewById<RecyclerView>(R.id.episodes)
            ev.visibility = View.VISIBLE
            ev.layoutManager = LinearLayoutManager(this)
            ev.adapter = EpisodeAdapter()
            findViewById<Button>(R.id.play).text = "الحلقة الأولى"
        }
        refreshResume()
    }

    private fun epKey(e: Episode) = "ep:${e.id}"
    private fun movieKey() = "vod:${item.id}"

    private fun episodesOf(s: Int) = details?.episodes?.filter { it.season == s }.orEmpty()

    private fun entries(): List<PlayerActivity.Entry> = details!!.episodes.map {
        PlayerActivity.Entry(epKey(it), c.episode(it.id, it.ext), details!!.title,
            "م${it.season} ح${it.num}" + if (it.title.isNotBlank() && !it.title.contains(details!!.title)) " · ${it.title}" else "",
            item.poster, "episode", item.id)
    }


    /** The resume button: the movie's saved position, or the series' last unfinished (or next) episode. */
    private fun refreshResume() {
        val b = findViewById<Button>(R.id.resume)
        val d = details
        if (!series) {
            val pos = Resume.position(this, movieKey())
            b.visibility = if (pos > 0) View.VISIBLE else View.GONE
            b.text = "متابعة (${fmt(pos)})"
            return
        }
        if (d == null) { b.visibility = View.GONE; return }
        val last = Resume.all(this).firstOrNull { it.kind == "episode" && it.itemId == item.id }
        val i = d.episodes.indexOfFirst { epKey(it) == last?.key }
        if (i < 0) { b.visibility = View.GONE; return }
        val e = d.episodes[i]
        val unfinished = Resume.position(this, epKey(e)) > 0
        val target = if (unfinished) e else d.episodes.getOrNull(i + 1)
        if (target == null) { b.visibility = View.GONE; return }
        b.visibility = View.VISIBLE
        b.text = if (unfinished) "متابعة م${e.season} ح${e.num}" else "التالية م${target.season} ح${target.num}"
        b.tag = d.episodes.indexOf(target)
    }

    private fun playFrom(resume: Boolean) {
        if (!series) {
            val e = PlayerActivity.Entry(movieKey(), c.movie(item.id, item.ext), details?.title ?: item.name, "",
                item.poster, "movie", item.id)
            if (!resume) Resume.save(this, Watched(e.key, e.title, "", e.poster, e.url, 0, 0, "movie", item.id, 0))
            PlayerActivity.start(this, listOf(e), 0)
            return
        }
        val d = details ?: return
        if (d.episodes.isEmpty()) return
        val idx = if (resume) (findViewById<Button>(R.id.resume).tag as? Int ?: 0) else 0
        PlayerActivity.start(this, entries(), idx)
    }

    private fun favKey() = CatalogActivity.favKey(series)
    private fun isFav() = item.id in prefs.getStringSet(favKey(), emptySet())!!
    private fun toggleFav() {
        val f = prefs.getStringSet(favKey(), emptySet())!!.toMutableSet()
        if (!f.remove(item.id)) f.add(item.id)
        prefs.edit().putStringSet(favKey(), f).apply()
        updateFav()
    }
    private fun updateFav() {
        findViewById<Button>(R.id.fav).text = if (isFav()) "في المفضلة ✓" else "أضف للمفضلة"
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    inner class SeasonAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = seasonList.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
            val b = Button(p.context, null, 0, R.style.ActionBtn)
            b.layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = (10 * resources.displayMetrics.density).toInt() }
            return object : RecyclerView.ViewHolder(b) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            val s = seasonList[i]
            val b = h.itemView as Button
            b.text = if (s == season) "● الموسم $s" else "الموسم $s"
            b.setOnClickListener {
                season = s
                notifyDataSetChanged()
                findViewById<RecyclerView>(R.id.episodes).let { it.adapter?.notifyDataSetChanged(); it.scrollToPosition(0) }
            }
        }
    }

    class EpRow(v: View) : RecyclerView.ViewHolder(v) {
        val img: ImageView = v.findViewById(R.id.img)
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
        val prog: ProgressBar = v.findViewById(R.id.prog)
    }

    inner class EpisodeAdapter : RecyclerView.Adapter<EpRow>() {
        private val saved get() = Resume.all(this@DetailActivity).associateBy { it.key }
        private var cache: Map<String, Watched> = emptyMap()
        override fun getItemCount() = episodesOf(season).size.also { cache = saved }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            EpRow(LayoutInflater.from(p.context).inflate(R.layout.item_episode, p, false))
        override fun onBindViewHolder(h: EpRow, i: Int) {
            val e = episodesOf(season)[i]
            h.name.text = "الحلقة ${e.num}" + if (e.title.isNotBlank()) " · ${e.title}" else ""
            h.sub.text = listOf(e.duration, e.plot).filter { it.isNotBlank() }.joinToString(" — ")
            val img = e.image.ifBlank { item.poster }
            if (img.isNotBlank()) h.img.load(img) { crossfade(false) } else h.img.setImageDrawable(null)
            val w = cache[epKey(e)]
            if (w != null && w.dur > 0) {
                h.prog.visibility = View.VISIBLE
                h.prog.progress = (w.pos * 1000 / w.dur).toInt().coerceIn(0, 1000)
            } else h.prog.visibility = View.GONE
            h.itemView.setOnClickListener {
                PlayerActivity.start(this@DetailActivity, entries(), details!!.episodes.indexOf(e))
            }
        }
    }
}
