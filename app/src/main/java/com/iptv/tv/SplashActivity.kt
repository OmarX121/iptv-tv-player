package com.iptv.tv

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/** OR intro: light beams, the gold monogram, then the home screen. */
class SplashActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)
        val calm = runCatching {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE) == 0f
        }.getOrDefault(false)
        if (calm) { listOf(R.id.logo, R.id.tag, R.id.ring).forEach { findViewById<View>(it).alpha = 1f }; go(600); return }

        val logo = findViewById<View>(R.id.logo)
        logo.scaleX = 0.6f; logo.scaleY = 0.6f
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(700).setInterpolator(OvershootInterpolator(1.4f)).start()
        findViewById<View>(R.id.ring).animate().alpha(1f).setStartDelay(250).setDuration(600).start()
        ObjectAnimator.ofFloat(findViewById(R.id.ring), "scaleX", 0.9f, 1.12f).apply {
            duration = 1100; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
        }
        ObjectAnimator.ofFloat(findViewById(R.id.ring), "scaleY", 0.9f, 1.12f).apply {
            duration = 1100; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
        }
        listOf(R.id.beam1 to -260f, R.id.beam2 to 260f).forEach { (id, from) ->
            val b = findViewById<View>(id)
            b.translationX = from
            b.animate().alpha(1f).translationX(0f).setDuration(1400).setInterpolator(DecelerateInterpolator()).start()
        }
        val tag = findViewById<View>(R.id.tag)
        tag.translationY = 20f
        tag.animate().alpha(1f).translationY(0f).setStartDelay(450).setDuration(600).start()
        val bar = findViewById<View>(R.id.bar)
        bar.post {
            bar.pivotX = if (bar.layoutDirection == View.LAYOUT_DIRECTION_RTL) bar.width.toFloat() else 0f
            bar.animate().scaleX(1f).setStartDelay(300).setDuration(1500).setInterpolator(DecelerateInterpolator()).start()
        }
        go(1900)
    }

    private fun go(ms: Long) = ui.postDelayed({
        if (isFinishing) return@postDelayed
        startActivity(Intent(this, ActivationActivity::class.java))
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }, ms)

    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null) }
}
