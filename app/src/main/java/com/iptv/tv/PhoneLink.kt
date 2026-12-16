package com.iptv.tv

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * A tiny web page served by the TV on the home network while the setup screen is open.
 * The QR code holds its address and a one-time key; the phone fills the form and the TV receives it.
 * Requests without the key are refused, and the server stops when the screen closes.
 */
class PhoneLink(private val onReceive: (Map<String, String>) -> Unit) {
    val key: String = ByteArray(9).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }
    private var server: ServerSocket? = null
    var port = 0
        private set

    /** Starts listening; returns the address to put in the QR code, or null when the TV has no network. */
    fun start(): String? {
        val ip = lanAddress()
        // a fixed port keeps the address short; any free port if it is taken
        val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(8765)) } }
            .getOrElse { ServerSocket().apply { bind(InetSocketAddress(0)) } }
        server = s
        port = s.localPort
        thread(isDaemon = true, name = "phone-link") {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(c) }; runCatching { c.close() } }
            }
        }
        return ip?.let { "http://$it:$port/?k=$key" }
    }

    fun stop() { runCatching { server?.close() } }

    private fun handle(c: Socket) {
        c.soTimeout = 10_000
        val inp = BufferedInputStream(c.getInputStream())
        val head = readHead(inp) ?: return
        val lines = head.split("\r\n")
        val (method, target) = lines[0].split(" ").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
        val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        val query = parseForm(target.substringAfter('?', ""))
        if (query["k"] != key) return reply(c, 403, page("الرابط غير صالح", "امسح رمز QR الظاهر على الشاشة من جديد.", form = false))

        when (method) {
            "GET" -> reply(c, 200, page("ربط شاشة OR", "اكتب بيانات اشتراكك هنا وتوصل للشاشة مباشرة.", form = true))
            "POST" -> {
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len <= 0 || len > 8192) return reply(c, 413, page("خطأ", "البيانات غير صالحة.", form = false))
                val body = ByteArray(len)
                var read = 0
                while (read < len) { val n = inp.read(body, read, len - read); if (n < 0) break; read += n }
                val data = parseForm(String(body, 0, read, Charsets.UTF_8))
                val ok = data["m3u"].orEmpty().isNotBlank() || (data["server"].orEmpty().isNotBlank() && data["user"].orEmpty().isNotBlank())
                if (!ok) return reply(c, 400, page("البيانات ناقصة", "اكتب رابط M3U، أو السيرفر واسم المستخدم.", form = true))
                onReceive(data)
                reply(c, 200, page("تم ✓", "وصلت البيانات للشاشة. ارجع للتلفزيون واستمتع.", form = false, done = true))
            }
            else -> reply(c, 405, "")
        }
    }

    private fun readHead(inp: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        var last4 = 0
        while (buf.size() < 16_384) {
            val b = inp.read(); if (b < 0) return null
            buf.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) return buf.toString("UTF-8")
        }
        return null
    }

    private fun parseForm(s: String): Map<String, String> = s.split('&').filter { it.contains('=') }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8").trim()
    }

    private fun reply(c: Socket, code: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val status = mapOf(200 to "OK", 400 to "Bad Request", 403 to "Forbidden", 405 to "Method Not Allowed", 413 to "Too Large")[code] ?: "OK"
        c.getOutputStream().apply {
            write(("HTTP/1.1 $code $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
            write(bytes); flush()
        }
    }

    private fun page(title: String, sub: String, form: Boolean, done: Boolean = false): String = """<!DOCTYPE html>
<html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>OR</title><style>
*{box-sizing:border-box}body{margin:0;min-height:100vh;background:radial-gradient(120% 60% at 50% 0,#2a2110,#0a0a0d 70%);color:#f5f2ea;
font:16px/1.5 system-ui,-apple-system,"Segoe UI",Tahoma,sans-serif;padding:28px 18px 40px}
.w{max-width:460px;margin:0 auto}.logo{font:800 44px/1 system-ui;letter-spacing:2px;background:linear-gradient(135deg,#fff1c9,#e9b949 55%,#a97a22);
-webkit-background-clip:text;background-clip:text;color:transparent;text-align:center}
h1{font-size:24px;margin:14px 0 4px;text-align:center}p{color:#9c98a3;text-align:center;margin:0 0 22px}
.tabs{display:flex;gap:8px;margin-bottom:14px}.tabs button{flex:1;min-height:46px;border-radius:23px;border:1px solid #3a3a46;background:#1d1d26;color:#f5f2ea;font:inherit;font-weight:700}
.tabs button.on{background:linear-gradient(90deg,#ffe3a1,#e9b949,#c08e2e);color:#14110a;border:0}
label{display:block;color:#9c98a3;font-size:14px;margin:14px 2px 6px}
input{width:100%;min-height:50px;border-radius:14px;border:1px solid #2b2b36;background:#15151b;color:#f5f2ea;font-size:16px;padding:0 14px;direction:ltr;text-align:left}
input:focus{outline:2px solid #e9b949;border-color:#e9b949}
.go{width:100%;min-height:54px;margin-top:24px;border:0;border-radius:27px;background:linear-gradient(90deg,#ffe3a1,#e9b949,#c08e2e);color:#14110a;font:800 18px system-ui}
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
