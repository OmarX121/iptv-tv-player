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

/** Keeps the focused row in the middle of a list and glides there, as TV guides do. */
class CenterLayoutManager(ctx: Context) : androidx.recyclerview.widget.LinearLayoutManager(ctx) {
    override fun requestChildRectangleOnScreen(parent: androidx.recyclerview.widget.RecyclerView, child: View,
                                               rect: android.graphics.Rect, immediate: Boolean, focusedChildVisible: Boolean): Boolean {
        val dy = (child.top + child.height / 2) - parent.height / 2
        if (dy == 0) return false
        if (immediate) parent.scrollBy(0, dy) else parent.smoothScrollBy(0, dy, android.view.animation.DecelerateInterpolator(1.5f))
        return true
    }

    // rows above and below the screen are laid out early, so a held arrow key never waits for them
    override fun calculateExtraLayoutSpace(state: androidx.recyclerview.widget.RecyclerView.State, extra: IntArray) {
        extra[0] = height / 2; extra[1] = height / 2
    }
}

/** The dark veil behind the live guide, deepest on the side the guide comes from. */
fun sideScrim(rtl: Boolean): android.graphics.drawable.Drawable {
    return android.graphics.drawable.GradientDrawable(
        if (rtl) android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT else android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(0xF70A0A0D.toInt(), 0xF00A0A0D.toInt(), 0xC80A0A0D.toInt(), 0x400A0A0D.toInt()))
}

/** Two letters for a channel without a logo: "MBC 1" → "M1", "الجزيرة" → "ال". */
fun initialsOf(name: String): String {
    val words = name.replace(Regex("""[^\p{L}\p{N} ]"""), " ").split(' ').filter { it.isNotBlank() }
        .filterNot { it.uppercase() in setOf("HD", "FHD", "SD", "4K", "UHD", "AR", "TV") }
    return when {
        words.isEmpty() -> "TV"
        words.size == 1 -> words[0].take(2)
        else -> "${words[0].first()}${words[1].first()}"
    }.uppercase()
}
