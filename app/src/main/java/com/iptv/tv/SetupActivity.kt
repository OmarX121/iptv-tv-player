package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView

class SetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        val p = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val m3u = findViewById<EditText>(R.id.m3u)
        val server = findViewById<EditText>(R.id.server)
        val server2 = findViewById<EditText>(R.id.server2)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        m3u.setText(p.getString("m3u", ""))
        server.setText(p.getString("server", ""))
        server2.setText(p.getString("server2", ""))
        user.setText(p.getString("user", ""))
        pass.setText(p.getString("pass", ""))
        val doh = findViewById<CheckBox>(R.id.doh)
        doh.isChecked = p.getBoolean("doh", true)

        findViewById<Button>(R.id.save).setOnClickListener {
            val a = m3u.text.toString().trim()
            val s = server.text.toString().trim()
            val u = user.text.toString().trim()
            if (a.isEmpty() && (s.isEmpty() || u.isEmpty())) {
                findViewById<TextView>(R.id.err).text = "أدخل رابط M3U أو بيانات Xtream كاملة"
                return@setOnClickListener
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
    }
}
