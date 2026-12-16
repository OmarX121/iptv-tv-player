package com.iptv.tv

import kotlin.random.Random

/**
 * "What should I watch tonight?": learns what the viewer likes from what they watched and saved
 * (sections and genres), then picks something they have not seen, mixing in rating and freshness.
 * Everything stays on the TV.
 */
object Tonight {
    const val BOTH = 0; const val MOVIES = 1; const val SERIES = 2

    data class Pick(val item: Item, val series: Boolean, val reason: String)

    class Taste(val cats: Map<String, Double>, val genres: Map<String, Double>, val seen: Set<String>) {
        val empty get() = cats.isEmpty() && genres.isEmpty()
    }

    private fun key(series: Boolean, id: String) = (if (series) "s:" else "m:") + id
    /** Panels send seconds; accept milliseconds too. */
    private fun addedMs(i: Item) = if (i.added in 1 until 100_000_000_000L) i.added * 1000 else i.added
    private fun genres(i: Item) = i.genre.split(',', '/', '|', '،').map { it.trim() }.filter { it.length > 1 }

    fun taste(movies: List<Item>, series: List<Item>, watched: List<Watched>,
              favMovies: Set<String>, favSeries: Set<String>): Taste {
        val byKey = HashMap<String, Item>(movies.size + series.size)
        movies.forEach { byKey[key(false, it.id)] = it }
        series.forEach { byKey[key(true, it.id)] = it }
        val weights = HashMap<String, Double>()
        for (w in watched) {
            val k = when (w.kind) { "movie" -> key(false, w.itemId); "episode", "series" -> key(true, w.itemId); else -> continue }
            val done = w.dur > 0 && w.pos >= w.dur * 0.9
            weights[k] = (weights[k] ?: 0.0) + if (done) 3.0 else 2.0
        }
        favMovies.forEach { weights[key(false, it)] = (weights[key(false, it)] ?: 0.0) + 3.0 }
        favSeries.forEach { weights[key(true, it)] = (weights[key(true, it)] ?: 0.0) + 3.0 }

        val cats = HashMap<String, Double>()
        val gen = HashMap<String, Double>()
        for ((k, w) in weights) {
            val i = byKey[k] ?: continue
            if (i.category.isNotBlank()) { val c = k.take(2) + i.category; cats[c] = (cats[c] ?: 0.0) + w }
            genres(i).forEach { g -> val l = g.lowercase(); gen[l] = (gen[l] ?: 0.0) + w }
        }
        return Taste(cats, gen, weights.keys)
    }

    /**
     * One suggestion of [kind], never something in [taste].seen or [skip] (already suggested).
     * [catNames] maps "m:id"/"s:id" to section names for the reason line.
     */
    fun pick(movies: List<Item>, series: List<Item>, kind: Int, taste: Taste, skip: Set<String>,
             catNames: Map<String, String>, rnd: Random = Random.Default, now: Long = System.currentTimeMillis()): Pick? {
        val maxCat = taste.cats.values.maxOrNull() ?: 1.0
        val maxGen = taste.genres.values.maxOrNull() ?: 1.0
        class Scored(val item: Item, val series: Boolean, val score: Double, val cat: Double, val gen: Double, val genName: String?)

        fun score(i: Item, s: Boolean): Scored? {
            val k = key(s, i.id)
            if (k in taste.seen || k in skip) return null
            val cat = (taste.cats[k.take(2) + i.category] ?: 0.0) / maxCat
            var gen = 0.0; var genName: String? = null
            for (g in genres(i)) {
                val v = (taste.genres[g.lowercase()] ?: 0.0) / maxGen
                if (v > gen) { gen = v; genName = g }
            }
            val rating = (i.rating.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 10.0) / 10
            val ageDays = if (i.added > 0) (now - addedMs(i)) / 86_400_000.0 else 999.0
            val fresh = if (ageDays in 0.0..60.0) 0.35 * (1 - ageDays / 60) else 0.0
            val poster = if (i.poster.isBlank()) -1.0 else 0.0
            return Scored(i, s, 1.6 * cat + 1.2 * gen + 0.9 * rating + fresh + poster, cat, gen, genName)
        }

        val all = ArrayList<Scored>()
        if (kind != SERIES) movies.forEach { score(it, false)?.let(all::add) }
        if (kind != MOVIES) series.forEach { score(it, true)?.let(all::add) }
        if (all.isEmpty()) return null
        // a weighted draw among the best, so "another one" brings something different each time
        val top = all.sortedByDescending { it.score }.take(40)
        val floor = top.last().score
        val w = top.map { (it.score - floor + 0.15).let { d -> d * d } }
        var x = rnd.nextDouble() * w.sum()
        var chosen = top.last()
        for ((n, s) in top.withIndex()) { x -= w[n]; if (x <= 0) { chosen = s; break } }

        val i = chosen.item
        val r = i.rating.toDoubleOrNull() ?: 0.0
        val reason = when {
            chosen.genName != null && chosen.gen >= 0.5 -> "لأنك تحب «${chosen.genName}»"
            chosen.cat >= 0.5 -> catNames[key(chosen.series, i.category)]?.let { "من «$it» اللي تتابعه" } ?: "من الأقسام اللي تتابعها"
            chosen.genName != null && chosen.gen > 0 -> "قريب من ذوقك في «${chosen.genName}»"
            r >= 7 -> "من الأقوى تقييماً ★ %.1f".format(r)
            i.added > 0 && now - addedMs(i) < 30 * 86_400_000L -> "وصل جديد للمكتبة"
            else -> "اختيار من المكتبة"
        }
        return Pick(i, chosen.series, reason)
    }
}
