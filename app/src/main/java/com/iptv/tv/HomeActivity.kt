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
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Start screen: live, movies and series, the account's state, and what to continue watching. */
class HomeActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private var cont: List<Watched> = emptyList()
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        listOf(R.id.tileLive, R.id.tileMovies, R.id.tileSeries).forEach { id ->
            findViewById<View>(id).apply {
                alpha = 0.8f
                setOnFocusChangeListener { v, has ->
                    v.animate().scaleX(if (has) 1.05f else 1f).scaleY(if (has) 1.05f else 1f)
                        .alpha(if (has) 1f else 0.8f).setDuration(140).start()
                }
            }
        }
        findViewById<View>(R.id.tileLive).setOnClickListener { startActivity(Intent(this, MainActivity::class.java)) }
        findViewById<View>(R.id.tileMovies).setOnClickListener { openCatalog(false) }
        findViewById<View>(R.id.tileSeries).setOnClickListener { openCatalog(true) }
        findViewById<View>(R.id.settings).setOnClickListener {
            startActivityForResult(Intent(this, SetupActivity::class.java), 1)
        }
        findViewById<View>(R.id.update).setOnClickListener { Updater.check(this, manual = true) }

        val rv = findViewById<RecyclerView>(R.id.cont)
        rv.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rv.adapter = ContAdapter()

        App.lastCrash(this)?.let { Toast.makeText(this, "حدث خطأ في المرة السابقة:\n$it", Toast.LENGTH_LONG).show() }
        findViewById<View>(R.id.tileLive).requestFocus()
        if (!Playlist.isConfigured(this)) startActivityForResult(Intent(this, SetupActivity::class.java), 1)
        else loadAccount()
        Updater.check(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1) return
        if (resultCode == RESULT_OK) {
            Catalog.items.clear(); Catalog.cats.clear()
            prefs.edit().remove("activeServer").apply()
            loadAccount()
        } else if (!Playlist.isConfigured(this)) finish()
    }

    override fun onResume() {
        super.onResume()
        cont = Resume.continueList(this)
        findViewById<View>(R.id.contTitle).visibility = if (cont.isEmpty()) View.GONE else View.VISIBLE
        findViewById<RecyclerView>(R.id.cont).let { it.visibility = if (cont.isEmpty()) View.GONE else View.VISIBLE; it.adapter?.notifyDataSetChanged() }
        ui.post(clock)
    }

    override fun onPause() { super.onPause(); ui.removeCallbacks(clock) }

    private val clock = object : Runnable {
        override fun run() {
            findViewById<TextView>(R.id.clock).text = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            ui.postDelayed(this, 20_000)
        }
    }

    private fun xtream() = prefs.getString("m3u", "").orEmpty().isBlank()

    private fun openCatalog(series: Boolean) {
        if (!xtream()) {
            Toast.makeText(this, "الأفلام والمسلسلات تحتاج بيانات Xtream (السيرفر واسم المستخدم وكلمة المرور)", Toast.LENGTH_LONG).show()
            return
        }
        CatalogActivity.start(this, series)
    }

    /** Finds a server that answers (main, then backup), remembers it, and shows the subscription state. */
    private fun loadAccount() {
        val acc = findViewById<TextView>(R.id.account)
        val m = !xtream()
        findViewById<TextView>(R.id.moviesSub).text = if (m) "تحتاج اشتراك Xtream" else ""
        findViewById<TextView>(R.id.seriesSub).text = if (m) "تحتاج اشتراك Xtream" else ""
        if (m) { acc.text = "قائمة M3U"; return }
        acc.text = "جارٍ الاتصال بالسيرفر…"
        val u = prefs.getString("user", "").orEmpty().trim()
        val pw = prefs.getString("pass", "").orEmpty().trim()
        val servers = listOf("server", "server2").map { prefs.getString(it, "").orEmpty().trim().trimEnd('/') }
            .filter { it.isNotBlank() }.map { if (it.contains("://")) it else "http://$it" }
        thread {
            var res: Result<Pair<String, Account>> = Result.failure(Exception("لا يوجد سيرفر"))
            for (s in servers) {
                res = runCatching { s to Xtream.account(this, Xtream.Creds(s, u, pw)) }
                if (res.isSuccess) break
            }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                res.onSuccess { (s, a) ->
                    prefs.edit().putString("activeServer", s).apply()
                    val st = when (a.status.lowercase()) {
                        "active" -> "✓ الاشتراك فعّال"; "expired" -> "✗ الاشتراك منتهي"
                        "banned" -> "✗ الحساب محظور"; "disabled" -> "✗ الحساب موقوف"
                        "" -> "✗ بيانات الدخول غير صحيحة"; else -> a.status
                    }
                    val exp = a.expires?.let { "ينتهي ${SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date(it))}" }
                        ?: if (a.status.equals("active", true)) "بدون تاريخ انتهاء" else null
                    val con = if (a.maxConnections.isNotBlank()) "الأجهزة ${a.activeConnections.ifBlank { "0" }}/${a.maxConnections}" else null
                    acc.text = listOfNotNull(st, exp, con).joinToString("   ·   ")
                }.onFailure { acc.text = "تعذّر الاتصال بالسيرفر: ${it.message}" }
            }
        }
    }

    inner class ContAdapter : RecyclerView.Adapter<CatalogActivity.Card>() {
        override fun getItemCount() = cont.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int): CatalogActivity.Card {
            val v = LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false)
            v.layoutParams = v.layoutParams.apply { width = (140 * resources.displayMetrics.density).toInt() }
            v.zoomOnFocus()
            return CatalogActivity.Card(v)
        }
        override fun onBindViewHolder(h: CatalogActivity.Card, i: Int) {
            val w = cont[i]
            h.name.text = listOf(w.title, w.subtitle).filter { it.isNotBlank() }.joinToString("\n")
            if (w.poster.isNotBlank()) h.img.load(w.poster) { crossfade(false) } else h.img.setImageDrawable(null)
            h.badge.visibility = View.GONE
            h.itemView.findViewById<ProgressBar>(R.id.prog).apply {
                visibility = if (w.dur > 0) View.VISIBLE else View.GONE
                if (w.dur > 0) progress = (w.pos * 1000 / w.dur).toInt().coerceIn(0, 1000)
            }
            h.itemView.setOnClickListener {
                PlayerActivity.start(this@HomeActivity, listOf(PlayerActivity.Entry(w.key, w.url, w.title, w.subtitle,
                    w.poster, w.kind, w.itemId)), 0)
            }
        }
    }
}
