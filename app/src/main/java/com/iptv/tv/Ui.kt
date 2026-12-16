package com.iptv.tv

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView

/** Image that keeps a fixed height/width ratio (posters 1.5, wide images 0.5625). */
class RatioImageView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ImageView(ctx, attrs) {
    var ratio = 1.5f
        set(v) { field = v; requestLayout() }
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * ratio).toInt())
    }
}

/** Grows a card a little while it has focus, as TV launchers do. */
fun View.zoomOnFocus(scale: Float = 1.06f) {
    setOnFocusChangeListener { v, has ->
        v.animate().scaleX(if (has) scale else 1f).scaleY(if (has) scale else 1f).setDuration(120).start()
        v.elevation = if (has) 12f else 0f
    }
}

/** Movie and series lists stay in memory while the app runs, so going back and forth is instant. */
object Catalog {
    val items = HashMap<Boolean, List<Item>>()
    val cats = HashMap<Boolean, List<Category>>()
    /** IMDb standing of the titles, by item id. */
    val rated = HashMap<Boolean, Map<String, Rated>>()

    private val itemLocks = mapOf(false to Any(), true to Any())
    private val ratedLocks = mapOf(false to Any(), true to Any())

    /** Movies or series with their sections, loaded once for all screens; null without an Xtream account. */
    fun ensure(ctx: Context, series: Boolean, progress: (Int) -> Unit = {}): List<Item>? = synchronized(itemLocks.getValue(series)) {
        items[series]?.let { return it }
        val c = Xtream.creds(ctx) ?: return null
        val cs = Xtream.categories(ctx, c, if (series) "get_series_categories" else "get_vod_categories")
        val its = Xtream.items(ctx, c, series, progress)
        cats[series] = cs
        items[series] = its
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
            .putLong("vodUpdated", System.currentTimeMillis()).putInt(if (series) "seriesCount" else "movieCount", its.size).apply()
        its
    }

    fun clear() { items.clear(); cats.clear(); rated.clear() }

    /** IMDb ratings matched to the catalog (empty when the list could not be had). */
    fun ensureRated(ctx: Context, series: Boolean): Map<String, Rated> = synchronized(ratedLocks.getValue(series)) {
        rated[series]?.let { return it }
        val its = ensure(ctx, series) ?: return emptyMap()
        Ratings.rate(ctx, its, series).also { if (it.isNotEmpty()) rated[series] = it }
    }

    /** Gets movies, series and their ratings ready in the background while the viewer is on the home screen. */
    fun prefetch(ctx: Context) = kotlin.concurrent.thread(isDaemon = true, priority = Thread.MIN_PRIORITY) {
        for (s in listOf(false, true)) runCatching { ensureRated(ctx.applicationContext, s) }
    }
}

/** Fills the shared top bar (back, icon, title, clock). */
fun android.app.Activity.topBar(title: String, icon: Int) {
    findViewById<View>(R.id.back).setOnClickListener { finish() }
    findViewById<ImageView>(R.id.topIcon).setImageResource(icon)
    findViewById<android.widget.TextView>(R.id.heading).text = title
    findViewById<android.widget.TextView>(R.id.clock).text =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
}

/** Loads a poster into a rounded image (the background shape gives the corners). */
fun ImageView.poster(url: String?) {
    clipToOutline = true
    if (url.isNullOrBlank()) { setImageDrawable(null); return }
    this.load(url)
}

private fun ImageView.load(url: String) = coil.Coil.imageLoader(context).enqueue(
    coil.request.ImageRequest.Builder(context).data(url).target(this).crossfade(150).build())

/** A QR code drawn dark on white, [size] pixels square. */
fun qrBitmap(text: String, size: Int): android.graphics.Bitmap {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 0,
            com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M))
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF0A0A0D.toInt() else 0xFFFFFFFF.toInt() }
    return android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.ARGB_8888)
}
