package com.iptv.tv

import android.app.Activity
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/** Pairs a phone as a remote: scan the code once, then keep the page on the phone. */
class RemoteActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_remote)
        topBar("ريموت الجوال", R.drawable.ic_phone)
        findViewById<android.view.View>(R.id.reset).setOnClickListener {
            Remote.resetKey(this)
            show()
            Toast.makeText(this, "رمز جديد — الجوالات المربوطة قبل ما تقدر تتحكم", Toast.LENGTH_LONG).show()
        }
        show()
        findViewById<android.view.View>(R.id.reset).requestFocus()
    }

    private fun show() {
        Remote.start(this)
        val url = Remote.url(this)
        val status = findViewById<TextView>(R.id.qrStatus)
        if (url == null) {
            findViewById<ImageView>(R.id.qr).setImageDrawable(null)
            status.text = "الشاشة غير متصلة بالشبكة"
            return
        }
        findViewById<ImageView>(R.id.qr).setImageBitmap(qrBitmap(url, 600))
        findViewById<TextView>(R.id.qrUrl).text = url.substringBefore("/r?")
    }
}
