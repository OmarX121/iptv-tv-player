package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Account setup: scan a QR code and fill the details on the phone, or type them with the remote. */
class SetupActivity : Activity() {
    companion object {
        /** The running phone link, for tests. */
        @Volatile var link: PhoneLink? = null
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var m3u: EditText
    private lateinit var server: EditText
    private lateinit var server2: EditText
    private lateinit var user: EditText
    private lateinit var pass: EditText
    private lateinit var doh: CheckBox
    private val p by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        m3u = findViewById(R.id.m3u)
        server = findViewById(R.id.server)
        server2 = findViewById(R.id.server2)
        user = findViewById(R.id.user)
        pass = findViewById(R.id.pass)
        doh = findViewById(R.id.doh)
        m3u.setText(p.getString("m3u", ""))
        server.setText(p.getString("server", ""))
        server2.setText(p.getString("server2", ""))
        user.setText(p.getString("user", ""))
        pass.setText(p.getString("pass", ""))
        doh.isChecked = p.getBoolean("doh", true)
        findViewById<Button>(R.id.save).setOnClickListener { save() }
        startLink()
    }

    private fun startLink() {
        val l = PhoneLink { data -> ui.post { received(data) } }
        val url = runCatching { l.start() }.getOrNull()
        link = l
        val status = findViewById<TextView>(R.id.qrStatus)
        if (url == null) {
            status.text = "الشاشة غير متصلة بالشبكة — استخدم الريموت"
            return
        }
        findViewById<ImageView>(R.id.qr).setImageBitmap(qr(url, 600))
        findViewById<TextView>(R.id.qrUrl).text = url.substringBefore("/?")
    }

    /** Details sent from the phone: show them, then save as if typed. */
    private fun received(d: Map<String, String>) {
        if (isFinishing) return
        val isM3u = d["m3u"].orEmpty().isNotBlank()
        m3u.setText(if (isM3u) d["m3u"] else "")
        server.setText(if (isM3u) "" else d["server"].orEmpty())
        server2.setText(if (isM3u) "" else d["server2"].orEmpty())
        user.setText(if (isM3u) "" else d["user"].orEmpty())
        pass.setText(if (isM3u) "" else d["pass"].orEmpty())
        findViewById<TextView>(R.id.qrStatus).apply {
            text = "✓ وصلت البيانات من الجوال — جارٍ الحفظ…"
            setTextColor(getColor(R.color.gold))
        }
        ui.postDelayed({ save() }, 1200)
    }

    private fun save() {
        val a = m3u.text.toString().trim()
        val s = server.text.toString().trim()
        val u = user.text.toString().trim()
        if (a.isEmpty() && (s.isEmpty() || u.isEmpty())) {
            findViewById<TextView>(R.id.err).text = "أدخل رابط M3U أو بيانات Xtream كاملة"
            return
        }
        p.edit()
            .putString("m3u", a)
            .putString("server", if (a.isEmpty()) s else "")
            .putString("server2", if (a.isEmpty()) server2.text.toString().trim() else "")
            .putString("user", if (a.isEmpty()) u else "")
            .putString("pass", if (a.isEmpty()) pass.text.toString().trim() else "")
            .putBoolean("doh", doh.isChecked)
            .apply()
        java.io.File(filesDir, "playlist.m3u").delete()
        setResult(RESULT_OK)
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        link?.stop(); link = null
    }

    private fun qr(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF0A0A0D.toInt() else 0xFFFFFFFF.toInt() }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }
}
