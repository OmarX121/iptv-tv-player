package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.GridLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Settings: refresh the channels (and when they were last refreshed), the colour theme, the account and the app. */
class SettingsActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    private var refreshing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        topBar("الإعدادات", R.drawable.ic_tune)
        findViewById<View>(R.id.refresh).setOnClickListener { refresh() }
        findViewById<View>(R.id.account).setOnClickListener {
            startActivityForResult(Intent(this, SetupActivity::class.java), SETUP)
        }
        findViewById<View>(R.id.appUpdate).setOnClickListener { Updater.check(this, manual = true) }
        findViewById<View>(R.id.torbox).setOnClickListener { startActivity(Intent(this, TorBoxActivity::class.java)) }
        buildThemes()
        show()
        // after a theme change the screen is rebuilt: stay on the chosen colour
        if (savedInstanceState != null) themeChip(Themes.current(this).key)?.requestFocus()
        else findViewById<View>(R.id.refresh).requestFocus()
    }

    private fun show() {
        val (at, n) = Playlist.lastUpdate(this)
        findViewById<TextView>(R.id.chUpdated).text =
            if (at == 0L) "القنوات لم تُحدَّث بعد" else "آخر تحديث للقنوات: ${whenText(at)}"
        findViewById<TextView>(R.id.chCount).text = if (at == 0L) "اضغط «حدّث» لتحميل القائمة من المزوّد" else "${fmt(n)} قناة"
        val vod = prefs.getLong("vodUpdated", 0)
        findViewById<TextView>(R.id.vodUpdated).text = if (vod == 0L || Xtream.creds(this) == null) "" else
            "الأفلام والمسلسلات: ${whenText(vod)} · ${fmt(prefs.getInt("movieCount", 0))} فيلم · ${fmt(prefs.getInt("seriesCount", 0))} مسلسل"

        val host = Servers.active(this)?.substringAfter("://")?.substringBefore("/")
        val user = prefs.getString("user", "").orEmpty()
        findViewById<TextView>(R.id.accountLine).text = when {
            prefs.getString("m3u", "").orEmpty().isNotBlank() -> "رابط M3U"
            host == null -> "لا يوجد حساب"
            else -> "السيرفر ${Servers.label(this)}: ${ltr(host)}" + if (user.isNotBlank()) "\nالمستخدم: ${ltr(user)}" else ""
        }
        findViewById<TextView>(R.id.versionLine).text = "إصدار OR: ${ltr(BuildConfig.VERSION_NAME)}"
    }

    // ---------- refresh ----------

    private fun refresh() {
        if (refreshing) return
        refreshing = true
        val bar = findViewById<View>(R.id.refreshBar)
        val status = findViewById<TextView>(R.id.refreshStatus)
        val btn = findViewById<Button>(R.id.refresh)
        bar.visibility = View.VISIBLE
        btn.text = "جارٍ التحديث…"
        val say = { s: String -> ui.post { status.text = s } }
        val app = applicationContext
        thread {
            val r = runCatching {
                val chs = Playlist.load(app) { say(it) }
                if (Xtream.creds(app) != null) {
                    Catalog.clear()
                    say("جارٍ تحديث الأفلام…"); Catalog.ensure(app, false)
                    say("جارٍ تحديث المسلسلات…"); Catalog.ensure(app, true)
                    say("جارٍ مطابقة تقييمات IMDb…"); Catalog.ensureRated(app, false); Catalog.ensureRated(app, true)
                }
                chs.size
            }
            ui.post {
                refreshing = false
                if (isFinishing || isDestroyed) return@post
                bar.visibility = View.INVISIBLE
                btn.text = "حدّث القنوات الآن"
                show()
                status.text = r.fold({ "✓ تم التحديث — ${fmt(it)} قناة" }, { "تعذّر التحديث: ${it.message.orEmpty().take(120)}" })
            }
        }
    }

    // ---------- themes ----------

    private fun buildThemes() {
        val grid = findViewById<GridLayout>(R.id.themes)
        val now = Themes.current(this).key
        val d = resources.displayMetrics.density
        for (t in Themes.list) {
            val b = Button(this, null, 0, R.style.Chip)
            b.tag = t.key
            b.text = if (t.key == now) "${t.name} ✓" else t.name
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(t.color)
                setSize((18 * d).toInt(), (18 * d).toInt())
                if (t.key == now) setStroke((2 * d).toInt(), 0xFFF5F2EA.toInt())
            }
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null)
            b.compoundDrawableTintList = null
            b.gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            b.setPaddingRelative((12 * d).toInt(), 0, (8 * d).toInt(), 0)
            b.textSize = 14f; b.compoundDrawablePadding = (7 * d).toInt()
            b.layoutParams = GridLayout.LayoutParams().apply {
                width = (100 * d).toInt()
                setMargins(0, (5 * d).toInt(), (8 * d).toInt(), (5 * d).toInt())
            }
            b.setOnClickListener {
                if (t.key == Themes.current(this).key) return@setOnClickListener
                Themes.set(this, t.key)
                recreate()
            }
            grid.addView(b)
        }
    }

    private fun themeChip(key: String): View? = findViewById<GridLayout>(R.id.themes).findViewWithTag(key)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SETUP && resultCode == RESULT_OK) {
            Catalog.clear()
            prefs.edit().remove("activeServer").apply()
            setResult(RESULT_OK)
            show()
        }
    }

    companion object {
        const val SETUP = 1

        private fun fmt(n: Int) = String.format(Locale.US, "%,d", n)

        /** "اليوم 14:32", "أمس 09:10" or "12/12 14:32". */
        fun whenText(at: Long, now: Long = System.currentTimeMillis()): String {
            val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(at))
            fun day(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 400 + it.get(Calendar.DAY_OF_YEAR) }
            val ago = day(now) - day(at)
            return when (ago) {
                0 -> "اليوم ${ltr(time)}"
                1 -> "أمس ${ltr(time)}"
                else -> ltr(SimpleDateFormat("dd/MM", Locale.US).format(Date(at)) + " " + time)
            }
        }
    }
}
