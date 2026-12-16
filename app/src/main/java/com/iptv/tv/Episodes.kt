package com.iptv.tv

import android.content.Context
import kotlin.math.abs

/**
 * Skip intro and the next-episode countdown. Where a series' intro ends is learned per series:
 * after a skip, a seek within 15 seconds corrects it, no seek confirms it.
 */
object Episodes {
    const val DEFAULT_SKIP = 85_000L     // a typical opening, when the series has taught us nothing yet
    const val SKIP_WINDOW = 180_000L     // the button shows in the first three minutes only
    const val NEXT_BEFORE = 25_000L      // the next-episode card shows this close to the end
    const val COUNTDOWN = 10_000L
    const val LEARN_WITHIN = 15_000L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun introEnd(ctx: Context, series: String): Long? = prefs(ctx).getLong("intro:$series", 0).takeIf { it > 0 }

    fun remember(ctx: Context, series: String, end: Long) {
        if (end in 10_000..600_000) prefs(ctx).edit().putLong("intro:$series", end).apply()
    }

    /** Where a skip goes from [pos]: the learned end of the intro, else a typical opening length on. */
    fun target(learned: Long?, pos: Long) = learned?.takeIf { it > pos + 3000 } ?: (pos + DEFAULT_SKIP)

    fun showSkip(pos: Long, learned: Long?): Boolean {
        val until = learned?.let { minOf(it - 3000, SKIP_WINDOW) } ?: SKIP_WINDOW
        return pos in 3000..until
    }

    /** A seek soon after a skip: the viewer put it right, so that is where the intro ends. */
    fun corrected(skippedTo: Long, landed: Long) = abs(landed - skippedTo) in 1500..90_000

    fun nextDue(pos: Long, dur: Long) = dur > 120_000 && dur - pos in 0..NEXT_BEFORE
}
