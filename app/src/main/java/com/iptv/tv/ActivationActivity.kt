package com.iptv.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** The gate: OR does not open until the owner's code is entered (once per device). */
class ActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Activation.isActive(this)) { open(); return }
        setContentView(R.layout.activity_activation)
        val field = findViewById<EditText>(R.id.code)
        val error = findViewById<TextView>(R.id.error)
        val submit = {
            if (Activation.activate(this, field.text.toString())) open()
            else {
                error.visibility = View.VISIBLE
                field.text?.clear()
                field.requestFocus()
            }
        }
        findViewById<Button>(R.id.enter).setOnClickListener { submit() }
        field.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE || id == EditorInfo.IME_ACTION_GO) { submit(); true } else false
        }
        field.setOnKeyListener { _, k, e ->
            if (e.action == KeyEvent.ACTION_UP && (k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER)) { submit(); true } else false
        }
        field.requestFocus()
    }

    private fun open() {
        startActivity(Intent(this, HomeActivity::class.java))
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    // the gate cannot be skipped with Back
    override fun onBackPressed() { finishAffinity() }
}
