package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.ui.PlayerView

/**
 * Plays a movie or a series episode with seek controls, remembers the position,
 * and moves to the next episode when one ends.
 */
class PlayerActivity : Activity(), QualityHost {
    /** One playable entry; a series passes its whole episode list so playback can continue. */
    data class Entry(val key: String, val url: String, val title: String, val subtitle: String, val poster: String,
                     val kind: String, val itemId: String) : java.io.Serializable

    companion object {
        private var pending: List<Entry> = emptyList()
        fun start(ctx: Context, list: List<Entry>, index: Int) {
            pending = list
            ctx.startActivity(Intent(ctx, PlayerActivity::class.java).putExtra("index", index))
        }
    }

    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var title: TextView
    private lateinit var status: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var list: List<Entry> = emptyList()
    private var index = 0
    private var retries = 0
    private lateinit var health: StreamHealth
    private lateinit var skip: TextView
    private lateinit var nextCard: View

    // skip intro: where the last skip went, and when, to learn from a correction
    private var skippedTo = -1L
    private var skippedAt = 0L
    // next episode: when the countdown ends (0 = no card), and the episode the viewer said no for
    private var nextDeadline = 0L
    private var declined = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        list = pending
        index = savedInstanceState?.getInt("index") ?: intent.getIntExtra("index", 0)
        if (list.isEmpty()) { finish(); return }
        view = findViewById(R.id.player)
        title = findViewById(R.id.title)
        status = findViewById(R.id.status)
        skip = findViewById(R.id.skipIntro)
        nextCard = findViewById(R.id.nextCard)
        skip.setOnClickListener { skipIntro() }
        findViewById<View>(R.id.nextNow).setOnClickListener { playNext() }
        findViewById<View>(R.id.nextCancel).setOnClickListener { declined = index; hideNext() }

        health = StreamHealth(this, findViewById(R.id.qPanel))
        health.onStuck = { switchServer() }
        health.onServerBad = { switchServer() }
        val http = OkHttpDataSource.Factory(Net.client(this)).setUserAgent(USER_AGENT).setTransferListener(health)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(30_000)
            .build()
        view.player = player
        health.attach(player)
        view.setShowNextButton(list.size > 1)
        view.setShowPreviousButton(list.size > 1)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> { status.visibility = View.GONE; retries = 0 }
                    Player.STATE_ENDED -> { save(); finish() }
                }
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (player.currentMediaItemIndex == index) return
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    // the previous episode played to its end: mark it finished
                    val e = list[index]
                    Resume.save(this@PlayerActivity, Watched(e.key, e.title, e.subtitle, e.poster, e.url, 1, 1, e.kind, e.itemId, 0))
                }
                index = player.currentMediaItemIndex
                hideNext(); skip.visibility = View.GONE; settleSkip()
                showTitle()
                retries = 0
                health.reset()
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                // a seek by the viewer soon after skipping the intro shows where it really ends
                if (reason == Player.DISCONTINUITY_REASON_SEEK && skippedTo >= 0 && new.mediaItemIndex == old.mediaItemIndex &&
                    SystemClock.uptimeMillis() - skippedAt < Episodes.LEARN_WITHIN && Episodes.corrected(skippedTo, new.positionMs)) {
                    Episodes.remember(this@PlayerActivity, list[index].itemId, new.positionMs)
                    skippedTo = -1
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                retries++
                when {
                    retries == 1 -> retry()
                    retries == 2 && switchServer() -> {}
                    retries <= 3 -> retry()
                    else -> showStatus("تعذّر التشغيل (${error.errorCodeName})")
                }
            }
        })
        load()
        ui.postDelayed(saver, 10_000)
        ui.post(ticker)
    }

    private fun load() {
        val pos = Resume.position(this, list[index].key)
        player.setMediaItems(items(), index, pos)
        player.prepare()
        player.playWhenReady = true
        showTitle()
        if (pos > 0) showStatus("متابعة من ${fmt(pos)}", 3000)
    }

    private fun items() = list.map { MediaItem.Builder().setUri(Servers.route(this, it.url)).setMediaId(it.key).build() }

    private fun retry() {
        showStatus("إعادة الاتصال…")
        ui.postDelayed({ player.prepare(); player.play() }, 1200)
    }

    /** Continues the same episode at the same moment from the other server; false when there is no backup. */
    private fun switchServer(): Boolean {
        val cur = player.currentMediaItem?.localConfiguration?.uri?.toString() ?: return false
        Servers.failover(this, cur) ?: return false
        val at = player.currentPosition
        player.setMediaItems(items(), player.currentMediaItemIndex, at)
        player.prepare()
        player.playWhenReady = true
        health.reset()
        showStatus("تحوّلنا للسيرفر ${Servers.label(this)} ✓", 3000)
        return true
    }

    override fun toggleQuality() { view.hideController(); health.toggle() }

    private fun showTitle() {
        val e = list[index]
        title.text = listOf(e.title, e.subtitle).filter { it.isNotBlank() }.joinToString(" — ")
        title.visibility = View.VISIBLE
        ui.removeCallbacks(hideTitle)
        ui.postDelayed(hideTitle, 5000)
    }

    // ---------- skip intro and next episode ----------

    private fun episode() = list.getOrNull(index)?.kind == "episode"

    private val ticker = object : Runnable {
        override fun run() { tick(); ui.postDelayed(this, 500) }
    }

    private fun tick() {
        if (!::player.isInitialized || !episode()) return
        val pos = player.currentPosition
        val dur = player.duration
        val learned = Episodes.introEnd(this, list[index].itemId)
        val wantSkip = player.isPlaying && Episodes.showSkip(pos, learned) && nextDeadline == 0L
        if (wantSkip != (skip.visibility == View.VISIBLE)) skip.visibility = if (wantSkip) View.VISIBLE else View.GONE
        if (skippedTo >= 0 && SystemClock.uptimeMillis() - skippedAt >= Episodes.LEARN_WITHIN) settleSkip()

        if (nextDeadline == 0L) {
            if (player.hasNextMediaItem() && declined != index && player.isPlaying && Episodes.nextDue(pos, dur)) showNext()
            return
        }
        if (!player.isPlaying) nextDeadline += 500 // paused: hold the countdown
        val left = nextDeadline - SystemClock.uptimeMillis()
        if (left <= 0) { playNext(); return }
        findViewById<TextView>(R.id.nextCount).text = "تبدأ بعد ${(left + 999) / 1000} ث"
        findViewById<ProgressBar>(R.id.nextBar).progress = (1000 - left * 1000 / Episodes.COUNTDOWN).toInt()
    }

    private fun skipIntro() {
        val learned = Episodes.introEnd(this, list[index].itemId)
        var to = Episodes.target(learned, player.currentPosition)
        if (player.duration > 0) to = to.coerceAtMost(player.duration - 30_000).coerceAtLeast(player.currentPosition)
        player.seekTo(to)
        skippedTo = if (learned == null) to else -1 // a learned point needs no confirming
        skippedAt = SystemClock.uptimeMillis()
        skip.visibility = View.GONE
        showStatus("تخطّينا المقدمة ⏭", 1500)
    }

    /** No correction came after the skip: the guess was right, keep it for the coming episodes. */
    private fun settleSkip() {
        if (skippedTo >= 0) Episodes.remember(this, list[index].itemId, skippedTo)
        skippedTo = -1
    }

    private fun showNext() {
        val n = list.getOrNull(index + 1) ?: return
        view.hideController()
        skip.visibility = View.GONE
        findViewById<TextView>(R.id.nextTitle).text = n.subtitle.ifBlank { n.title }
        findViewById<TextView>(R.id.nextCount).text = "تبدأ بعد ${Episodes.COUNTDOWN / 1000} ث"
        findViewById<ProgressBar>(R.id.nextBar).progress = 0
        nextCard.visibility = View.VISIBLE
        nextDeadline = SystemClock.uptimeMillis() + Episodes.COUNTDOWN
        findViewById<View>(R.id.nextNow).requestFocus()
    }

    private fun hideNext() {
        if (nextCard.visibility == View.GONE && nextDeadline == 0L) return
        val hadFocus = nextCard.hasFocus()
        nextDeadline = 0L
        nextCard.visibility = View.GONE
        if (hadFocus) view.requestFocus()
    }

    private fun playNext() {
        if (!player.hasNextMediaItem()) { hideNext(); return }
        val e = list[index]
        Resume.save(this, Watched(e.key, e.title, e.subtitle, e.poster, e.url, 1, 1, e.kind, e.itemId, 0))
        hideNext()
        player.seekToNextMediaItem()
        player.playWhenReady = true
    }

    private fun next() { if (player.hasNextMediaItem()) player.seekToNextMediaItem() }

    private val hideTitle = Runnable { title.visibility = View.GONE }
    private val saver = object : Runnable {
        override fun run() { save(); ui.postDelayed(this, 10_000) }
    }

    private fun save() {
        if (!::player.isInitialized || list.isEmpty()) return
        val e = list.getOrNull(player.currentMediaItemIndex) ?: return
        val pos = player.currentPosition
        val dur = player.duration.takeIf { it > 0 } ?: 0L
        if (pos < 5000 && player.playbackState != Player.STATE_ENDED) return
        Resume.save(this, Watched(e.key, e.title, e.subtitle, e.poster, e.url,
            if (player.playbackState == Player.STATE_ENDED) dur else pos, dur, e.kind, e.itemId, 0))
    }

    private fun showStatus(t: String, hideMs: Long = 0) {
        status.text = t
        status.visibility = View.VISIBLE
        if (hideMs > 0) ui.postDelayed({ status.visibility = View.GONE }, hideMs)
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // the next-episode card has the focus: its buttons take the keys, back says no
        if (!::nextCard.isInitialized) return super.dispatchKeyEvent(e)
        if (nextCard.visibility == View.VISIBLE) {
            if (e.keyCode == KeyEvent.KEYCODE_BACK) {
                if (e.action == KeyEvent.ACTION_UP) { declined = index; hideNext() }
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        val ok = e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER
        if (ok && skip.visibility == View.VISIBLE && !view.isControllerFullyVisible) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) skipIntro()
            return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && !view.isControllerFullyVisible) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { player.seekBack(); view.showController(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { player.seekForward(); view.showController(); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> if (player.hasNextMediaItem()) { next(); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_INFO -> { health.toggle(); return true }
                KeyEvent.KEYCODE_BACK -> if (health.isOpen()) { health.hide(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("index", index) }
    override fun onPause() { super.onPause(); save() }
    override fun onStop() { super.onStop(); if (::player.isInitialized) player.pause() }
    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        if (::player.isInitialized) { health.release(); player.release() }
    }
}
