package com.iptv.tv

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import java.lang.ref.WeakReference
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The phone as a remote: a page on the home network with arrow keys, playback buttons, volume,
 * and a text box that types into the TV (search). It runs only while OR is on screen,
 * and only a phone that scanned the pairing code (which carries a secret key) can use it.
 */
object Remote {
    const val PORT = 8766
    private val ui = Handler(Looper.getMainLooper())
    private var server: ServerSocket? = null
    private lateinit var app: Context
    @Volatile private var current: WeakReference<Activity>? = null
    /** Off in tests: key presses go straight to the screen instead of through the input system. */
    @Volatile var inject = true

    fun key(ctx: Context): String {
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        return p.getString("remoteKey", null) ?: MiniHttp.newKey().also { p.edit().putString("remoteKey", it).commit() }
    }

    /** A new key: phones paired before can no longer control the TV. */
    fun resetKey(ctx: Context) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("remoteKey", MiniHttp.newKey()).commit()
    }

    val port get() = server?.localPort ?: PORT

    fun url(ctx: Context): String? = PhoneLink.lanAddress()?.let { "http://$it:$port/r?k=${key(ctx)}" }

    fun resumed(a: Activity) { current = WeakReference(a) }

    @Synchronized fun start(ctx: Context) {
        app = ctx.applicationContext
        if (server?.isClosed == false) return
        server = runCatching { MiniHttp.serve(PORT, "remote", ::handle) }.getOrNull()
    }

    @Synchronized fun stop() { runCatching { server?.close() }; server = null }

    private fun handle(c: Socket, r: MiniHttp.Request) {
        if (r.query["k"] != key(app)) return MiniHttp.reply(c, 403, page(false))
        when (r.path) {
            "/r" -> MiniHttp.reply(c, 200, page(true))
            "/c" -> { command(r.form["c"].orEmpty()); MiniHttp.reply(c, 200, status(), "application/json") }
            "/t" -> {
                if (r.tooLarge) return MiniHttp.reply(c, 413, "")
                onMain { type(r.form["q"].orEmpty().take(200), r.form["go"] == "1") }
                MiniHttp.reply(c, 200, status(), "application/json")
            }
            "/s" -> MiniHttp.reply(c, 200, status(), "application/json")
            else -> MiniHttp.reply(c, 404, "")
        }
    }

    /** Runs on the UI thread and waits for it, so the answer reflects the new screen. */
    private fun onMain(f: () -> Unit) {
        val done = CountDownLatch(1)
        ui.post { runCatching(f); done.countDown() }
        done.await(2, TimeUnit.SECONDS)
    }

    private fun activity(): Activity? = current?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    private val keys = mapOf(
        "up" to KeyEvent.KEYCODE_DPAD_UP, "down" to KeyEvent.KEYCODE_DPAD_DOWN,
        "left" to KeyEvent.KEYCODE_DPAD_LEFT, "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
        "ok" to KeyEvent.KEYCODE_DPAD_CENTER, "back" to KeyEvent.KEYCODE_BACK,
        "play" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "rew" to KeyEvent.KEYCODE_MEDIA_REWIND,
        "ff" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, "chup" to KeyEvent.KEYCODE_CHANNEL_UP,
        "chdn" to KeyEvent.KEYCODE_CHANNEL_DOWN, "menu" to KeyEvent.KEYCODE_MENU,
        "info" to KeyEvent.KEYCODE_INFO, "next" to KeyEvent.KEYCODE_MEDIA_NEXT,
    )

    /** Called on a connection thread. */
    fun command(cmd: String) {
        val code = keys[cmd]
        if (code != null) {
            if (!(inject && injected(code))) onMain { press(activity(), code) }
            return
        }
        onMain { other(cmd) }
    }

    private fun other(cmd: String) {
        val a = activity()
        when (cmd) {
            "home" -> app.startActivity(Intent(app, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            "search" -> type(null, false)
            "quality" -> (a as? QualityHost)?.toggleQuality()
            "volup", "voldn", "mute" -> (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                when (cmd) { "volup" -> AudioManager.ADJUST_RAISE; "voldn" -> AudioManager.ADJUST_LOWER; else -> AudioManager.ADJUST_TOGGLE_MUTE },
                AudioManager.FLAG_SHOW_UI)
        }
    }

    /**
     * A key press as if it came from the TV remote: the input system delivers it to whatever has focus
     * in OR, dialogs included. Android allows this only into the app's own windows; anywhere else it is refused.
     */
    private fun injected(code: Int): Boolean =
        activity() != null && runCatching { Instrumentation().sendKeyDownUpSync(code) }.isSuccess

    /** The fallback: the press is handed to the screen directly. */
    private fun press(a: Activity?, code: Int) {
        a ?: return
        if (code == KeyEvent.KEYCODE_BACK) { a.onBackPressed(); return }
        val handled = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        if (handled) return
        val dir = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> return
        }
        val f = a.window.decorView.findFocus()
        if (f == null) a.window.decorView.findViewById<View>(android.R.id.content)?.let { (it as? android.view.ViewGroup)?.getChildAt(0)?.requestFocus(dir) }
        else f.focusSearch(dir)?.requestFocus(dir)
    }

    /**
     * Text from the phone: goes into the text box that has focus, or the screen's search box,
     * or opens the search screen with it.
     */
    private var opened = 0L

    /** [q] null only moves to the search box. */
    fun type(q: String?, submit: Boolean) {
        val a = activity()
        val box = (a?.window?.decorView?.findFocus() as? EditText) ?: (a?.findViewById<View>(R.id.search) as? EditText)?.takeIf { it.isShown }
        if (box == null) {
            val now = System.currentTimeMillis()
            // the search screen is still opening: give the text to it once it is up
            if (now - opened < 1500) { ui.postDelayed({ type(q, submit) }, 600); return }
            opened = now
            app.startActivity(Intent(app, BrowseActivity::class.java).putExtra("mode", BrowseActivity.SEARCH).putExtra("q", q.orEmpty())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (q != null && box.text.toString() != q) { box.setText(q); box.setSelection(box.text.length) }
        if (!box.isFocused) box.requestFocus()
        if (submit) box.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
    }

    private val screens = mapOf(
        "HomeActivity" to "الرئيسية", "MainActivity" to "البث المباشر", "CatalogActivity" to "المكتبة",
        "DetailActivity" to "التفاصيل", "PlayerActivity" to "يعرض الآن", "BrowseActivity" to "البحث",
        "SetupActivity" to "الإعدادات", "TonightActivity" to "وش أشوف الليلة؟", "RemoteActivity" to "ريموت الجوال",
        "SplashActivity" to "OR",
    )

    private fun status(): String {
        val a = activity()
        val typing = a?.window?.decorView?.findFocus() is EditText
        val screen = screens[a?.javaClass?.simpleName] ?: ""
        val q = org.json.JSONObject.quote(screen)
        return "{\"screen\":$q,\"typing\":$typing,\"quality\":${a is QualityHost}}"
    }

    private fun page(ok: Boolean): String {
        if (!ok) return """<!DOCTYPE html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>OR</title><style>${MiniHttp.CSS}</style></head><body><div class="w"><div class="logo">OR</div>
<h1>الرابط غير صالح</h1><p>افتح «ريموت الجوال» في OR وامسح الرمز من جديد.</p></div></body></html>"""
        val k = key(app)
        return """<!DOCTYPE html><html lang="ar" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<meta name="apple-mobile-web-app-capable" content="yes"><meta name="theme-color" content="#0a0a0d">
<title>OR ريموت</title><style>${MiniHttp.CSS}
body{padding:16px 16px 28px;user-select:none;-webkit-user-select:none}
.top{display:flex;align-items:center;justify-content:space-between;margin-bottom:14px}.top .logo{font-size:30px}
.st{font-size:13px;color:#9c98a3}.st b{color:#e9b949;font-weight:700}.st.off b{color:#ff6b6b}
.srch{display:flex;gap:8px}.srch input{flex:1;direction:auto;text-align:right}
.srch button{min-width:64px;border:0;border-radius:14px;background:#e9b949;color:#14110a;font:800 16px system-ui}
.pad{position:relative;width:min(78vw,300px);height:min(78vw,300px);margin:22px auto 18px;border-radius:50%;
background:radial-gradient(circle at 50% 35%,#24242e,#15151b);border:1px solid #2b2b36;box-shadow:0 10px 40px #0008}
.pad button{position:absolute;border:0;background:none;color:#f5f2ea;font-size:30px;width:33%;height:33%}
.pad .u{top:0;left:33.5%}.pad .d{bottom:0;left:33.5%}.pad .l{left:0;top:33.5%}.pad .r{right:0;top:33.5%}
.pad .ok{top:33.5%;left:33.5%;border-radius:50%;background:linear-gradient(135deg,#ffe3a1,#e9b949 55%,#c08e2e);color:#14110a;font:800 20px system-ui}
.row{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;margin-top:10px}
.row button{min-height:58px;border-radius:16px;border:1px solid #2b2b36;background:#1d1d26;color:#f5f2ea;font:700 14px system-ui;padding:4px}
.row button i{display:block;font-style:normal;font-size:22px;line-height:1.1;color:#e9b949;direction:ltr;unicode-bidi:isolate}
button:active{transform:scale(.94);filter:brightness(1.25)}
</style></head><body><div class="w">
<div class="top"><div class="logo">OR</div><div class="st" id="st">جارٍ الاتصال…</div></div>
<form class="srch" id="f"><input id="q" placeholder="اكتب للبحث في التلفزيون…" autocomplete="off" enterkeyhint="search"><button>بحث</button></form>
<div class="pad">
<button class="u" data-c="up">▲</button><button class="l" data-c="left">◀</button><button class="ok" data-c="ok">OK</button>
<button class="r" data-c="right">▶</button><button class="d" data-c="down">▼</button></div>
<div class="row">
<button data-c="back"><i>↩</i>رجوع</button><button data-c="home"><i>⌂</i>الرئيسية</button>
<button data-c="menu"><i>☰</i>القائمة</button><button data-c="info"><i>ℹ</i>معلومات</button>
<button data-c="next"><i>⇥</i>التالية</button><button data-c="ff"><i>»</i>تقديم</button>
<button data-c="play"><i>❚❚</i>تشغيل</button><button data-c="rew"><i>«</i>رجوع 10ث</button>
<button data-c="chup"><i>＋</i>قناة</button><button data-c="chdn"><i>－</i>قناة</button>
<button data-c="volup"><i>♪+</i>الصوت</button><button data-c="voldn"><i>♪−</i>الصوت</button>
<button data-c="mute"><i>♪×</i>كتم</button><button data-c="quality"><i>◎</i>الجودة</button>
<button data-c="search"><i>⌕</i>بحث</button><button data-c="ok"><i>●</i>اختيار</button>
</div></div>
<script>
const K='$k',st=document.getElementById('st'),q=document.getElementById('q');
function show(j){st.className='st';st.innerHTML='متصل ✓ <b>'+(j.screen||'OR')+'</b>'}
function off(){st.className='st off';st.innerHTML='<b>غير متصل</b> — افتح OR على التلفزيون'}
function post(p,b){return fetch(p+'?k='+K,{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:b})
 .then(r=>r.json()).then(show).catch(off)}
document.querySelectorAll('[data-c]').forEach(b=>{
 const go=()=>{navigator.vibrate&&navigator.vibrate(12);post('/c','c='+b.dataset.c)};
 let t;b.addEventListener('pointerdown',e=>{e.preventDefault();go();
  if(/up|down|left|right|volup|voldn/.test(b.dataset.c))t=setTimeout(function rep(){go();t=setTimeout(rep,140)},450)});
 ['pointerup','pointerleave','pointercancel'].forEach(ev=>b.addEventListener(ev,()=>clearTimeout(t)));
 b.addEventListener('click',e=>e.preventDefault())});
let qt;q.addEventListener('input',()=>{clearTimeout(qt);qt=setTimeout(()=>post('/t','q='+encodeURIComponent(q.value)),350)});
document.getElementById('f').addEventListener('submit',e=>{e.preventDefault();q.blur();post('/t','go=1&q='+encodeURIComponent(q.value))});
function ping(){fetch('/s?k='+K).then(r=>r.json()).then(show).catch(off)}ping();setInterval(ping,4000);
</script></body></html>"""
    }
}
