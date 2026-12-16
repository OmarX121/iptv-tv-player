package com.iptv.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * Checks the repo's "updates" branch for a newer build and installs it.
 * That branch holds update.json ({"versionCode":N,"versionName":"x","notes":"..."}) and IPTV-TV.apk.
 */
object Updater {
    private const val BASE = "https://raw.githubusercontent.com/OmarX121/iptv-tv-player/updates/"
    /** GitHub's API serves a new file at once; the plain address can lag by a few minutes. */
    private const val API = "https://api.github.com/repos/OmarX121/iptv-tv-player/contents/"

    /** A file from the updates branch: fresh from the API, or the plain address if the API refuses (hourly limit). */
    fun open(ctx: android.content.Context, name: String): okhttp3.Response {
        val c = Net.client(ctx)
        runCatching {
            val r = c.newCall(Request.Builder().url("$API$name?ref=updates")
                .header("Accept", "application/vnd.github.raw").build()).execute()
            if (r.isSuccessful) return r
            r.close()
        }
        return c.newCall(Request.Builder().url(BASE + name).build()).execute()
    }

    fun check(a: Activity, manual: Boolean = false) {
        if (manual) Toast.makeText(a, "جارٍ البحث عن تحديث…", Toast.LENGTH_SHORT).show()
        thread {
            val info = runCatching {
                open(a, "update.json").use { r ->
                    if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                    JSONObject(r.body!!.string())
                }
            }
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                info.onFailure {
                    if (manual) Toast.makeText(a, "تعذّر البحث عن تحديث: ${it.message}", Toast.LENGTH_LONG).show()
                }.onSuccess { j ->
                    val code = j.optInt("versionCode")
                    if (code > BuildConfig.VERSION_CODE) offer(a, j.optString("versionName"), j.optString("notes"))
                    else if (manual) Toast.makeText(a, "أنت على آخر إصدار (${BuildConfig.VERSION_NAME})", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun offer(a: Activity, name: String, notes: String) {
        AlertDialog.Builder(a)
            .setTitle("يوجد تحديث جديد ($name)")
            .setMessage(notes.ifBlank { "إصدار جديد من مشغل IPTV متوفر." })
            .setPositiveButton("تحديث الآن") { _, _ -> download(a) }
            .setNegativeButton("لاحقاً", null)
            .show()
            .getButton(AlertDialog.BUTTON_POSITIVE).requestFocus()
    }

    private fun download(a: Activity) {
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(a, "اسمح للتطبيق بتثبيت التحديثات ثم اضغط تحديث مرة ثانية", Toast.LENGTH_LONG).show()
            try {
                a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
            } catch (e: ActivityNotFoundException) {
                try { a.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Exception) {}
            }
            return
        }
        val dlg = AlertDialog.Builder(a).setTitle("جارٍ تحميل التحديث…").setMessage("0%").setCancelable(false).show()
        thread {
            val res = runCatching {
                val dir = File(a.cacheDir, "updates").apply { mkdirs() }
                val f = File(dir, "IPTV-TV.apk")
                open(a, "IPTV-TV.apk").use { r ->
                    if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                    val body = r.body!!
                    val total = body.contentLength()
                    body.byteStream().use { inp ->
                        f.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                val n = inp.read(buf); if (n < 0) break
                                out.write(buf, 0, n); done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                if (pct != lastPct) {
                                    lastPct = pct
                                    a.runOnUiThread { dlg.setMessage(if (pct >= 0) "$pct%" else "${done / 1024} KB") }
                                }
                            }
                        }
                    }
                }
                f
            }
            a.runOnUiThread {
                dlg.dismiss()
                res.onFailure { Toast.makeText(a, "فشل تحميل التحديث: ${it.message}", Toast.LENGTH_LONG).show() }
                    .onSuccess { install(a, it) }
            }
        }
    }

    private fun install(a: Activity, f: File) {
        val uri = FileProvider.getUriForFile(a, a.packageName + ".files", f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { a.startActivity(i) } catch (e: Exception) {
            Toast.makeText(a, "تعذّر فتح المثبّت: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
