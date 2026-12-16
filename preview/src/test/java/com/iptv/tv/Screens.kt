package com.iptv.tv

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.android.resources.ScreenOrientation
import org.junit.Rule
import org.junit.Test

/** Renders the OR screens at 1080p TV size, in Arabic (right to left), with sample content. */
class Screens {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenHeight = 1080, screenWidth = 1920, xdpi = 320, ydpi = 320,
            orientation = ScreenOrientation.LANDSCAPE, density = Density.XHIGH, locale = "ar",
            layoutDirection = com.android.resources.LayoutDirection.RTL,
            softButtons = false,
        ),
        theme = "AppTheme",
        maxPercentDifference = 1.0,
    )

    private val palette = listOf(0xFF7A2E1E, 0xFF1E4A7A, 0xFF5B3A7A, 0xFF2E6B4A, 0xFF8A6A1E, 0xFF3A3A5A, 0xFF7A1E4A, 0xFF1E6A6A)
    private fun fakePoster(i: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(palette[i % palette.size].toInt(), 0xFF101014.toInt())).apply { cornerRadius = 20f }
    private val titles = listOf("رحلة الصحراء", "ليل المدينة", "البيت الكبير", "الطريق الطويل", "نجوم الحي", "آخر الأسرار",
        "صيف بلا نهاية", "الجزيرة", "حكاية بحر", "الوعد", "المهمة", "ظل القمر")

    private fun <T : View> View.f(id: Int) = findViewById<T>(id)

    @Test fun home() {
        val v = paparazzi.inflate<View>(R.layout.activity_home)
        v.f<TextView>(R.id.account).text = "● فعّال · 1/2 أجهزة\nحتى 16/01/2027"
        v.f<TextView>(R.id.clock).text = "21:40"
        v.f<TextView>(R.id.date).text = "الأربعاء 16 ديسمبر"
        v.f<TextView>(R.id.tileContSub).text = "3 بانتظارك"
        v.f<TextView>(R.id.update).text = "تحديث 3.4"
        v.f<View>(R.id.tileLive).apply { isFocusableInTouchMode = true; requestFocus() }
        paparazzi.snapshot(v, "home_live_focused")
        v.f<View>(R.id.tileMovies).apply { isFocusableInTouchMode = true; requestFocus(); scaleX = 1.04f; scaleY = 1.04f }
        paparazzi.snapshot(v, "home_movies_focused")
    }

    @Test fun setup() {
        val v = paparazzi.inflate<View>(R.layout.activity_setup)
        val url = "http://192.168.1.24:8765/?k=3f9a1c07be52d4e86a"
        val size = 400
        val m = com.google.zxing.qrcode.QRCodeWriter().encode(url, com.google.zxing.BarcodeFormat.QR_CODE, size, size,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF0A0A0D.toInt() else 0xFFFFFFFF.toInt() }
        v.f<ImageView>(R.id.qr).setImageBitmap(android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.ARGB_8888))
        v.f<TextView>(R.id.qrUrl).text = "http://192.168.1.24:8765"
        paparazzi.snapshot(v)
    }

    @Test fun splash() {
        val v = paparazzi.inflate<View>(R.layout.activity_splash)
        listOf(R.id.logo, R.id.tag, R.id.ring, R.id.beam1, R.id.beam2).forEach { v.f<View>(it).alpha = 1f }
        v.f<View>(R.id.bar).scaleX = 0.65f
        paparazzi.snapshot(v)
    }

    class VH(v: View) : RecyclerView.ViewHolder(v)

    @Test fun catalog() {
        val v = paparazzi.inflate<View>(R.layout.activity_catalog)
        v.f<TextView>(R.id.heading).text = "المسلسلات"
        v.f<ImageView>(R.id.topIcon).setImageResource(R.drawable.ic_series)
        v.f<TextView>(R.id.clock).text = "21:40"
        v.f<TextView>(R.id.catsTitle).text = "أقسام المسلسلات"
        v.f<TextView>(R.id.search).hint = "ابحث عن أي مسلسل…"
        v.f<TextView>(R.id.fType).text = "SERIES"
        v.f<TextView>(R.id.fCat).text = "مسلسلات عربية"
        v.f<TextView>(R.id.fTitle).text = "البيت الكبير (2023)"
        v.f<TextView>(R.id.fMeta).text = "2023  ·  دراما / عائلي  ·  ★ 8.2"
        v.f<TextView>(R.id.fPlot).text = "عائلة كبيرة تجتمع بعد غياب طويل في بيت الجد، وتنكشف أسرار قديمة تغيّر حياة الجميع في موسم مليء بالمفاجآت."
        v.f<ImageView>(R.id.fImg).setImageDrawable(fakePoster(2))
        val cats = listOf("الكل (2,431)", "✦ أُضيف حديثاً", "★ المفضلة", "مسلسلات عربية", "مسلسلات خليجية", "مسلسلات تركية",
            "رمضان 2026", "مسلسلات أجنبية", "كرتون", "وثائقي")
        v.f<RecyclerView>(R.id.cats).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = object : RecyclerView.Adapter<VH>() {
                override fun getItemCount() = cats.size
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_row, p, false))
                override fun onBindViewHolder(h: VH, i: Int) {
                    h.itemView.f<View>(R.id.num).visibility = View.GONE
                    h.itemView.f<View>(R.id.logo).visibility = View.GONE
                    h.itemView.f<TextView>(R.id.name).text = cats[i]
                    h.itemView.isSelected = i == 3
                }
            }
        }
        v.f<RecyclerView>(R.id.grid).apply {
            layoutManager = GridLayoutManager(context, 5)
            adapter = object : RecyclerView.Adapter<VH>() {
                override fun getItemCount() = 12
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false))
                override fun onBindViewHolder(h: VH, i: Int) {
                    h.itemView.f<ImageView>(R.id.img).setImageDrawable(fakePoster(i))
                    h.itemView.f<TextView>(R.id.name).text = titles[i]
                    h.itemView.f<TextView>(R.id.year).text = "${2015 + i % 10}"
                    h.itemView.f<TextView>(R.id.type).text = "مسلسل"
                    h.itemView.f<TextView>(R.id.badge).apply { visibility = View.VISIBLE; text = "★ ${6 + i % 4}.${i % 10}" }
                    if (i == 1) { h.itemView.isFocusableInTouchMode = true; h.itemView.requestFocus(); h.itemView.scaleX = 1.07f; h.itemView.scaleY = 1.07f }
                }
            }
        }
        v.f<View>(R.id.msg).visibility = View.GONE
        paparazzi.snapshot(v)
    }

    @Test fun worthWatching() {
        val v = paparazzi.inflate<View>(R.layout.activity_catalog)
        v.f<TextView>(R.id.heading).text = "الأفلام"
        v.f<ImageView>(R.id.topIcon).setImageResource(R.drawable.ic_movie)
        v.f<TextView>(R.id.clock).text = "21:40"
        v.f<TextView>(R.id.catsTitle).text = "أقسام الأفلام"
        v.f<TextView>(R.id.search).hint = "ابحث عن أي فيلم…"
        v.f<TextView>(R.id.fType).text = "MOVIE"
        v.f<TextView>(R.id.fCat).text = "أفلام أجنبية"
        v.f<TextView>(R.id.fTitle).text = "ليل المدينة (2024)"
        v.f<TextView>(R.id.fMeta).text = "2024  ·  أكشن / جريمة / إثارة  ·  IMDb 8.6 (1.4M تقييم)"
        v.f<TextView>(R.id.fPlot).text = "محقق يلاحق عصابة في ليلة واحدة عبر شوارع مدينة لا تنام، وكل دقيقة تقرّبه من الحقيقة وتبعده عن عائلته."
        v.f<ImageView>(R.id.fImg).setImageDrawable(fakePoster(2))
        val cats = listOf("الكل (8,940)", "✦ أُضيف حديثاً", "★ المفضلة", "🏆 تستاهل المشاهدة", "الأقوى · أكشن", "الأقوى · دراما",
            "الأقوى · كوميديا", "الأقوى · إثارة", "الأقوى · جريمة", "الأقوى · رعب", "الأقوى · خيال علمي", "أفلام أجنبية")
        v.f<RecyclerView>(R.id.cats).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = object : RecyclerView.Adapter<VH>() {
                override fun getItemCount() = cats.size
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_row, p, false))
                override fun onBindViewHolder(h: VH, i: Int) {
                    h.itemView.f<View>(R.id.num).visibility = View.GONE
                    h.itemView.f<View>(R.id.logo).visibility = View.GONE
                    h.itemView.f<TextView>(R.id.name).text = cats[i]
                    h.itemView.isSelected = i == 4
                }
            }
        }
        v.f<RecyclerView>(R.id.grid).apply {
            layoutManager = GridLayoutManager(context, 5)
            adapter = object : RecyclerView.Adapter<VH>() {
                override fun getItemCount() = 12
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false))
                override fun onBindViewHolder(h: VH, i: Int) {
                    h.itemView.f<ImageView>(R.id.img).setImageDrawable(fakePoster(i))
                    h.itemView.f<TextView>(R.id.name).text = titles[i]
                    h.itemView.f<TextView>(R.id.year).text = "${2015 + i % 10}"
                    h.itemView.f<TextView>(R.id.type).text = "فيلم"
                    h.itemView.f<TextView>(R.id.badge).apply { visibility = View.VISIBLE; text = "IMDb ${"%.1f".format(8.9 - i * 0.07)}" }
                    if (i == 1) { h.itemView.isFocusableInTouchMode = true; h.itemView.requestFocus(); h.itemView.scaleX = 1.07f; h.itemView.scaleY = 1.07f }
                }
            }
        }
        v.f<View>(R.id.msg).visibility = View.GONE
        paparazzi.snapshot(v)
    }

    @Test fun detail() {
        val v = paparazzi.inflate<View>(R.layout.activity_detail)
        v.f<ImageView>(R.id.poster).setImageDrawable(fakePoster(2))
        v.f<TextView>(R.id.title).text = "البيت الكبير"
        v.f<TextView>(R.id.meta).text = "2023  ·  دراما / عائلي  ·  45 دقيقة  ·  ★ 8.2"
        v.f<TextView>(R.id.plot).text = "عائلة كبيرة تجتمع بعد غياب طويل في بيت الجد، وتنكشف أسرار قديمة تغيّر حياة الجميع."
        v.f<TextView>(R.id.people).text = "إخراج: سامي علي\nبطولة: نور، خالد، ريم"
        v.f<TextView>(R.id.resume).apply { visibility = View.VISIBLE; text = "متابعة م1 ح4" }
        v.f<TextView>(R.id.play).text = "الحلقة الأولى"
        v.f<TextView>(R.id.fav).text = "في المفضلة ✓"
        v.f<View>(R.id.resume).apply { isFocusableInTouchMode = true; requestFocus() }
        v.f<RecyclerView>(R.id.episodes).apply {
            visibility = View.VISIBLE
            layoutManager = LinearLayoutManager(context)
            adapter = object : RecyclerView.Adapter<VH>() {
                override fun getItemCount() = 5
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_episode, p, false))
                override fun onBindViewHolder(h: VH, i: Int) {
                    h.itemView.f<ImageView>(R.id.img).setImageDrawable(fakePoster(i + 3))
                    h.itemView.f<TextView>(R.id.name).text = "الحلقة ${i + 1}"
                    h.itemView.f<TextView>(R.id.sub).text = "00:45:00 — حدث غير متوقع يقلب موازين العائلة."
                    h.itemView.f<android.widget.ProgressBar>(R.id.prog).apply { visibility = if (i < 4) View.VISIBLE else View.GONE; progress = if (i < 3) 1000 else 400 }
                }
            }
        }
        paparazzi.snapshot(v)
    }

    @Test fun live() {
        val v = paparazzi.inflate<View>(R.layout.activity_main)
        v.f<View>(R.id.player).setBackgroundColor(0xFF20242A.toInt())
        v.f<TextView>(R.id.title).text = "أخبار — 24"
        v.f<TextView>(R.id.epgPanel).apply { visibility = View.VISIBLE; text = "الآن  21:00–22:00  النشرة المسائية\nالتالي  22:00–23:00  حوار مفتوح" }
        val groups = listOf("كل القنوات", "★ المفضلة", "أخبار", "رياضة", "أفلام", "أطفال", "وثائقي")
        v.f<RecyclerView>(R.id.groups).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = object : RecyclerView.Adapter<VH>() {
                override fun getItemCount() = groups.size
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_row, p, false))
                override fun onBindViewHolder(h: VH, i: Int) {
                    h.itemView.f<View>(R.id.num).visibility = View.GONE; h.itemView.f<View>(R.id.logo).visibility = View.GONE
                    h.itemView.f<TextView>(R.id.name).text = groups[i]; h.itemView.f<TextView>(R.id.extra).text = "${(i + 2) * 7}"
                    h.itemView.isSelected = i == 2
                }
            }
        }
        val chans = listOf("الإخبارية HD", "أخبار 24", "العالم اليوم", "قناة الحدث", "نشرة مباشرة", "الاقتصادية", "الطقس")
        v.f<RecyclerView>(R.id.channels).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = object : RecyclerView.Adapter<VH>() {
                override fun getItemCount() = chans.size
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_row, p, false))
                override fun onBindViewHolder(h: VH, i: Int) {
                    h.itemView.f<TextView>(R.id.num).text = "${i + 1}"
                    h.itemView.f<ImageView>(R.id.logo).setImageDrawable(fakePoster(i))
                    h.itemView.f<TextView>(R.id.name).text = chans[i]
                    h.itemView.f<TextView>(R.id.extra).text = if (i == 0) "★" else ""
                    if (i == 1) { h.itemView.isFocusableInTouchMode = true; h.itemView.requestFocus() }
                }
            }
        }
        paparazzi.snapshot(v)
    }

    private fun qr(url: String): android.graphics.Bitmap {
        val size = 400
        val m = com.google.zxing.qrcode.QRCodeWriter().encode(url, com.google.zxing.BarcodeFormat.QR_CODE, size, size,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF0A0A0D.toInt() else 0xFFFFFFFF.toInt() }
        return android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.ARGB_8888)
    }

    private fun bar(v: View, title: String, icon: Int) {
        v.f<TextView>(R.id.heading).text = title
        v.f<ImageView>(R.id.topIcon).setImageResource(icon)
        v.f<TextView>(R.id.clock).text = "21:40"
    }

    @Test fun tonight() {
        val v = paparazzi.inflate<View>(R.layout.activity_tonight)
        bar(v, "وش أشوف الليلة؟", R.drawable.ic_spark)
        v.f<View>(R.id.card).visibility = View.VISIBLE
        v.f<ImageView>(R.id.poster).setImageDrawable(fakePoster(1))
        v.f<ImageView>(R.id.backdrop).setImageDrawable(fakePoster(1))
        v.f<TextView>(R.id.title).text = "ليل المدينة"
        v.f<TextView>(R.id.reason).text = "لأنك تحب «أكشن»"
        v.f<TextView>(R.id.meta).text = "فيلم  ·  2024  ·  ★ 7.8  ·  أفلام أكشن"
        v.f<TextView>(R.id.plot).text = "محقق يلاحق عصابة في ليلة واحدة عبر شوارع مدينة لا تنام، وكل دقيقة تقرّبه من الحقيقة وتبعده عن عائلته."
        v.f<View>(R.id.kMovies).alpha = 0.55f; v.f<View>(R.id.kSeries).alpha = 0.55f
        v.f<View>(R.id.play).apply { isFocusableInTouchMode = true; requestFocus() }
        paparazzi.snapshot(v)
    }

    @Test fun remote() {
        val v = paparazzi.inflate<View>(R.layout.activity_remote)
        bar(v, "ريموت الجوال", R.drawable.ic_phone)
        v.f<ImageView>(R.id.qr).setImageBitmap(qr("http://192.168.1.24:8766/r?k=3f9a1c07be52d4e86a"))
        v.f<TextView>(R.id.qrUrl).text = "http://192.168.1.24:8766"
        paparazzi.snapshot(v)
    }

    @Test fun quality() {
        val v = paparazzi.inflate<View>(R.layout.activity_main)
        v.f<View>(R.id.player).setBackgroundColor(0xFF20242A.toInt())
        v.f<View>(R.id.overlay).visibility = View.GONE
        v.f<View>(R.id.info).visibility = View.VISIBLE
        v.f<TextView>(R.id.infoName).text = "2  أخبار 24"
        v.f<TextView>(R.id.infoGroup).text = "أخبار"
        v.f<TextView>(R.id.infoQuality).text = android.text.SpannableString("●  \u20661080p · 50fps\u2069  ·  \u20664.6 Mbps\u2069  ·  الأساسي").apply {
            setSpan(android.text.style.ForegroundColorSpan(0xFFE9B949.toInt()), 0, 1, 0) }
        val q = v.f<View>(R.id.qPanel)
        q.visibility = View.VISIBLE
        q.f<View>(R.id.qDot).background.setTint(0xFFE9B949.toInt())
        q.f<TextView>(R.id.qState).text = "تقطيع بسيط"
        q.f<TextView>(R.id.qBody).text = "الصورة:  \u20661080p · 50fps\u2069\nسرعة الاستلام:  \u20664.6 Mbps\u2069\nالمخزّن مسبقاً:  6 ث\nالتقطيع:  2 بآخر دقيقة\nالسيرفر:  الأساسي"
        q.f<TextView>(R.id.qVerdict).text = "⚠ المشكلة من السيرفر: الإنترنت عندك \u206685 Mbps\u2069 والسيرفر يرد خلال \u20661900 ms\u2069 — بننقلك للسيرفر الاحتياطي تلقائياً"
        paparazzi.snapshot(v)
    }

    private fun settingsView(now: String): View {
        val v = paparazzi.inflate<View>(R.layout.activity_settings)
        bar(v, "الإعدادات", R.drawable.ic_tune)
        v.f<TextView>(R.id.chUpdated).text = "آخر تحديث للقنوات: اليوم \u206621:12\u2069"
        v.f<TextView>(R.id.chCount).text = "3,418 قناة"
        v.f<TextView>(R.id.vodUpdated).text = "الأفلام والمسلسلات: اليوم \u206621:12\u2069 · 18,204 فيلم · 4,310 مسلسل"
        v.f<TextView>(R.id.refreshStatus).text = "✓ تم التحديث — 3,418 قناة"
        v.f<TextView>(R.id.accountLine).text = "السيرفر الأساسي: \u2066otv2026.cc\u2069"
        v.f<TextView>(R.id.versionLine).text = "إصدار OR: 3.6"
        val grid = v.f<android.widget.GridLayout>(R.id.themes)
        val d = v.resources.displayMetrics.density
        listOf("gold" to "ذهبي" to 0xFFE9B949, "blue" to "أزرق" to 0xFF4DA3FF, "emerald" to "زمردي" to 0xFF2ECC8F,
            "rose" to "وردي" to 0xFFFF6B9A, "violet" to "بنفسجي" to 0xFFA98BFF, "silver" to "فضي" to 0xFFC9CED6).forEach { (kn, c) ->
            val (k, n) = kn
            val b = android.widget.Button(v.context, null, 0, R.style.Chip)
            b.text = if (k == now) "$n ✓" else n
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(c.toInt()); setSize((18 * d).toInt(), (18 * d).toInt())
                if (k == now) setStroke((2 * d).toInt(), 0xFFF5F2EA.toInt())
            }, null, null, null)
            b.compoundDrawableTintList = null
            b.gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            b.setPaddingRelative((12 * d).toInt(), 0, (8 * d).toInt(), 0)
            b.textSize = 14f; b.compoundDrawablePadding = (7 * d).toInt()
            b.layoutParams = android.widget.GridLayout.LayoutParams().apply { width = (100 * d).toInt(); setMargins(0, (5 * d).toInt(), (8 * d).toInt(), (5 * d).toInt()) }
            b.tag = k
            grid.addView(b)
        }
        return v
    }

    @Test fun settings() {
        val v = settingsView("gold")
        v.f<View>(R.id.refresh).apply { isFocusableInTouchMode = true; requestFocus() }
        paparazzi.snapshot(v, "settings")
    }

    @Test fun themes() {
        for ((theme, key) in listOf("AppTheme.Blue" to "blue", "AppTheme.Emerald" to "emerald", "AppTheme.Rose" to "rose",
                "AppTheme.Violet" to "violet", "AppTheme.Silver" to "silver")) {
            paparazzi.unsafeUpdateConfig(theme = theme)
            homeIn(key)
            val s = settingsView(key)
            s.f<android.widget.GridLayout>(R.id.themes).findViewWithTag<View>(key).apply { isFocusableInTouchMode = true; requestFocus() }
            paparazzi.snapshot(s, "settings_$key")
        }
    }

    private fun homeIn(key: String) {
        val h = paparazzi.inflate<View>(R.layout.activity_home)
        h.f<TextView>(R.id.account).text = "● فعّال · 1/2 أجهزة\nحتى 16/01/2027"
        h.f<TextView>(R.id.clock).text = "21:40"
        h.f<TextView>(R.id.date).text = "الأربعاء 16 ديسمبر"
        h.f<TextView>(R.id.tileContSub).text = "3 بانتظارك"
        h.f<TextView>(R.id.update).text = "تحديث 3.6"
        h.f<View>(R.id.tileLive).apply { isFocusableInTouchMode = true; requestFocus() }
        paparazzi.snapshot(h, "home_$key")
    }

    @Test fun nextEpisode() {
        val v = paparazzi.inflate<View>(R.layout.activity_player)
        v.f<View>(R.id.player).setBackgroundColor(0xFF1C2026.toInt())
        v.f<View>(R.id.nextCard).visibility = View.VISIBLE
        v.f<TextView>(R.id.nextTitle).text = "م1 ح5 · العودة"
        v.f<TextView>(R.id.nextCount).text = "تبدأ بعد 7 ث"
        v.f<android.widget.ProgressBar>(R.id.nextBar).progress = 300
        v.f<View>(R.id.nextNow).apply { isFocusableInTouchMode = true; requestFocus() }
        paparazzi.snapshot(v, "next_episode")
        v.f<View>(R.id.nextCard).visibility = View.GONE
        v.f<View>(R.id.skipIntro).visibility = View.VISIBLE
        paparazzi.snapshot(v, "skip_intro")
    }
}
