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
import android.widget.ProgressBar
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
    private lateinit var overlay: ViewGroup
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
        for (rv in listOf(groupsRv, chansRv)) {
            rv.layoutManager = CenterLayoutManager(this)
            rv.itemAnimator = null
            rv.setHasFixedSize(true)
            rv.setItemViewCacheSize(12)
        }
        overlay.post { overlay.background = sideScrim(overlay.layoutDirection == View.LAYOUT_DIRECTION_RTL) }

        buildPlayer()
        findViewById<View>(R.id.btnSettings).setOnClickListener { openSetup() }
        findViewById<View>(R.id.btnReload).setOnClickListener { loadPlaylist() }
        findViewById<View>(R.id.btnUpdate).setOnClickListener { finish() }
        findViewById<View>(R.id.btnQuality).setOnClickListener { hideOverlay(); health.show(diagnose = true) }
        val hint = findViewById<TextView>(R.id.hint)
        val idle = "جودة البث: زر INFO مرتين"
        hint.text = idle
        for (id in listOf(R.id.btnUpdate, R.id.btnReload, R.id.btnQuality, R.id.btnSettings)) {
            findViewById<View>(id).setOnFocusChangeListener { v, has -> hint.text = if (has) v.contentDescription else idle }
        }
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
        findViewById<TextView>(R.id.title).text = g.removePrefix("★ ")
        findViewById<TextView>(R.id.titleCount).text = "${list.size} قناة"
    }

    private fun play(c: Channel, inList: List<Channel>) {
        val before = playing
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
        // only the two rows that changed, so the list does not flicker
        chansRv.adapter?.let { a ->
            listOf(before, c).forEach { x -> list.indexOf(x).takeIf { it >= 0 }?.let { a.notifyItemChanged(it) } }
        }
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
        findViewById<TextView>(R.id.infoNum).text = if (n > 0) n.toString() else ""
        findViewById<TextView>(R.id.infoName).text = c.name
        findViewById<TextView>(R.id.infoGroup).text = c.group
        findViewById<TextView>(R.id.infoClock).text = Xtream.fmtTime(System.currentTimeMillis())
        findViewById<TextView>(R.id.infoQuality).text = health.badgeText()
        logoInto(c, findViewById(R.id.infoLogo), findViewById(R.id.infoInitials))
        if (info.visibility != View.VISIBLE) {
            info.alpha = 0f; info.translationY = 40f * resources.displayMetrics.density
            info.visibility = View.VISIBLE
            info.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        ui.removeCallbacks(hideInfo)
        ui.postDelayed(hideInfo, 5000)
        val ep = findViewById<TextView>(R.id.infoEpg)
        val nx = findViewById<TextView>(R.id.infoNext)
        val pr = findViewById<ProgressBar>(R.id.infoProg)
        ep.visibility = View.GONE; pr.visibility = View.GONE; nx.visibility = View.GONE
        epg(c) { list ->
            if (playing != c || list.isEmpty()) return@epg
            val t = System.currentTimeMillis()
            val now = list.first()
            val live = now.start <= t
            ep.text = "${if (live) "الآن" else "التالي"}  ·  ${Xtream.fmtTime(now.start)}  ${now.title}"
            ep.visibility = View.VISIBLE
            if (live && now.end > now.start) {
                pr.progress = ((t - now.start) * 1000 / (now.end - now.start)).toInt()
                pr.visibility = View.VISIBLE
            }
            list.getOrNull(1)?.takeIf { live }?.let { nx.text = "التالي  ·  ${Xtream.fmtTime(it.start)}  ${it.title}"; nx.visibility = View.VISIBLE }
        }
    }

    /** The channel's logo, or its initials on a tile when it has none (or it fails to load). */
    private fun logoInto(c: Channel, img: ImageView, initials: TextView) {
        initials.text = initialsOf(c.name)
        initials.visibility = View.VISIBLE
        if (c.logo.isBlank()) { img.setImageDrawable(null); return }
        img.load(c.logo) {
            crossfade(150)
            size(200, 140)
            listener(onSuccess = { _, _ -> initials.visibility = View.INVISIBLE })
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
        val panel = findViewById<View>(R.id.epgPanel)
        epg(c) { list ->
            if (epgFocus != c) return@epg
            if (list.isEmpty()) { panel.visibility = View.GONE; return@epg }
            val t = System.currentTimeMillis()
            val now = list.first()
            val live = now.start <= t
            findViewById<TextView>(R.id.fcName).text = c.name
            findViewById<TextView>(R.id.fcNowLabel).text =
                "${if (live) "الآن" else "التالي"}  ·  ${ltr(Xtream.fmtTime(now.start) + " – " + Xtream.fmtTime(now.end))}"
            findViewById<TextView>(R.id.fcTitle).text = now.title
            findViewById<ProgressBar>(R.id.fcProg).apply {
                visibility = if (live && now.end > now.start) View.VISIBLE else View.GONE
                if (now.end > now.start) progress = ((t - now.start).coerceAtLeast(0) * 1000 / (now.end - now.start)).toInt()
            }
            findViewById<TextView>(R.id.fcDesc).apply { text = now.desc; visibility = if (now.desc.isBlank()) View.GONE else View.VISIBLE }
            findViewById<TextView>(R.id.fcNext).apply {
                val nx = list.getOrNull(1)?.takeIf { live }
                text = nx?.let { "التالي  ·  ${Xtream.fmtTime(it.start)}  ${it.title}" }.orEmpty()
                visibility = if (nx == null) View.GONE else View.VISIBLE
            }
            if (panel.visibility != View.VISIBLE) {
                panel.alpha = 0f; panel.visibility = View.VISIBLE
                panel.animate().alpha(1f).setDuration(180).start()
            }
        }
    }

    private val hideInfo = Runnable {
        val info = findViewById<View>(R.id.info)
        info.animate().alpha(0f).translationY(30f * resources.displayMetrics.density).setDuration(220)
            .withEndAction { info.visibility = View.GONE }.start()
    }

    private fun showStatus(t: String, autoHideMs: Long = -1) {
        status.text = t
        status.visibility = View.VISIBLE
        ui.removeCallbacks(hideStatusR)
        if (autoHideMs > 0) ui.postDelayed(hideStatusR, autoHideMs)
    }
    private val hideStatusR = Runnable { status.visibility = View.GONE }
    private fun hideStatus() { ui.removeCallbacks(hideStatusR); status.visibility = View.GONE }

    private var guideOpen = true // the guide is in the layout from the start

    private fun showOverlay() {
        overlay.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        if (!guideOpen) {
            guideOpen = true
            ui.removeCallbacks(hideInfo); findViewById<View>(R.id.info).visibility = View.GONE
            findViewById<TextView>(R.id.clock).text = Xtream.fmtTime(System.currentTimeMillis())
            val rtl = overlay.layoutDirection == View.LAYOUT_DIRECTION_RTL
            overlay.animate().cancel()
            overlay.alpha = 0f
            overlay.translationX = (if (rtl) 1 else -1) * 48f * resources.displayMetrics.density
            overlay.visibility = View.VISIBLE
            overlay.animate().alpha(1f).translationX(0f).setDuration(230).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        }
        val pos = list.indexOf(playing).coerceAtLeast(0)
        when {
            all.isEmpty() -> findViewById<View>(R.id.btnSettings).requestFocus()
            list.isEmpty() -> focusRow(groupsRv, groups.indexOf(group).coerceAtLeast(0))
            else -> focusRow(chansRv, pos)
        }
    }

    private fun hideOverlay() {
        if (!guideOpen) return
        guideOpen = false
        val rtl = overlay.layoutDirection == View.LAYOUT_DIRECTION_RTL
        overlay.animate().cancel()
        overlay.animate().alpha(0f).translationX((if (rtl) 1 else -1) * 36f * resources.displayMetrics.density).setDuration(180)
            .withEndAction { overlay.visibility = View.GONE; overlay.alpha = 1f; overlay.translationX = 0f }.start()
        // the focus must not stay on a row that is fading out
        overlay.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        overlay.findFocus()?.clearFocus()
    }

    // ---- typing a channel number on the remote ----
    private var typed = ""
    private val jumpR = Runnable {
        val n = typed.toIntOrNull() ?: 0
        typed = ""
        val l = playingList.ifEmpty { list }
        val c = l.getOrNull(n - 1)
        val box = findViewById<TextView>(R.id.numEntry)
        if (c == null) { box.text = "—"; ui.postDelayed({ box.visibility = View.GONE }, 700); return@Runnable }
        box.visibility = View.GONE
        play(c, l)
        hideOverlay()
    }

    private fun digit(d: Int) {
        if (typed.length >= 4) return
        typed += d
        findViewById<TextView>(R.id.numEntry).apply { text = typed; visibility = View.VISIBLE }
        ui.removeCallbacks(jumpR)
        ui.postDelayed(jumpR, 1400)
    }

    private fun focusRow(rv: RecyclerView, pos: Int) {
        rv.scrollToPosition(pos)
        rv.post { rv.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus() ?: rv.requestFocus() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            val open = guideOpen
            if (e.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 && all.isNotEmpty()) { digit(e.keyCode - KeyEvent.KEYCODE_0); return true }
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
    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); epgPool.shutdownNow(); health.release(); player.release() }

    // ---- adapters ----
    /** The plain list row (item_row), also used by the catalog's sections. */
    class Row(v: View) : RecyclerView.ViewHolder(v) {
        val num: TextView = v.findViewById(R.id.num)
        val logo: ImageView = v.findViewById(R.id.logo)
        val name: TextView = v.findViewById(R.id.name)
        val extra: TextView = v.findViewById(R.id.extra)
    }

    class GroupRow(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val extra: TextView = v.findViewById(R.id.extra)
    }

    class ChanRow(v: View) : RecyclerView.ViewHolder(v) {
        val num: TextView = v.findViewById(R.id.num)
        val logo: ImageView = v.findViewById(R.id.logo)
        val initials: TextView = v.findViewById(R.id.initials)
        val name: TextView = v.findViewById(R.id.name)
        val live: View = v.findViewById(R.id.live)
        val extra: TextView = v.findViewById(R.id.extra)
        val now: TextView = v.findViewById(R.id.now)
        val prog: ProgressBar = v.findViewById(R.id.prog)
        var bound: Channel? = null
    }

    inner class GroupAdapter : RecyclerView.Adapter<GroupRow>() {
        override fun getItemCount() = groups.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            GroupRow(LayoutInflater.from(p.context).inflate(R.layout.item_group, p, false))
        override fun onBindViewHolder(h: GroupRow, i: Int) {
            val g = groups[i]
            h.name.text = g
            h.extra.text = when (g) { ALL -> all.size; FAV -> favs.size; else -> counts[g] ?: 0 }.toString()
            h.itemView.isSelected = g == group
            h.itemView.setOnClickListener { selectGroup(g); focusRow(chansRv, 0) }
        }
    }

    /** Guide lines for the rows, fetched a few at a time. */
    private val epgPool = java.util.concurrent.Executors.newFixedThreadPool(3)

    inner class ChanAdapter : RecyclerView.Adapter<ChanRow>() {
        override fun getItemCount() = list.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            ChanRow(LayoutInflater.from(p.context).inflate(R.layout.item_channel, p, false))
        override fun onBindViewHolder(h: ChanRow, i: Int) {
            val c = list[i]
            h.bound = c
            h.num.text = (i + 1).toString()
            h.name.text = c.name
            h.extra.text = if (c.url in favs) "★" else ""
            val on = c == playing
            h.itemView.isSelected = on
            h.live.visibility = if (on) View.VISIBLE else View.GONE
            h.num.setTextColor(if (on) Themes.color(this@MainActivity, R.attr.orAccent) else getColor(R.color.dim))
            logoInto(c, h.logo, h.initials)
            nowLine(h, c)
            h.itemView.setOnClickListener { play(c, list); hideOverlay() }
            h.itemView.setOnFocusChangeListener { _, has ->
                if (!has) return@setOnFocusChangeListener
                epgFocus = c
                ui.removeCallbacks(epgPanelR)
                ui.postDelayed(epgPanelR, 300)
            }
            h.itemView.setOnLongClickListener {
                if (!favs.remove(c.url)) favs.add(c.url)
                prefs.edit().putStringSet("favs", HashSet(favs)).apply()
                Toast.makeText(this@MainActivity, if (c.url in favs) "أُضيفت للمفضلة" else "أُزيلت من المفضلة", Toast.LENGTH_SHORT).show()
                notifyItemChanged(h.bindingAdapterPosition)
                groupsRv.adapter?.notifyDataSetChanged()
                true
            }
        }
    }

    /** "21:00 · the programme on now" under the channel name, with how far it has got. */
    private fun nowLine(h: ChanRow, c: Channel) {
        h.now.text = c.group
        h.prog.visibility = View.INVISIBLE
        val cr = Xtream.creds(this) ?: return
        val sid = Xtream.streamIdOf(c.url) ?: return
        epgPool.execute {
            if (h.bound != c) return@execute // scrolled past before its turn
            val l = runCatching { Xtream.shortEpg(this, cr, sid) }.getOrDefault(emptyList())
            val t = System.currentTimeMillis()
            val now = l.firstOrNull { it.start <= t && it.end > t } ?: return@execute
            ui.post {
                if (h.bound != c) return@post
                h.now.text = "${Xtream.fmtTime(now.start)}  ·  ${now.title}"
                h.prog.progress = ((t - now.start) * 1000 / (now.end - now.start)).toInt()
                h.prog.visibility = View.VISIBLE
            }
        }
    }
}
