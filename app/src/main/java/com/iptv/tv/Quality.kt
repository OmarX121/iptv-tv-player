package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Keeps "4.6 Mbps" or "1080p" in reading order inside an Arabic sentence. */
fun ltr(s: String) = "\u2066$s\u2069"

/** Screens with a player that can show the quality panel (used by the phone remote). */
interface QualityHost { fun toggleQuality() }

/**
 * Watches one player: picture size, how fast the stream arrives, and how often it stops to buffer.
 * Draws the quality panel and a short badge, notices a stream that is stuck, and works out
 * whether a choppy stream comes from the home internet or from the server.
 */
class StreamHealth(private val act: Activity, private val panel: View) : TransferListener {
    companion object {
        const val STUCK_MS = 12_000L
        val COLORS = intArrayOf(0xFF3DDC84.toInt(), 0xFFE9B949.toInt(), 0xFFFF5A5F.toInt())
        private const val WINDOW = 60_000L
    }

    private val ui = Handler(Looper.getMainLooper())
    private val bytes = AtomicLong()
    private val perSecond = ArrayDeque<Long>()
    private val stalls = ArrayDeque<Long>()
    private var player: ExoPlayer? = null
    private var wasReady = false
    private var bufferingSince = 0L
    private var lastAuto = 0L
    private var verdict: Diagnose.Result? = null
    private var checking = false
    private var hideAt = 0L

    /** A stream that buffers too long: the screen switches to the backup server. */
    var onStuck: (() -> Unit)? = null
    /** The check found the server at fault. */
    var onServerBad: (() -> Unit)? = null
    /** A short line kept up to date while visible, e.g. in the channel banner. */
    var badge: TextView? = null

    fun attach(p: ExoPlayer) {
        player = p
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                val now = System.currentTimeMillis()
                when (state) {
                    Player.STATE_BUFFERING -> {
                        bufferingSince = now
                        if (wasReady) {
                            stalls.addLast(now)
                            prune(now)
                            if (stalls.size >= 2 && now - lastAuto > 180_000) { lastAuto = now; show(diagnose = true, autoHideMs = 12_000) }
                        }
                    }
                    Player.STATE_READY -> { wasReady = true; bufferingSince = 0 }
                    else -> bufferingSince = 0
                }
            }
        })
        ui.removeCallbacks(tick)
        ui.post(tick)
    }

    /** A new channel or episode: start counting again. */
    fun reset() {
        perSecond.clear(); stalls.clear(); wasReady = false; bufferingSince = 0; verdict = null
    }

    fun release() { ui.removeCallbacksAndMessages(null); player = null }

    // ---- TransferListener: count the bytes coming from the network ----
    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, n: Int) {
        if (isNetwork) bytes.addAndGet(n.toLong())
    }

    private fun prune(now: Long) { while (stalls.isNotEmpty() && now - stalls.first() > WINDOW) stalls.removeFirst() }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            perSecond.addLast(bytes.getAndSet(0))
            while (perSecond.size > 5) perSecond.removeFirst()
            prune(now)
            val p = player
            if (p != null && p.playbackState == Player.STATE_BUFFERING && p.playWhenReady &&
                bufferingSince > 0 && now - bufferingSince > STUCK_MS) {
                bufferingSince = now
                onStuck?.invoke()
            }
            if (hideAt in 1..now) { hideAt = 0; hide() }
            if (isOpen()) render()
            badge?.let { if (it.visibility == View.VISIBLE || (it.parent as? View)?.visibility == View.VISIBLE) it.text = badgeText() }
            ui.postDelayed(this, 1000)
        }
    }

    /** Megabits per second arriving now, averaged over the last seconds. */
    fun rateMbps(): Double = if (perSecond.isEmpty()) 0.0 else perSecond.sum() * 8.0 / 1_000_000 / perSecond.size

    /** 0 smooth, 1 a little choppy, 2 choppy. */
    fun level(): Int {
        val p = player ?: return 0
        val now = System.currentTimeMillis()
        if (wasReady && p.playbackState == Player.STATE_BUFFERING && bufferingSince > 0 && now - bufferingSince > 2000) return 2
        return when {
            stalls.size >= 2 -> 2
            stalls.size == 1 -> 1
            else -> 0
        }
    }

    private fun picture(): String? {
        val f = player?.videoFormat ?: return null
        val h = minOf(f.height, f.width).takeIf { it > 0 } ?: return null
        val name = when {
            h >= 2000 -> "4K"; h >= 1400 -> "1440p"; h >= 1000 -> "1080p"; h >= 700 -> "720p"; h >= 560 -> "576p"
            else -> "${h}p"
        }
        val fps = f.frameRate.takeIf { it > 0 }?.let { " · %.0ffps".format(it) } ?: ""
        return name + fps
    }

    fun badgeText(): CharSequence {
        val rest = listOfNotNull(picture()?.let(::ltr), rateMbps().takeIf { it > 0.05 }?.let { ltr("%.1f Mbps".format(it)) }, Servers.label(act))
        return android.text.SpannableString("●  " + rest.joinToString("  ·  ")).apply {
            setSpan(android.text.style.ForegroundColorSpan(COLORS[level()]), 0, 1, 0)
        }
    }

    /** The bit rate the stream needs, from its own data or from the picture size. */
    private fun needMbps(): Double {
        val f = player?.videoFormat
        val declared = f?.bitrate?.takeIf { it > 0 }?.let { it / 1_000_000.0 }
        if (declared != null) return declared
        val h = f?.let { minOf(it.height, it.width) } ?: 0
        return when { h >= 2000 -> 20.0; h >= 1000 -> 6.0; h >= 700 -> 3.5; h > 0 -> 2.0; else -> 4.0 }
    }

    // ---- the panel ----
    fun isOpen() = panel.visibility == View.VISIBLE

    fun toggle() = if (isOpen()) hide() else show(diagnose = true)

    fun show(diagnose: Boolean, autoHideMs: Long = 0) {
        panel.visibility = View.VISIBLE
        hideAt = if (autoHideMs > 0) System.currentTimeMillis() + autoHideMs else 0
        render()
        if (diagnose) diagnose()
    }

    fun hide() { panel.visibility = View.GONE }

    private fun render() {
        val p = player
        val lvl = level()
        panel.findViewById<View>(R.id.qDot).background.setTint(COLORS[lvl])
        panel.findViewById<TextView>(R.id.qState).text = arrayOf("البث سلس", "تقطيع بسيط", "البث يقطّع")[lvl]
        val buffered = p?.totalBufferedDuration?.let { it / 1000 } ?: 0
        val rows = listOfNotNull(
            "الصورة" to (picture()?.let(::ltr) ?: "—"),
            "سرعة الاستلام" to (rateMbps().takeIf { it > 0.05 }?.let { ltr("%.1f Mbps".format(it)) } ?: "—"),
            "المخزّن مسبقاً" to "$buffered ث",
            "التقطيع" to if (stalls.isEmpty()) "لا يوجد" else "${stalls.size} بآخر دقيقة",
            Servers.label(act)?.let { "السيرفر" to it },
        )
        panel.findViewById<TextView>(R.id.qBody).text = rows.joinToString("\n") { "${it.first}:  ${it.second}" }
        panel.findViewById<TextView>(R.id.qVerdict).text = when {
            checking -> "جارٍ فحص الإنترنت والسيرفر…"
            verdict != null -> verdict!!.text
            else -> ""
        }
    }

    /** Measures the home internet and the server's answer time, then says where the problem is. */
    fun diagnose() {
        if (checking) return
        checking = true
        render()
        val url = player?.currentMediaItem?.localConfiguration?.uri?.toString()
        val need = needMbps()
        val choppy = stalls.size
        thread {
            val r = runCatching { Diagnose.run(act, url, need, choppy) }.getOrNull()
            ui.post {
                checking = false
                verdict = r
                if (act.isFinishing || act.isDestroyed) return@post
                if (isOpen()) render()
                if (r?.culprit == Diagnose.SERVER) onServerBad?.invoke()
            }
        }
    }
}

/** Tells a slow home connection apart from a slow server, without opening a second stream. */
object Diagnose {
    const val OK = 0; const val INTERNET = 1; const val SERVER = 2; const val OFFLINE = 3

    data class Result(val culprit: Int, val text: String, val internetMbps: Double?, val serverMs: Long?)

    fun run(ctx: Context, streamUrl: String?, needMbps: Double, stalls: Int): Result {
        val inet = internetMbps(ctx)
        val online = inet != null || reachable(ctx, "https://www.google.com/generate_204")
        val server = streamUrl?.let { serverMs(ctx, it) }
        return verdict(online, inet, server, streamUrl != null, needMbps, stalls, Servers.hasBackup(ctx))
    }

    /** The decision itself, kept apart so it can be tested. */
    fun verdict(online: Boolean, inet: Double?, serverMs: Long?, hasStream: Boolean, needMbps: Double,
                stalls: Int, hasBackup: Boolean): Result {
        val backupHint = if (hasBackup) " — بننقلك للسيرفر الاحتياطي تلقائياً" else " — جرّب لاحقاً أو كلّم المزوّد"
        fun r(c: Int, t: String) = Result(c, t, inet, serverMs)
        val need = maxOf(needMbps * 1.5, 3.0)
        return when {
            !online -> r(OFFLINE, "✕ الشاشة غير متصلة بالإنترنت — تأكد من الواي فاي أو الراوتر")
            inet != null && inet < need -> r(INTERNET,
                "⚠ المشكلة من الإنترنت عندك: السرعة ${ltr("%.1f Mbps".format(inet))} والبث يحتاج تقريباً ${ltr("%.0f Mbps".format(need))}. قرّب الراوتر أو استخدم سلك.")
            hasStream && serverMs == null -> r(SERVER, "⚠ الإنترنت عندك سليم لكن السيرفر لا يستجيب$backupHint")
            serverMs != null && (serverMs > 1500 || stalls >= 2) -> r(SERVER,
                "⚠ المشكلة من السيرفر: الإنترنت عندك ${mbps(inet)} والسيرفر يرد خلال ${ltr("$serverMs ms")}$backupHint")
            inet == null -> r(OK, "تعذّر قياس سرعة الإنترنت، والسيرفر يرد خلال ${serverMs?.let { ltr("$it ms") } ?: "—"}")
            else -> r(OK, "✓ كل شي ممتاز — الإنترنت ${mbps(inet)} والسيرفر يرد خلال ${serverMs?.let { ltr("$it ms") } ?: "—"}")
        }
    }

    private fun mbps(v: Double?) = v?.let { ltr("%.0f Mbps".format(it)) } ?: "سليم"

    /** Downloads from Cloudflare's speed test for about three seconds. */
    fun internetMbps(ctx: Context): Double? {
        val client = Net.client(ctx).newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        for (u in listOf("https://speed.cloudflare.com/__down?bytes=30000000", "http://speedtest.tele2.net/10MB.zip")) {
            val r = runCatching {
                client.newCall(Request.Builder().url(u).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val src = resp.body!!.byteStream()
                    val buf = ByteArray(64 * 1024)
                    val t0 = System.nanoTime()
                    var total = 0L
                    while (true) {
                        val n = src.read(buf); if (n < 0) break
                        total += n
                        if (System.nanoTime() - t0 > 3_000_000_000L) break
                    }
                    val sec = (System.nanoTime() - t0) / 1e9
                    if (sec <= 0 || total < 50_000) null else total * 8 / sec / 1_000_000
                }
            }.getOrNull()
            if (r != null) return r
        }
        return null
    }

    private fun reachable(ctx: Context, url: String) = runCatching {
        Net.client(ctx).newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(url).build()).execute().use { true }
    }.getOrDefault(false)

    /** Time for the stream's server to answer a plain request at its root (no account, no extra stream). */
    fun serverMs(ctx: Context, streamUrl: String): Long? {
        val u = runCatching { java.net.URI(streamUrl) }.getOrNull() ?: return null
        val root = "${u.scheme}://${u.host}${if (u.port > 0) ":${u.port}" else ""}/"
        return runCatching {
            val c = Net.client(ctx).newBuilder().callTimeout(6, TimeUnit.SECONDS).followRedirects(false).build()
            val t0 = System.nanoTime()
            c.newCall(Request.Builder().url(root).head().header("User-Agent", USER_AGENT).build()).execute().close()
            (System.nanoTime() - t0) / 1_000_000
        }.getOrNull()
    }
}
