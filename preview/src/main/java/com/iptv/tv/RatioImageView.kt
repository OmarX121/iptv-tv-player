package com.iptv.tv

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView

class RatioImageView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ImageView(ctx, attrs) {
    var ratio = 1.5f
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * ratio).toInt())
    }
}
