package com.iptv.tv

import android.content.Context
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Shared HTTP client. With "secure DNS" on, host names are looked up over HTTPS
 * (Cloudflare, then Google) so ISP DNS blocking does not stop the playlist or streams;
 * the system DNS is used as a last resort.
 */
object Net {
    @Volatile private var cached: Pair<Boolean, OkHttpClient>? = null

    fun secureDns(ctx: Context) =
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("doh", true)

    fun client(ctx: Context): OkHttpClient {
        val doh = secureDns(ctx)
        cached?.let { if (it.first == doh) return it.second }
        val base = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val c = if (!doh) base else {
            val cloudflare = DnsOverHttps.Builder().client(base)
                .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                .bootstrapDnsHosts(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("1.0.0.1"))
                .build()
            val google = DnsOverHttps.Builder().client(base)
                .url("https://dns.google/dns-query".toHttpUrl())
                .bootstrapDnsHosts(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("8.8.4.4"))
                .build()
            base.newBuilder().dns(Chain(listOf(cloudflare, google, Dns.SYSTEM))).build()
        }
        cached = doh to c
        return c
    }

    private class Chain(private val list: List<Dns>) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            var last: Exception? = null
            for (d in list) {
                try {
                    val r = d.lookup(hostname)
                    if (r.isNotEmpty()) return r
                } catch (e: Exception) { last = e }
            }
            throw (last as? UnknownHostException) ?: UnknownHostException("تعذّر العثور على عنوان $hostname")
        }
    }
}
