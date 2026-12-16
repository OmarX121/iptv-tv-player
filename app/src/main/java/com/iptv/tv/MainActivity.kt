package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlin.concurrent.thread

class MainActivity : Activity(), QualityHost {
    private lateinit var player: ExoPlayer
    private lateinit var overlay: View
    private lateinit var groupsRv: RecyclerView
    private lateinit var chansRv: RecyclerView
    private lateinit var status: TextView
    private val ui = Handler(Looper.getMainLooper())

    private var all: List<Channel> = emptyList()
    private var groups: List<String> = emptyList()
    private var group = ALL
    private var list: List<Channel> = emptyList()   // channels of the selected group
    private var playing: Channel? = null
    private var playingList: List<Channel> = emptyList()
    private var retries = 0
    private lateinit var health: StreamHealth
    private var counts: Map<String, Int> = emptyMap()

    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private val favs: MutableSet<String> by lazy { prefs.getStringSet("favs", emptySet())!!.toMutableSet() }

    companion object {
        const val ALL = "كل القنوات"
        const val FAV = "★ المفضلة"
        const val SETUP = 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        overlay = findViewById(R.id.overlay)
        groupsRv = findViewById(R.id.groups)
        chansRv = findViewById(R.id.channels)
        status = findViewById(R.id.status)
        groupsRv.layoutManager = LinearLayoutManager(this)
        chansRv.layoutManager = LinearLayoutManager(this)

        buildPlayer()
        findViewById<View>(R.id.btnSettings).setOnClickListener { openSetup() }
        findViewById<View>(R.id.btnReload).setOnClickListener { loadPlaylist() }
        findViewById<View>(R.id.btnUpdate).setOnClickListener { finish() }
        findViewById<View>(R.id.btnQuality).setOnClickListener { hideOverlay(); health.show(diagnose = true) }
        findViewById<TextView>(R.id.hint).text = "ضغطة طويلة على قناة = مفضلة\nزر INFO مرتين = جودة البث\nالإصدار ${BuildConfig.VERSION_NAME}"
        start()
    }

    private fun buildPlayer() {
        if (::player.isInitialized) { player.release(); health.release() }
        health = StreamHealth(this, findViewById(R.id.qPanel))
        health.badge = findViewById(R.id.infoQuality)
        health.onStuck = { switchServer() }
        health.onServerBad = { switchServer() }
        val http = OkHttpDataSource.Factory(Net.client(this)).setUserAgent(USER_AGENT).setTransferListener(health)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .build()
        findViewById<PlayerView>(R.id.player).player = player
        health.attach(player)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { hideStatus(); retries = 0 }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition(); player.prepare(); player.play(); return
                }
                retries++
                when {
                    // a short blip: try the same server once, then move to the backup
                    retries == 1 -> retry()
                    retries == 2 && switchServer() -> {}
                    retries <= 3 -> retry()
                    else -> showStatus("تعذّر تشغيل القناة (${error.errorCodeName})", 0)
                }
            }
        })
    }

    private fun retry() {
        showStatus("إعادة الاتصال…")
        ui.postDelayed({ player.prepare(); player.play() }, 1200)
    }

    /** Moves the channel to the other server without stopping; false when there is no backup. */
    private fun switchServer(): Boolean {
        val cur = player.currentMediaItem?.localConfiguration?.uri?.toString() ?: return false
        val alt = Servers.failover(this, cur) ?: return false
        player.setMediaItem(media(alt))
        player.prepare()
        player.playWhenReady = true
        health.reset()
        showStatus("تحوّلنا للسيرفر ${Servers.label(this)} ✓", 3000)
        return true
    }

    override fun toggleQuality() { hideOverlay(); health.toggle() }

    private fun start() { if (!Playlist.isConfigured(this)) openSetup() else loadPlaylist() }

    private fun openSetup() = startActivityForResult(Intent(this, SetupActivity::class.java), SETUP)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SETUP) {
            if (resultCode == RESULT_OK) { playing = null; buildPlayer(); loadPlaylist() }
            else if (all.isEmpty()) finish()
        }
    }

    private var loadingNow = false

    private fun loadPlaylist() {
        if (loadingNow) return
        loadingNow = true
        val loading = findViewById<TextView>(R.id.loading)
        loading.text = "جارٍ تحميل القنوات…"
        loading.visibility = View.VISIBLE
        hideStatus()
        thread {
            val result = runCatching {
                Playlist.load(this) { msg -> ui.post { loading.text = msg } }
            }
            ui.post {
                loadingNow = false
                loading.visibility = View.GONE
                if (isFinishing || isDestroyed) return@post
                result.onSuccess { chs ->
                    all = chs
                    counts = LinkedHashMap<String, Int>().also { m -> chs.forEach { m[it.group] = (m[it.group] ?: 0) + 1 } }
                    groups = listOf(ALL, FAV) + counts.keys
                    if (chs.isEmpty()) { showStatus("القائمة فارغة — اضغط زر القائمة للإعدادات", 0); return@post }
                    selectGroup(prefs.getString("group", ALL)!!.takeIf { it in groups } ?: ALL)
                    val want = intent.getStringExtra("play") ?: prefs.getString("last", null)
                    val last = chs.firstOrNull { it.url == want }
                    if (last != null) { play(last, list.takeIf { last in it } ?: chs); hideOverlay() } else showOverlay()
                }.onFailure {
                    showStatus(loadError(it), 0)
                    showOverlay()
                }
            }
        }
    }

    private fun loadError(e: Throwable): String {
        val m = e.message.orEmpty()
        val why = when {
            e is AccountException -> m
            e is OutOfMemoryError -> "القائمة أكبر من ذاكرة الجهاز"
            e is java.net.UnknownHostException || "resolve host" in m ->
                "تعذّر العثور على السيرفر — تأكد من كتابة العنوان أو اطلب عنواناً بديلاً من المزوّد"
            e is java.net.SocketTimeoutException -> "انتهت مهلة الاتصال بالسيرفر"
            "HTTP 401" in m || "HTTP 403" in m -> "السيرفر رفض الدخول — تأكد من اسم المستخدم وكلمة المرور أو صلاحية الاشتراك"
            else -> m
        }
        return "تعذّر تحميل القائمة: $why"
    }

    private fun selectGroup(g: String) {
        group = g
        prefs.edit().putString("group", g).apply()
        list = when (g) {
            ALL -> all
            FAV -> all.filter { it.url in favs }
            else -> all.filter { it.group == g }
        }
        groupsRv.adapter = GroupAdapter()
        chansRv.adapter = ChanAdapter()
        findViewById<TextView>(R.id.title).text = "$g — ${list.size}"
    }

    private fun play(c: Channel, inList: List<Channel>) {
        playing = c
        playingList = inList
        retries = 0
        prefs.edit().putString("last", c.url).apply()
        health.reset()
        player.setMediaItem(media(Servers.route(this, c.url)))
        player.prepare()
        player.playWhenReady = true
        showStatus("جارٍ التحميل…")
        showInfo(c)
        chansRv.adapter?.notifyDataSetChanged()
    }

    private fun media(url: String): MediaItem {
        val path = Uri.parse(url).lastPathSegment.orEmpty().lowercase()
        val item = MediaItem.Builder().setUri(url)
        when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> item.setMimeType(MimeTypes.APPLICATION_M3U8)
            path.endsWith(".mpd") -> item.setMimeType(MimeTypes.APPLICATION_MPD)
        }
        return item.build()
    }

    private fun step(d: Int) {
        val l = playingList.ifEmpty { list }
        if (l.isEmpty()) return
        val i = l.indexOf(playing)
        play(l[if (i < 0) 0 else (i + d + l.size) % l.size], l)
    }

    private fun showInfo(c: Channel) {
        val info = findViewById<View>(R.id.info)
        val n = playingList.indexOf(c) + 1
        findViewById<TextView>(R.id.infoName).text = if (n > 0) "$n  ${c.name}" else c.name
        findViewById<TextView>(R.id.infoGroup).text = c.group
        findViewById<TextView>(R.id.infoQuality).text = health.badgeText()
        info.visibility = View.VISIBLE
        ui.removeCallbacks(hideInfo)
        ui.postDelayed(hideInfo, 5000)
        val ep = findViewById<TextView>(R.id.infoEpg)
        val pr = findViewById<android.widget.ProgressBar>(R.id.infoProg)
        ep.visibility = View.GONE; pr.visibility = View.GONE
        epg(c) { list ->
            if (playing != c || list.isEmpty()) return@epg
            ep.text = epgText(list)
            ep.visibility = View.VISIBLE
            val now = list.first()
            val t = System.currentTimeMillis()
            if (now.start in 1..t && now.end > now.start) {
                pr.progress = ((t - now.start) * 1000 / (now.end - now.start)).toInt()
                pr.visibility = View.VISIBLE
            }
        }
    }
    /** Fetches now/next for an Xtream channel off the main thread; silent when there is no guide. */
    private fun epg(c: Channel, cb: (List<Program>) -> Unit) {
        val cr = Xtream.creds(this) ?: return
        val sid = Xtream.streamIdOf(c.url) ?: return
        thread {
            val r = runCatching { Xtream.shortEpg(this, cr, sid) }.getOrDefault(emptyList())
            ui.post { if (!isFinishing) cb(r) }
        }
    }

    private fun epgText(list: List<Program>): String {
        val t = System.currentTimeMillis()
        return list.take(2).mapIndexed { i, p ->
            val label = if (i == 0 && p.start <= t) "الآن" else "التالي"
            "$label  ${Xtream.fmtTime(p.start)}–${Xtream.fmtTime(p.end)}  ${p.title}"
        }.joinToString("\n")
    }

    private var epgFocus: Channel? = null
    private val epgPanelR = Runnable {
        val c = epgFocus ?: return@Runnable
        val panel = findViewById<TextView>(R.id.epgPanel)
        epg(c) { list ->
            if (epgFocus != c) return@epg
            if (list.isEmpty()) { panel.visibility = View.GONE; return@epg }
            panel.text = epgText(list) + (list.first().desc.takeIf { it.isNotBlank() }?.let { "\n\n$it" } ?: "")
            panel.visibility = View.VISIBLE
        }
    }

    private val hideInfo = Runnable { findViewById<View>(R.id.info).visibility = View.GONE }

    private fun showStatus(t: String, autoHideMs: Long = -1) {
        status.text = t
        status.visibility = View.VISIBLE
        ui.removeCallbacks(hideStatusR)
        if (autoHideMs > 0) ui.postDelayed(hideStatusR, autoHideMs)
    }
    private val hideStatusR = Runnable { status.visibility = View.GONE }
    private fun hideStatus() { ui.removeCallbacks(hideStatusR); status.visibility = View.GONE }

    private fun showOverlay() {
        overlay.visibility = View.VISIBLE
        val pos = list.indexOf(playing).coerceAtLeast(0)
        when {
            all.isEmpty() -> findViewById<View>(R.id.btnSettings).requestFocus()
            list.isEmpty() -> focusRow(groupsRv, groups.indexOf(group).coerceAtLeast(0))
            else -> focusRow(chansRv, pos)
        }
    }

    private fun hideOverlay() { overlay.visibility = View.GONE }

    private fun focusRow(rv: RecyclerView, pos: Int) {
        rv.scrollToPosition(pos)
        rv.post { rv.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus() ?: rv.requestFocus() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            val open = overlay.visibility == View.VISIBLE
            when (e.keyCode) {
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_PROG_RED -> { openSetup(); return true }
                KeyEvent.KEYCODE_CHANNEL_UP -> { step(-1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { step(1); return true }
                KeyEvent.KEYCODE_BACK -> {
                    if (open && playing != null) { hideOverlay(); return true }
                    if (!open && health.isOpen()) { health.hide(); return true }
                }
            }
            if (!open) when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { step(-1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { step(1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { showOverlay(); return true }
                KeyEvent.KEYCODE_INFO -> {
                    // first press: channel banner; second press while it shows: quality panel
                    if (findViewById<View>(R.id.info).visibility == View.VISIBLE) health.toggle() else playing?.let { showInfo(it) }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onStop() { super.onStop(); player.pause() }
    override fun onStart() { super.onStart(); if (playing != null) { player.prepare(); player.play() } }
    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); health.release(); player.release() }

    // ---- adapters ----
    class Row(v: View) : RecyclerView.ViewHolder(v) {
        val num: TextView = v.findViewById(R.id.num)
        val logo: ImageView = v.findViewById(R.id.logo)
        val name: TextView = v.findViewById(R.id.name)
        val extra: TextView = v.findViewById(R.id.extra)
    }
    private fun inflate(p: ViewGroup) = Row(LayoutInflater.from(p.context).inflate(R.layout.item_row, p, false))

    inner class GroupAdapter : RecyclerView.Adapter<Row>() {
        override fun getItemCount() = groups.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = inflate(p).also {
            it.num.visibility = View.GONE; it.logo.visibility = View.GONE
        }
        override fun onBindViewHolder(h: Row, i: Int) {
            val g = groups[i]
            h.name.text = g
            h.extra.text = when (g) { ALL -> all.size; FAV -> favs.size; else -> counts[g] ?: 0 }.toString()
            h.itemView.isSelected = g == group
            h.itemView.setOnClickListener { selectGroup(g); focusRow(chansRv, 0) }
        }
    }

    inner class ChanAdapter : RecyclerView.Adapter<Row>() {
        override fun getItemCount() = list.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = inflate(p)
        override fun onBindViewHolder(h: Row, i: Int) {
            val c = list[i]
            h.num.text = (i + 1).toString()
            h.name.text = c.name
            h.extra.text = if (c.url in favs) "★" else ""
            h.itemView.isSelected = c == playing
            if (c.logo.isNotEmpty()) h.logo.load(c.logo) { crossfade(false) } else h.logo.setImageDrawable(null)
            h.itemView.setOnClickListener { play(c, list); hideOverlay() }
            h.itemView.setOnFocusChangeListener { _, has ->
                if (!has) return@setOnFocusChangeListener
                epgFocus = c
                findViewById<TextView>(R.id.epgPanel).visibility = View.GONE
                ui.removeCallbacks(epgPanelR)
                ui.postDelayed(epgPanelR, 400)
            }
            h.itemView.setOnLongClickListener {
                if (!favs.remove(c.url)) favs.add(c.url)
                prefs.edit().putStringSet("favs", HashSet(favs)).apply()
                Toast.makeText(this@MainActivity, if (c.url in favs) "أُضيفت للمفضلة" else "أُزيلت من المفضلة", Toast.LENGTH_SHORT).show()
                notifyItemChanged(i)
                groupsRv.adapter?.notifyDataSetChanged()
                true
            }
        }
    }
}
