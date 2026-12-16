package com.iptv.tv

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/**
 * A tiny web page served by the TV on the home network while the setup screen is open.
 * The QR code holds its address and a one-time key; the phone fills the form and the TV receives it.
 * Requests without the key are refused, and the server stops when the screen closes.
 */
class PhoneLink(private val onReceive: (Map<String, String>) -> Unit) {
    val key: String = MiniHttp.newKey()
    private var server: ServerSocket? = null
    var port = 0
        private set

    /** Starts listening; returns the address to put in the QR code, or null when the TV has no network. */
    fun start(): String? {
        val ip = lanAddress()
        val s = MiniHttp.serve(8765, "phone-link", ::handle)
        server = s
        port = s.localPort
        return ip?.let { "http://$it:$port/?k=$key" }
    }

    fun stop() { runCatching { server?.close() } }

    private fun handle(c: Socket, r: MiniHttp.Request) {
        if (r.query["k"] != key) return MiniHttp.reply(c, 403, page("الرابط غير صالح", "امسح رمز QR الظاهر على الشاشة من جديد.", form = false))
        when (r.method) {
            "GET" -> MiniHttp.reply(c, 200, page("ربط شاشة OR", "اكتب بيانات اشتراكك هنا وتوصل للشاشة مباشرة.", form = true))
            "POST" -> {
                if (r.tooLarge || r.form.isEmpty()) return MiniHttp.reply(c, 413, page("خطأ", "البيانات غير صالحة.", form = false))
                val data = r.form
                val ok = data["m3u"].orEmpty().isNotBlank() || (data["server"].orEmpty().isNotBlank() && data["user"].orEmpty().isNotBlank())
                if (!ok) return MiniHttp.reply(c, 400, page("البيانات ناقصة", "اكتب رابط M3U، أو السيرفر واسم المستخدم.", form = true))
                onReceive(data)
                MiniHttp.reply(c, 200, page("تم ✓", "وصلت البيانات للشاشة. ارجع للتلفزيون واستمتع.", form = false, done = true))
            }
            else -> MiniHttp.reply(c, 405, "")
        }
    }

    private fun page(title: String, sub: String, form: Boolean, done: Boolean = false): String = """<!DOCTYPE html>
<html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>OR</title><style>
${MiniHttp.CSS}
.tabs{display:flex;gap:8px;margin-bottom:14px}.tabs button{flex:1;min-height:46px;border-radius:23px;border:1px solid #3a3a46;background:#1d1d26;color:#f5f2ea;font:inherit;font-weight:700}
.tabs button.on{background:linear-gradient(90deg,#ffe3a1,#e9b949,#c08e2e);color:#14110a;border:0}
label{display:block;color:#9c98a3;font-size:14px;margin:14px 2px 6px}
input{direction:ltr;text-align:left}
.hide{display:none}.ok{font-size:64px;text-align:center;color:#e9b949}
</style></head><body><div class="w"><div class="logo">OR</div>
${if (done) "<div class=\"ok\">✓</div>" else ""}<h1>$title</h1><p>$sub</p>
${if (form) """<div class="tabs"><button type="button" id="tx" class="on">Xtream</button><button type="button" id="tm">رابط M3U</button></div>
<form method="post" action="/?k=$key">
<div id="fx"><label>السيرفر</label><input name="server" placeholder="http://server:port" inputmode="url" autocomplete="off">
<label>سيرفر احتياطي (اختياري)</label><input name="server2" placeholder="http://server2:port" inputmode="url" autocomplete="off">
<label>اسم المستخدم</label><input name="user" autocomplete="off" autocapitalize="none">
<label>كلمة المرور</label><input name="pass" autocomplete="off" autocapitalize="none"></div>
<div id="fm" class="hide"><label>رابط القائمة</label><input name="m3u" placeholder="http://example.com/playlist.m3u" inputmode="url" autocomplete="off"></div>
<button class="go" type="submit">أرسل للشاشة</button></form>
<script>{const x=document.getElementById('tx'),m=document.getElementById('tm'),fx=document.getElementById('fx'),fm=document.getElementById('fm');
function s(a){x.classList.toggle('on',a);m.classList.toggle('on',!a);fx.classList.toggle('hide',!a);fm.classList.toggle('hide',a);
if(a)fm.querySelector('input').value='';else fx.querySelectorAll('input').forEach(i=>i.value='')}
x.onclick=()=>s(true);m.onclick=()=>s(false)}</script>""" else ""}
</div></body></html>"""

    companion object {
        /** The TV's address on the home network (Wi-Fi or cable). */
        fun lanAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
