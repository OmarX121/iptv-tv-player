package com.iptv.tv

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import kotlin.concurrent.thread

/** The few HTTP pieces the phone pages need: one request per connection, small bodies, no keep-alive. */
internal object MiniHttp {
    const val MAX_BODY = 8192

    class Request(val method: String, val path: String, val query: Map<String, String>,
                  val form: Map<String, String>, val tooLarge: Boolean)

    /** Listens on [port] (any free port if it is taken) and answers each connection on its own thread. */
    fun serve(port: Int, name: String, handle: (Socket, Request) -> Unit): ServerSocket {
        val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } }
            .getOrElse { ServerSocket().apply { bind(InetSocketAddress(0)) } }
        thread(isDaemon = true, name = name) {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        c.soTimeout = 10_000
                        read(c)?.let { handle(c, it) }
                    }
                    runCatching { c.close() }
                }
            }
        }
        return s
    }

    private fun read(c: Socket): Request? {
        val inp = BufferedInputStream(c.getInputStream())
        val head = readHead(inp) ?: return null
        val lines = head.split("\r\n")
        val first = lines[0].split(" ")
        val method = first.getOrNull(0) ?: ""
        val target = first.getOrNull(1) ?: "/"
        val headers = lines.drop(1).mapNotNull { l ->
            l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() }
        }.toMap()
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len > MAX_BODY) return Request(method, target.substringBefore('?'), form(target.substringAfter('?', "")), emptyMap(), true)
        val body = ByteArray(len.coerceAtLeast(0))
        var n = 0
        while (n < body.size) { val r = inp.read(body, n, body.size - n); if (r < 0) break; n += r }
        return Request(method, target.substringBefore('?'), form(target.substringAfter('?', "")),
            form(String(body, 0, n, Charsets.UTF_8)), false)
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

    fun form(s: String): Map<String, String> = s.split('&').filter { it.contains('=') }.associate {
        runCatching {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8").trim()
        }.getOrDefault("" to "")
    }

    fun reply(c: Socket, code: Int, body: String, type: String = "text/html") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val status = mapOf(200 to "OK", 204 to "No Content", 400 to "Bad Request", 403 to "Forbidden",
            404 to "Not Found", 405 to "Method Not Allowed", 413 to "Too Large")[code] ?: "OK"
        c.getOutputStream().apply {
            write(("HTTP/1.1 $code $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
            write(bytes); flush()
        }
    }

    fun newKey(): String = ByteArray(9).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Shared look of the phone pages: OR black and gold. */
    const val CSS = """*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
body{margin:0;min-height:100vh;background:radial-gradient(120% 60% at 50% 0,#2a2110,#0a0a0d 70%);color:#f5f2ea;
font:16px/1.5 system-ui,-apple-system,"Segoe UI",Tahoma,sans-serif;padding:24px 18px 40px}
.w{max-width:460px;margin:0 auto}.logo{font:800 44px/1 system-ui;letter-spacing:2px;background:linear-gradient(135deg,#fff1c9,#e9b949 55%,#a97a22);
-webkit-background-clip:text;background-clip:text;color:transparent;text-align:center}
h1{font-size:24px;margin:14px 0 4px;text-align:center}p{color:#9c98a3;text-align:center;margin:0 0 22px}
input{width:100%;min-height:50px;border-radius:14px;border:1px solid #2b2b36;background:#15151b;color:#f5f2ea;font-size:16px;padding:0 14px}
input:focus{outline:2px solid #e9b949;border-color:#e9b949}
.go{width:100%;min-height:54px;margin-top:24px;border:0;border-radius:27px;background:linear-gradient(90deg,#ffe3a1,#e9b949,#c08e2e);color:#14110a;font:800 18px system-ui}"""
}
