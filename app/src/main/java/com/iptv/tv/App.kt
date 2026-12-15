package com.iptv.tv

import android.app.Application
import android.content.Context
import java.io.File

/** Saves the reason of a crash so the next launch can show it on screen. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val root = generateSequence(e) { it.cause }.last()
                val at = root.stackTrace.firstOrNull { it.className.startsWith("com.iptv") } ?: root.stackTrace.firstOrNull()
                File(filesDir, "crash.txt").writeText("${root.javaClass.simpleName}: ${root.message.orEmpty().take(200)}\n@ $at")
            }
            prev?.uncaughtException(t, e)
        }
    }

    companion object {
        fun lastCrash(ctx: Context): String? {
            val f = File(ctx.filesDir, "crash.txt")
            if (!f.exists()) return null
            return f.readText().also { f.delete() }
        }
    }
}
