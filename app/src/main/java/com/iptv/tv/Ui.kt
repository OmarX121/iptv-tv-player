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
}
