package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** OR home: live, movies, series, and shortcuts, with the account state and the time. */
class HomeActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        mapOf(
            R.id.tileLive to 1.03f, R.id.tileTonight to 1.04f, R.id.tileMovies to 1.04f, R.id.tileSeries to 1.04f,
            R.id.tileCont to 1.06f, R.id.tileFav to 1.06f, R.id.tileSettings to 1.06f, R.id.tileUpdate to 1.06f,
        ).forEach { (id, s) -> findViewById<View>(id).zoomOnFocus(s) }

        findViewById<View>(R.id.tileLive).setOnClickListener { startActivity(Intent(this, MainActivity::class.java)) }
        findViewById<View>(R.id.tileMovies).setOnClickListener { openCatalog(false) }
        findViewById<View>(R.id.tileTonight).setOnClickListener {
            if (!xtream()) Toast.makeText(this, "الاقتراحات تحتاج بيانات Xtream", Toast.LENGTH_LONG).show()
            else startActivity(Intent(this, TonightActivity::class.java))
        }
        findViewById<View>(R.id.remote).setOnClickListener { startActivity(Intent(this, RemoteActivity::class.java)) }
        findViewById<View>(R.id.tileSeries).setOnClickListener { openCatalog(true) }
        findViewById<View>(R.id.tileCont).setOnClickListener { BrowseActivity.start(this, BrowseActivity.CONTINUE) }
        findViewById<View>(R.id.tileFav).setOnClickListener { BrowseActivity.start(this, BrowseActivity.FAVS) }
        findViewById<View>(R.id.favs).setOnClickListener { BrowseActivity.start(this, BrowseActivity.FAVS) }
        findViewById<View>(R.id.search).setOnClickListener { BrowseActivity.start(this, BrowseActivity.SEARCH) }
        findViewById<View>(R.id.tileSettings).setOnClickListener {
            startActivityForResult(Intent(this, SetupActivity::class.java), 1)
        }
        findViewById<View>(R.id.tileUpdate).setOnClickListener { Updater.check(this, manual = true) }
        findViewById<TextView>(R.id.tileUpdateSub).text = "الإصدار ${BuildConfig.VERSION_NAME}"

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
            Catalog.items.clear(); Catalog.cats.clear(); Catalog.rated.clear()
            prefs.edit().remove("activeServer").apply()
            loadAccount()
        } else if (!Playlist.isConfigured(this)) finish()
    }

    override fun onResume() {
        super.onResume()
        val n = Resume.continueList(this).size
        findViewById<TextView>(R.id.tileContSub).text = if (n > 0) "$n بانتظارك" else "أكمل من حيث توقفت"
        val f = listOf("favs", CatalogActivity.favKey(false), CatalogActivity.favKey(true))
            .sumOf { prefs.getStringSet(it, emptySet())!!.size }
        findViewById<TextView>(R.id.tileFavSub).text = if (f > 0) "$f عنصر" else "قنواتك وأفلامك"
        ui.post(clock)
    }

    override fun onPause() { super.onPause(); ui.removeCallbacks(clock) }

    private val clock = object : Runnable {
        override fun run() {
            val now = Date()
            findViewById<TextView>(R.id.clock).text = SimpleDateFormat("HH:mm", Locale.US).format(now)
            findViewById<TextView>(R.id.date).text = SimpleDateFormat("EEEE d MMMM", Locale("ar")).format(now)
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
        if (m) {
            acc.text = "قائمة M3U"
            findViewById<TextView>(R.id.tileMoviesSub).text = "تحتاج اشتراك Xtream"
            findViewById<TextView>(R.id.tileSeriesSub).text = "تحتاج اشتراك Xtream"
            return
        }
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
                        "active" -> "● الاشتراك فعّال"; "expired" -> "✕ الاشتراك منتهي"
                        "banned" -> "✕ الحساب محظور"; "disabled" -> "✕ الحساب موقوف"
                        "" -> "✕ بيانات الدخول غير صحيحة"; else -> a.status
                    }
                    val exp = a.expires?.let { "حتى ${SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date(it))}" }
                        ?: if (a.status.equals("active", true)) "غير محدود" else null
                    val con = if (a.maxConnections.isNotBlank()) "الأجهزة ${a.activeConnections.ifBlank { "0" }}/${a.maxConnections}" else null
                    acc.text = listOfNotNull(st, exp, con).joinToString("  ·  ")
                }.onFailure { acc.text = "تعذّر الاتصال بالسيرفر" }
            }
        }
    }
}
