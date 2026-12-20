package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.concurrent.thread

/**
 * Browses and plays the owner's own TorBox cloud library. It lists what is already in the
 * account and streams it; it does not search for or add content.
 */
class TorBoxActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private var items: List<TorBox.File> = emptyList()
    private var titles: Map<TorBox.File, String> = emptyMap()
    private var loadingLink = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_torbox)
        topBar("تور بوكس", R.drawable.ic_tune)
        findViewById<RecyclerView>(R.id.list).layoutManager = LinearLayoutManager(this)
        if (TorBox.configured(this)) load() else connect()
    }

    // ---------- connect ----------

    private fun connect() {
        val panel = findViewById<View>(R.id.connect)
        panel.visibility = View.VISIBLE
        findViewById<View>(R.id.libraryBox).visibility = View.GONE
        val field = findViewById<EditText>(R.id.key)
        field.setText(TorBox.key(this))
        val go = {
            val k = field.text.toString().trim()
            if (k.isBlank()) field.requestFocus()
            else { TorBox.saveKey(this, k); panel.visibility = View.GONE; load() }
        }
        findViewById<Button>(R.id.connectBtn).setOnClickListener { go() }
        field.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_GO) { go(); true } else false }
        field.requestFocus()
    }

    // ---------- library ----------

    private fun load() {
        val bar = findViewById<View>(R.id.bar)
        val box = findViewById<View>(R.id.libraryBox)
        val empty = findViewById<TextView>(R.id.empty)
        bar.visibility = View.VISIBLE
        box.visibility = View.VISIBLE
        empty.visibility = View.GONE
        thread {
            val r = runCatching { TorBox.library(applicationContext) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                bar.visibility = View.GONE
                r.onSuccess { entries ->
                    val flat = ArrayList<TorBox.File>()
                    val names = HashMap<TorBox.File, String>()
                    for (e in entries) for (f in e.files) { flat += f; names[f] = e.title }
                    items = flat
                    titles = names
                    findViewById<RecyclerView>(R.id.list).adapter = Adapter()
                    if (flat.isEmpty()) {
                        empty.text = "لا يوجد محتوى في حسابك.\nأضف ملفاتك من موقع تور بوكس ثم ارجع هنا."
                        empty.visibility = View.VISIBLE
                    }
                }.onFailure {
                    if (it is TorBoxAuth) { TorBox.clear(this); Toast.makeText(this, it.message, Toast.LENGTH_LONG).show(); connect() }
                    else { empty.text = "تعذّر تحميل المكتبة: ${it.message.orEmpty().take(120)}"; empty.visibility = View.VISIBLE }
                }
            }
        }
    }

    private fun play(f: TorBox.File) {
        if (loadingLink) return
        loadingLink = true
        val t = Toast.makeText(this, "جارٍ التحضير…", Toast.LENGTH_SHORT).also { it.show() }
        thread {
            val r = runCatching { TorBox.link(applicationContext, f) }
            ui.post {
                loadingLink = false
                t.cancel()
                if (isFinishing) return@post
                r.onSuccess { url ->
                    val title = titles[f] ?: f.name
                    PlayerActivity.start(this, listOf(
                        PlayerActivity.Entry("tb:${f.source}:${f.itemId}:${f.fileId}", url, title, f.name, "", "movie", "tb${f.itemId}")
                    ), 0)
                }.onFailure { Toast.makeText(this, it.message ?: "تعذّر التشغيل", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun sizeText(b: Long): String {
        if (b <= 0) return ""
        val gb = b / 1_073_741_824.0
        return if (gb >= 1) ltr(String.format(java.util.Locale.US, "%.1f GB", gb))
        else ltr(String.format(java.util.Locale.US, "%.0f MB", b / 1_048_576.0))
    }

    private val sourceLabel = mapOf("torrents" to "تورنت", "usenet" to "يوزنت", "webdl" to "رابط")

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val badge: TextView = v.findViewById(R.id.badge)
        val title: TextView = v.findViewById(R.id.title)
        val sub: TextView = v.findViewById(R.id.sub)
        val size: TextView = v.findViewById(R.id.size)
    }

    inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.item_torbox, p, false))
        override fun onBindViewHolder(h: VH, i: Int) {
            val f = items[i]
            h.badge.text = sourceLabel[f.source] ?: f.source
            h.title.text = titles[f] ?: f.name
            h.sub.text = f.name
            h.size.text = sizeText(f.size)
            h.itemView.setOnClickListener { play(f) }
        }
    }
}
