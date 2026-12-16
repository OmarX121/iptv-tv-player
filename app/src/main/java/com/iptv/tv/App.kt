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
        // the phone remote listens only while OR is on screen
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            var started = 0
            override fun onActivityStarted(a: android.app.Activity) { if (started++ == 0) Remote.start(this@App) }
            override fun onActivityStopped(a: android.app.Activity) { if (--started == 0) Remote.stop() }
            override fun onActivityResumed(a: android.app.Activity) { Themes.refresh(a); Remote.resumed(a) }
            // runs inside super.onCreate, before any activity calls setContentView
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = Themes.apply(a)
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
    }

    companion object {
        fun lastCrash(ctx: Context): String? {
            val f = File(ctx.filesDir, "crash.txt")
            if (!f.exists()) return null
            return f.readText().also { f.delete() }
        }
    }
}
