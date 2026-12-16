package com.iptv.tv

import android.content.Context
import android.provider.Settings
import java.security.MessageDigest

/**
 * The app opens only after the owner's code is entered once.
 * The code itself is never stored; only a salted SHA-256 of it lives in the build, so the
 * code cannot be read back from the APK. Once entered, activation is saved as a value bound
 * to this device, so it is not a plain on/off flag that can be flipped.
 */
object Activation {
    private const val SALT = "or.iptv.gate.v1$"
    // SHA-256(SALT + code) — the code is held by the owner, not in the source
    private const val HASH = "4a6c3541b1d7d435ce2359862ee9afa8107751382f594a2d7c8e61fc723fec86"

    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    @Suppress("HardwareIds")
    private fun device(ctx: Context): String =
        runCatching { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull().orEmpty()

    /** The value stored on a device once it is activated, tied to the device so it cannot be copied as a flag. */
    private fun token(ctx: Context) = sha(HASH + "|" + device(ctx) + "|" + SALT)

    fun isActive(ctx: Context): Boolean = prefs(ctx).getString("act", null) == token(ctx)

    /** True and remembered when the code is right; false otherwise. */
    fun activate(ctx: Context, code: String): Boolean {
        if (sha(SALT + code.trim()) != HASH) return false
        prefs(ctx).edit().putString("act", token(ctx)).apply()
        return true
    }
}
