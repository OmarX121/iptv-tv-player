package com.iptv.tv

import android.app.Activity
import android.content.Context
import android.util.TypedValue

/** The colour themes of OR (made by tools/themes.py); the choice is kept in a pref. */
object Themes {
    class Theme(val key: String, val name: String, val color: Int, val app: Int, val splash: Int)

    val list = listOf(
        Theme("gold", "ذهبي", 0xFFE9B949.toInt(), R.style.AppTheme, R.style.SplashTheme),
        Theme("blue", "أزرق", 0xFF4DA3FF.toInt(), R.style.AppTheme_Blue, R.style.SplashTheme_Blue),
        Theme("emerald", "زمردي", 0xFF2ECC8F.toInt(), R.style.AppTheme_Emerald, R.style.SplashTheme_Emerald),
        Theme("rose", "وردي", 0xFFFF6B9A.toInt(), R.style.AppTheme_Rose, R.style.SplashTheme_Rose),
        Theme("violet", "بنفسجي", 0xFFA98BFF.toInt(), R.style.AppTheme_Violet, R.style.SplashTheme_Violet),
        Theme("silver", "فضي", 0xFFC9CED6.toInt(), R.style.AppTheme_Silver, R.style.SplashTheme_Silver),
    )

    private val applied = java.util.WeakHashMap<Activity, String>()

    fun current(ctx: Context): Theme {
        val k = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("theme", null)
        return list.firstOrNull { it.key == k } ?: list[0]
    }

    fun set(ctx: Context, key: String) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("theme", key).apply()
    }

    /** Called before the activity builds its views. */
    fun apply(a: Activity) {
        val t = current(a)
        a.setTheme(if (a is SplashActivity) t.splash else t.app)
        applied[a] = t.key
    }

    /** Activities left in the back stack under another theme are rebuilt when they come back. */
    fun refresh(a: Activity) {
        val k = applied[a] ?: return
        if (k != current(a).key) a.recreate()
    }

    fun color(ctx: Context, attr: Int): Int {
        val v = TypedValue()
        ctx.theme.resolveAttribute(attr, v, true)
        return v.data
    }
}
