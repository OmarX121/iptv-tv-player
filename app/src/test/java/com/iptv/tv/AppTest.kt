package com.iptv.tv

import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/** Runs the app against a fake Xtream panel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w960dp-h540dp-land-television")
class AppTest {
    private val server = MockWebServer()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private fun b64(s: String) = Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP)

    @Before fun setUp() {
        val now = System.currentTimeMillis() / 1000
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val path = r.path ?: ""
                if (path.startsWith("/imdb.json.gz")) return MockResponse().setBody(okio.Buffer().write(imdbGz()))
                if (path.startsWith("/tb/")) return torbox(r, path)
                if (!path.contains("username=u")) return MockResponse().setResponseCode(404)
                if (path.contains("password=bad")) return MockResponse().setBody("""{"user_info":{"auth":0}}""")
                val body = when {
                    path.contains("action=get_live_categories") -> """[{"category_id":"1","category_name":"أخبار"},{"category_id":"2","category_name":"رياضة"}]"""
                    path.contains("action=get_live_streams") -> """[{"num":1,"name":"قناة 1","stream_id":101,"stream_icon":"","category_id":"1"},{"num":2,"name":"قناة 2","stream_id":102,"stream_icon":null,"category_id":"2"}]"""
                    path.contains("action=get_vod_categories") -> """[{"category_id":"10","category_name":"أكشن"}]"""
                    path.contains("action=get_vod_streams") -> """[{"name":"فيلم","stream_id":501,"stream_icon":"","rating":"7.5","category_id":"10","container_extension":"mkv"}]"""
                    path.contains("action=get_series_categories") -> """[{"category_id":"20","category_name":"دراما"}]"""
                    path.contains("action=get_series_info") -> """{"info":{"name":"مسلسل","plot":"قصة","cover":"","backdrop_path":["x"]},"episodes":{"1":[{"id":"9001","episode_num":1,"title":"ح1","container_extension":"mp4","season":1,"info":{"duration":"00:45:00"}},{"id":"9002","episode_num":2,"title":"ح2","container_extension":"mp4","season":1,"info":[]}],"2":[{"id":"9003","episode_num":1,"title":"","container_extension":"mp4","season":2,"info":{}}]}}"""
                    path.contains("action=get_series") -> """[{"name":"مسلسل","series_id":77,"cover":"","rating":"8","category_id":"20"}]"""
                    path.contains("action=get_vod_info") -> """{"info":{"name":"فيلم","plot":"وصف","genre":"أكشن","releasedate":"2024-01-01","duration":"01:50:00","backdrop_path":[]},"movie_data":{}}"""
                    path.contains("action=get_short_epg") -> """{"epg_listings":[{"title":"${b64("نشرة")}","description":"${b64("أخبار اليوم")}","start_timestamp":"${now - 600}","stop_timestamp":"${now + 600}"},{"title":"${b64("برنامج")}","description":"","start_timestamp":"${now + 600}","stop_timestamp":"${now + 3600}"}]}"""
                    else -> """{"user_info":{"auth":1,"status":"Active","exp_date":"${now + 86400 * 30}","max_connections":"2","active_cons":"0"},"server_info":{}}"""
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear()
            .putString("server", "http://127.0.0.1:1")          // dead main server: forces the backup
            .putString("server2", server.url("/").toString().trimEnd('/'))
            .putString("user", "u").putString("pass", "p").putBoolean("doh", false).commit()
        Catalog.items.clear(); Catalog.cats.clear(); Catalog.rated.clear()
        java.io.File(ctx.filesDir, "imdb.json.gz").delete()
        Ratings.url = server.url("/imdb.json.gz").toString()
        Ratings.reset()
    }

    /** A fake TorBox account: one torrent with a video and a junk file, and a rejected key. */
    private fun torbox(r: RecordedRequest, path: String): MockResponse {
        if (r.getHeader("Authorization") != "Bearer good-key" && !path.contains("token=good-key"))
            return MockResponse().setResponseCode(403)
        return when {
            path.startsWith("/tb/torrents/mylist") -> MockResponse().setBody("""{"success":true,"data":[
                {"id":55,"name":"My.Movie.2024","download_present":true,"download_finished":true,
                 "files":[{"id":0,"short_name":"readme.txt","size":12},{"id":1,"short_name":"My.Movie.2024.mkv","size":2147483648}]}]}""")
            path.startsWith("/tb/usenet/mylist") || path.startsWith("/tb/webdl/mylist") -> MockResponse().setBody("""{"success":true,"data":[]}""")
            path.startsWith("/tb/torrents/requestdl") -> MockResponse().setBody("""{"success":true,"data":"${server.url("/stream/movie.mkv")}"}""")
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun imdbGz(): ByteArray {
        val json = """{"v":1,"updated":"2026-12-16","m":[[1,"فيلم",2020,8.1,50000,"Action,Drama"],[3,"The Dark Knight",2008,9.0,2900000,"Action,Crime,Drama",["فارس الظلام"]],[4,"The Dark Knight",1990,5.0,3000,"Drama"]],"s":[[2,"مسلسل",2019,8.6,90000,"Drama"],[5,"Breaking Bad",2008,9.5,2200000,"Crime,Drama,Thriller"]]}"""
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(out).use { it.write(json.toByteArray()) }
        return out.toByteArray()
    }

    @After fun tearDown() = server.shutdown()

    private fun creds() = Xtream.Creds(server.url("/").toString().trimEnd('/'), "u", "p")

    @Test fun liveListFallsBackToBackupServer() {
        val list = Playlist.load(ctx) {}
        assertEquals(2, list.size)
        assertEquals("رياضة", list[1].group)
        assertTrue(list[0].url.endsWith("/live/u/p/101.ts"))
        assertEquals("101", Xtream.streamIdOf(list[0].url))
    }

    @Test fun wrongPasswordIsReported() {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("pass", "bad").commit()
        val e = runCatching { Playlist.load(ctx) {} }.exceptionOrNull()
        assertTrue(e is AccountException)
    }

    @Test fun catalogsDetailsAndGuide() {
        val c = creds()
        val acc = Xtream.account(ctx, c)
        assertEquals("Active", acc.status)
        val movies = Xtream.items(ctx, c, series = false)
        assertEquals("501", movies[0].id); assertEquals("mkv", movies[0].ext)
        val d = Xtream.movieDetails(ctx, c, movies[0])
        assertEquals("2024", d.year)
        val shows = Xtream.items(ctx, c, series = true)
        assertEquals("77", shows[0].id)
        val sd = Xtream.seriesDetails(ctx, c, shows[0])
        assertEquals(3, sd.episodes.size)
        assertEquals(listOf(1, 1, 2), sd.episodes.map { it.season })
        assertEquals("x", sd.backdrop)
        val g = Xtream.shortEpg(ctx, c, "101")
        assertEquals("نشرة", g[0].title)
        assertEquals(2, g.size)
    }

    @Test fun m3uSkipsMoviesAndSeries() {
        val text = "#EXTM3U\n#EXTINF:-1 group-title=\"A\",One\nhttp://x/live/u/p/1.ts\n#EXTINF:-1 group-title=\"M\",Film\nhttp://x/movie/u/p/2.mp4\n#EXTINF:-1,Ep\nhttp://x/series/u/p/3.mp4\n"
        val l = Playlist.parse(text)
        assertEquals(1, l.size); assertEquals("A", l[0].group)
    }

    @Test fun phoneSetupSavesAccount() {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear().commit()
        val setup = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val link = SetupActivity.link!!
        val client = okhttp3.OkHttpClient()
        val base = "http://127.0.0.1:${link.port}/"
        // wrong key is refused
        assertEquals(403, client.newCall(okhttp3.Request.Builder().url(base + "?k=nope").build()).execute().use { it.code })
        // phone page loads
        val page = client.newCall(okhttp3.Request.Builder().url(base + "?k=${link.key}").build()).execute().use { it.body!!.string() }
        assertTrue(page.contains("أرسل للشاشة"))
        java.io.File("build/phone-page.html").writeText(page)
        // phone submits the form
        val form = okhttp3.FormBody.Builder().add("server", "http://srv.example:80").add("server2", "")
            .add("user", "omar").add("pass", "p@ss word").add("m3u", "").build()
        val code = client.newCall(okhttp3.Request.Builder().url(base + "?k=${link.key}").post(form).build()).execute().use { it.code }
        assertEquals(200, code)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1500))
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        assertEquals("omar", p.getString("user", null))
        assertEquals("p@ss word", p.getString("pass", null))
        assertEquals("http://srv.example:80", p.getString("server", null))
        assertTrue(setup.get().isFinishing)
    }

    private fun idle() { repeat(30) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle() } }

    @Test fun screensOpenWithoutCrashing() {
        // home
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        idle()
        assertTrue(home.findViewById<android.widget.TextView>(R.id.account).text.contains("فعّال"))
        // movies grid
        val cat = Robolectric.buildActivity(CatalogActivity::class.java, Intent(ctx, CatalogActivity::class.java).putExtra("series", true)).setup().get()
        idle()
        val grid = cat.findViewById<RecyclerView>(R.id.grid)
        assertEquals(1, grid.adapter!!.itemCount)
        // series detail with seasons
        DetailActivity.start(cat, Catalog.items[true]!![0], true)
        val det = Robolectric.buildActivity(DetailActivity::class.java, Intent(ctx, DetailActivity::class.java).putExtra("series", true)).setup().get()
        idle()
        assertEquals(2, det.findViewById<RecyclerView>(R.id.episodes).adapter!!.itemCount)
        assertEquals(2, det.findViewById<RecyclerView>(R.id.seasons).adapter!!.itemCount)
        // live screen
        val live = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        assertEquals(2, live.findViewById<RecyclerView>(R.id.channels).adapter!!.itemCount)
        // splash, search, favorites, continue
        Robolectric.buildActivity(SplashActivity::class.java).setup()
        val search = Robolectric.buildActivity(BrowseActivity::class.java,
            Intent(ctx, BrowseActivity::class.java).putExtra("mode", BrowseActivity.SEARCH)).setup().get()
        idle()
        search.findViewById<android.widget.EditText>(R.id.search).setText("فيلم")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
        assertEquals(1, search.findViewById<RecyclerView>(R.id.grid).adapter!!.itemCount)
        Robolectric.buildActivity(BrowseActivity::class.java,
            Intent(ctx, BrowseActivity::class.java).putExtra("mode", BrowseActivity.FAVS)).setup()
        Robolectric.buildActivity(BrowseActivity::class.java,
            Intent(ctx, BrowseActivity::class.java).putExtra("mode", BrowseActivity.CONTINUE)).setup()
        // player
        PlayerActivity.start(live, listOf(PlayerActivity.Entry("ep:1", server.url("/a.mp4").toString(), "t", "s", "", "episode", "77")), 0)
        Robolectric.buildActivity(PlayerActivity::class.java, Intent(ctx, PlayerActivity::class.java)).setup().pause().stop().destroy()
    }

    @Test fun streamMovesToBackupServer() {
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val main = "http://127.0.0.1:1"
        val backup = server.url("/").toString().trimEnd('/')
        assertEquals(listOf(main, backup), Servers.list(ctx))
        assertEquals(main, Servers.active(ctx))
        // a stream loaded from the backup is played on the server in use
        assertEquals("$main/live/u/p/101.ts", Servers.route(ctx, "$backup/live/u/p/101.ts"))
        // the main server stops: move to the backup, and everything follows it
        assertEquals("$backup/live/u/p/101.ts", Servers.failover(ctx, "$main/live/u/p/101.ts"))
        assertEquals(backup, p.getString("activeServer", null))
        assertEquals("$backup/movie/u/p/5.mkv", Servers.route(ctx, "$main/movie/u/p/5.mkv"))
        assertEquals("الاحتياطي", Servers.label(ctx))
        assertEquals(backup, Xtream.creds(ctx)!!.server)
        // a link that is not on either server is left alone; M3U lists have no backup
        assertEquals("http://other/x.ts", Servers.route(ctx, "http://other/x.ts"))
        p.edit().putString("m3u", "http://list").commit()
        assertEquals(null, Servers.failover(ctx, "$main/live/u/p/101.ts"))
    }

    @Test fun qualityCheckNamesTheCulprit() {
        fun v(online: Boolean, inet: Double?, ms: Long?, stalls: Int = 0) =
            Diagnose.verdict(online, inet, ms, true, 6.0, stalls, hasBackup = true)
        assertEquals(Diagnose.OFFLINE, v(false, null, null).culprit)
        assertEquals(Diagnose.INTERNET, v(true, 4.0, 80).culprit)       // 4 Mbps for an HD stream
        assertTrue(v(true, 4.0, 80).text.contains("الإنترنت عندك"))
        assertEquals(Diagnose.SERVER, v(true, 80.0, null).culprit)      // fast internet, server silent
        assertEquals(Diagnose.SERVER, v(true, 80.0, 2400).culprit)      // fast internet, slow server
        assertEquals(Diagnose.SERVER, v(true, 80.0, 120, stalls = 3).culprit)
        assertTrue(v(true, 80.0, 120, stalls = 3).text.contains("الاحتياطي"))
        assertEquals(Diagnose.OK, v(true, 80.0, 120).culprit)
        // the server answer time is measured without an account or a second stream
        val ms = Diagnose.serverMs(ctx, server.url("/live/u/p/101.ts").toString())
        assertTrue(ms != null && ms >= 0)
        assertEquals(null, Diagnose.serverMs(ctx, "http://127.0.0.1:1/live/u/p/1.ts"))
    }

    @Test fun tonightFollowsTaste() {
        fun m(id: String, cat: String, rating: String = "6", genre: String = "") = Item(id, "m$id", "p", rating, cat, "mp4", genre = genre)
        val movies = listOf(m("1", "action"), m("2", "action"), m("3", "action"), m("4", "drama", "9.5"), m("5", "kids", "9.9"))
        val shows = listOf(Item("70", "s70", "p", "8", "comedy", "", genre = "كوميديا"), Item("71", "s71", "p", "5", "comedy", "", genre = "كوميديا, عائلي"))
        val watched = listOf(
            Watched("vod:1", "m1", "", "", "", 100, 100, "movie", "1", 0),
            Watched("ep:9", "s70", "", "", "", 10, 100, "episode", "70", 0))
        val t = Tonight.taste(movies, shows, watched, setOf("2"), emptySet())
        val names = mapOf("m:action" to "أكشن")
        val rnd = kotlin.random.Random(7)
        val got = (1..40).map { Tonight.pick(movies, shows, Tonight.MOVIES, t, emptySet(), names, rnd)!! }
        // never something already watched or saved, mostly from the section they watch
        assertTrue(got.none { it.item.id == "1" || it.item.id == "2" })
        assertTrue(got.count { it.item.id == "3" } > got.size / 2)
        assertTrue(got.first { it.item.id == "3" }.reason.contains("أكشن"))
        // series: the one not started yet, for the genre they like
        val s = Tonight.pick(movies, shows, Tonight.SERIES, t, emptySet(), names, rnd)!!
        assertEquals("71", s.item.id); assertTrue(s.series); assertTrue(s.reason.contains("كوميديا"))
        // "another one" never repeats until the list runs out
        assertEquals(null, Tonight.pick(movies, shows, Tonight.SERIES, t, setOf("s:71"), names, rnd))
        // no history yet: still suggests, best rated first
        val fresh = Tonight.taste(movies, shows, emptyList(), emptySet(), emptySet())
        assertTrue(Tonight.pick(movies, shows, Tonight.BOTH, fresh, emptySet(), names, rnd) != null)
    }

    /** Sends a request from another thread while the UI thread keeps running. */
    private fun call(req: okhttp3.Request): Pair<Int, String> {
        var out: Pair<Int, String>? = null
        val t = Thread { out = okhttp3.OkHttpClient().newCall(req).execute().use { it.code to it.body!!.string() } }
        t.start()
        while (t.isAlive) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        return out!!
    }

    @Test fun phoneRemoteDrivesTheTv() {
        Remote.inject = false
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup().visible().get()
        idle()
        val key = Remote.key(ctx)
        val base = "http://127.0.0.1:${Remote.port}"
        fun get(path: String) = call(okhttp3.Request.Builder().url(base + path).build())
        fun post(path: String, vararg kv: Pair<String, String>) = call(okhttp3.Request.Builder().url("$base$path?k=$key")
            .post(okhttp3.FormBody.Builder().apply { kv.forEach { add(it.first, it.second) } }.build()).build())

        assertEquals(403, get("/r?k=wrong").first)
        assertEquals(403, post("/c", "c" to "down").let { get("/c?k=nope").first })
        val page = get("/r?k=$key")
        assertEquals(200, page.first)
        assertTrue(page.second.contains("اكتب للبحث"))
        java.io.File("build/remote-page.html").writeText(page.second)
        assertTrue(get("/s?k=$key").second.contains("الرئيسية"))

        // arrow down from the live tile reaches the tile under it
        // the test window starts in touch mode; a TV remote does not
        listOf(R.id.tileLive, R.id.tileTonight).forEach { home.findViewById<android.view.View>(it).isFocusableInTouchMode = true }
        val tl = home.findViewById<android.view.View>(R.id.tileLive)
        tl.requestFocus()
        assertEquals(R.id.tileLive, home.window.decorView.findFocus()?.id)
        post("/c", "c" to "down")
        assertEquals(R.id.tileTonight, home.window.decorView.findFocus()?.id)
        // OK opens it
        post("/c", "c" to "ok")
        assertEquals(TonightActivity::class.java.name, shadowOf(home).nextStartedActivity.component!!.className)
        // typing on the phone opens search with the text
        post("/t", "q" to "فيلم")
        val i = shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertEquals(BrowseActivity::class.java.name, i.component!!.className)
        assertEquals("فيلم", i.getStringExtra("q"))
        // a new key locks out the phone
        Remote.resetKey(ctx)
        assertEquals(403, get("/r?k=$key").first)
    }

    @Test fun tonightAndQualityScreens() {
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        idle()
        val tn = Robolectric.buildActivity(TonightActivity::class.java).setup().get()
        idle()
        val title = tn.findViewById<android.widget.TextView>(R.id.title).text.toString()
        assertTrue(title == "فيلم" || title == "مسلسل")
        tn.findViewById<android.view.View>(R.id.another).performClick()
        assertTrue(tn.findViewById<android.widget.TextView>(R.id.reason).text.isNotBlank())
        Robolectric.buildActivity(RemoteActivity::class.java).setup()
        // live: the quality panel opens and fills in
        val live = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        live.toggleQuality()
        val panel = live.findViewById<android.view.View>(R.id.qPanel)
        assertEquals(android.view.View.VISIBLE, panel.visibility)
        assertTrue(panel.findViewById<android.widget.TextView>(R.id.qBody).text.contains("السيرفر"))
        live.toggleQuality()
        assertEquals(android.view.View.GONE, panel.visibility)
        home.finish()
    }

    @Test fun imdbMatchesProviderNames() {
        assertEquals("The Dark Knight" to 2008, Ratings.clean("AR - The Dark Knight (2008) [4K]"))
        assertEquals("The Dark Knight" to 2008, Ratings.clean("|EN| The Dark Knight 2008 FHD"))
        assertEquals("The Dark Knight" to 2008, Ratings.clean("The.Dark.Knight.2008.1080p"))
        assertEquals("1917" to null, Ratings.clean("1917"))
        assertEquals("1917" to 2019, Ratings.clean("4K-1917 (2019)"))
        assertEquals("Dune: Part Two" to 2024, Ratings.clean("4K-Dune: Part Two (2024)"))
        assertEquals("Thor: Ragnarok" to null, Ratings.clean("EN: Thor: Ragnarok"))
        assertEquals(Ratings.norm("فارس الظلام"), Ratings.norm("فارِس الظّلام"))
        assertEquals(Ratings.norm("أمير"), Ratings.norm("امير"))
        val t = Ratings.table(ctx)!!
        fun m(name: String, year: String = "") = Ratings.match(t, Item("x", name, "", "", "", "", year = year), false)
        assertEquals(3, m("EN - The Dark Knight (2008)")?.imdb)
        assertEquals(3, m("فارس الظلام", "2008")?.imdb)         // Arabic title
        assertEquals(4, m("The Dark Knight (1990)")?.imdb)      // same name, other year
        assertEquals(null, m("The Dark Knight (2015)"))
        assertEquals(3, m("The Dark Knight")?.imdb)             // no year: the well known one
        val s = Ratings.match(t, Item("y", "NF - Breaking Bad (2012)", "", "", "", ""), true)  // a later season's year
        assertEquals(5, s?.imdb)
        assertTrue(t.movies.values.flatten().first { it.imdb == 3 }.score > t.movies.values.flatten().first { it.imdb == 1 }.score)
    }

    @Test fun catalogShowsWorthWatching() {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("activeServer", server.url("/").toString().trimEnd('/')).commit()
        val cat = Robolectric.buildActivity(CatalogActivity::class.java, Intent(ctx, CatalogActivity::class.java).putExtra("series", false)).setup().get()
        idle(); idle()
        assertEquals(8.1, Catalog.rated[false]!!["501"]!!.rating, 0.01)
        val cats = cat.findViewById<RecyclerView>(R.id.cats)
        cats.measure(0, 0); cats.layout(0, 0, 400, 2000)
        val labels = (0 until cats.adapter!!.itemCount).mapNotNull { cats.findViewHolderForAdapterPosition(it)?.itemView?.findViewById<android.widget.TextView>(R.id.name)?.text?.toString() }
        assertTrue(labels.toString(), labels.any { it.contains("تستاهل المشاهدة") })
        val i = labels.indexOfFirst { it.contains("تستاهل المشاهدة") }
        cats.findViewHolderForAdapterPosition(i)!!.itemView.performClick()
        val grid = cat.findViewById<RecyclerView>(R.id.grid)
        assertEquals(1, grid.adapter!!.itemCount)
        grid.measure(0, 0); grid.layout(0, 0, 1200, 800)
        assertEquals("IMDb 8.1", grid.findViewHolderForAdapterPosition(0)!!.itemView.findViewById<android.widget.TextView>(R.id.badge).text.toString())
    }

    @Test fun homeOpensWorthWatching() {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("activeServer", server.url("/").toString().trimEnd('/')).commit()
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        idle(); idle()
        // the home screen got movies, series and ratings ready in the background
        assertTrue(Catalog.rated[false] != null && Catalog.rated[true] != null)
        home.findViewById<android.view.View>(R.id.tileTop).performClick()
        val i = shadowOf(home).nextStartedActivity
        assertEquals(BrowseActivity.TOP, i.getStringExtra("mode"))
        val top = Robolectric.buildActivity(BrowseActivity::class.java, i).setup().get()
        idle()
        val grid = top.findViewById<RecyclerView>(R.id.grid)
        assertEquals(2, grid.adapter!!.itemCount)          // the matched movie and series, strongest first
        grid.measure(0, 0); grid.layout(0, 0, 1200, 800)
        assertEquals("IMDb 8.6", grid.findViewHolderForAdapterPosition(0)!!.itemView.findViewById<android.widget.TextView>(R.id.badge).text.toString())
        val chips = top.findViewById<android.widget.LinearLayout>(R.id.filters)
        chips.getChildAt(1).performClick()                // movies only
        assertEquals(1, grid.adapter!!.itemCount)
        // no list: the screen says why
        Catalog.rated.clear(); Ratings.reset(); java.io.File(ctx.filesDir, "imdb.json.gz").delete()
        Ratings.url = "http://127.0.0.1:1/imdb.json.gz"
        val bad = Robolectric.buildActivity(BrowseActivity::class.java, i).setup().get()
        idle()
        assertTrue(bad.findViewById<android.widget.TextView>(R.id.msg).text.contains("تعذّر تحميل تقييمات IMDb"))
    }

    @Test fun themesChangeTheWholeApp() {
        fun accent(a: android.app.Activity) = Themes.color(a, R.attr.orAccent)
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        assertEquals(0xFFE9B949.toInt(), accent(home))                       // gold by default
        home.findViewById<android.view.View>(R.id.tileSettings).performClick()
        val i = shadowOf(home).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, i.component!!.className)
        val set = Robolectric.buildActivity(SettingsActivity::class.java, i).setup()
        val grid = set.get().findViewById<android.widget.GridLayout>(R.id.themes)
        assertEquals(Themes.list.size, grid.childCount)
        assertTrue((grid.getChildAt(0) as android.widget.Button).text.contains("✓"))
        grid.findViewWithTag<android.view.View>("blue").performClick()
        assertEquals("blue", Themes.current(ctx).key)
        // a screen opened afterwards, and the settings screen itself, wear the new colour
        val tonight = Robolectric.buildActivity(TonightActivity::class.java).setup().get()
        assertEquals(0xFF4DA3FF.toInt(), accent(tonight))
        val again = Robolectric.buildActivity(SettingsActivity::class.java, i).setup(android.os.Bundle()).get()
        assertEquals(0xFF4DA3FF.toInt(), accent(again))
        assertTrue(again.findViewById<android.widget.GridLayout>(R.id.themes).findViewWithTag<android.widget.Button>("blue").text.contains("✓"))
        // every theme exists with its splash
        for (t in Themes.list) {
            val th = ctx.resources.newTheme().apply { applyStyle(t.splash, true) }
            val v = android.util.TypedValue()
            assertTrue(th.resolveAttribute(R.attr.orT25, v, true))
        }
    }

    @Test fun settingsRefreshChannelsAndShowWhen() {
        val set = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        fun text(id: Int) = set.findViewById<android.widget.TextView>(id).text.toString()
        assertTrue(text(R.id.chUpdated).contains("لم تُحدَّث"))
        set.findViewById<android.view.View>(R.id.refresh).performClick()
        repeat(8) { idle() }
        assertTrue(text(R.id.chUpdated), text(R.id.chUpdated).startsWith("آخر تحديث للقنوات: اليوم"))
        assertEquals("2 قناة", text(R.id.chCount))
        assertTrue(text(R.id.vodUpdated), text(R.id.vodUpdated).contains("1 فيلم · 1 مسلسل"))
        assertTrue(text(R.id.refreshStatus).contains("تم التحديث"))
        assertTrue(Catalog.rated[false] != null)
        assertTrue(text(R.id.accountLine).contains("الاحتياطي"))
        // the time reads naturally
        val c = java.util.Calendar.getInstance().apply { set(2026, 11, 16, 15, 0) }
        val now = c.timeInMillis
        assertEquals("اليوم \u206614:32\u2069", SettingsActivity.whenText(now - 28 * 60_000, now))
        assertTrue(SettingsActivity.whenText(now - 86_400_000L, now).startsWith("أمس"))
        assertTrue(SettingsActivity.whenText(now - 5 * 86_400_000L, now).contains("11/12 15:00"))
    }

    @Test fun skipIntroAndNextEpisode() {
        // the rules
        assertEquals(90_000L, Episodes.target(null, 5_000))
        assertEquals(72_000L, Episodes.target(72_000, 5_000))
        assertEquals(155_000L, Episodes.target(72_000, 70_000))                // already past it: the usual jump
        assertTrue(Episodes.showSkip(4_000, null)); assertTrue(!Episodes.showSkip(200_000, null))
        assertTrue(!Episodes.showSkip(70_000, 72_000))                          // near the learned end: no button
        assertTrue(Episodes.corrected(90_000, 70_000)); assertTrue(!Episodes.corrected(90_000, 90_500))
        assertTrue(Episodes.nextDue(2_680_000, 2_700_000)); assertTrue(!Episodes.nextDue(2_000_000, 2_700_000))
        assertTrue(!Episodes.nextDue(50_000, 60_000))                           // short clips: no card
        Episodes.remember(ctx, "77", 72_000)
        assertEquals(72_000L, Episodes.introEnd(ctx, "77"))
        assertEquals(null, Episodes.introEnd(ctx, "78"))

        // the card in the player
        val eps = (1..2).map { PlayerActivity.Entry("ep:$it", server.url("/$it.mp4").toString(), "مسلسل", "م1 ح$it", "", "episode", "77") }
        PlayerActivity.start(Robolectric.buildActivity(HomeActivity::class.java).get(), eps, 0)
        val ctl = Robolectric.buildActivity(PlayerActivity::class.java, Intent(ctx, PlayerActivity::class.java)).setup()
        val p = ctl.get()
        val card = p.findViewById<android.view.View>(R.id.nextCard)
        assertEquals(android.view.View.GONE, card.visibility)
        PlayerActivity::class.java.getDeclaredMethod("showNext").apply { isAccessible = true }.invoke(p)
        assertEquals(android.view.View.VISIBLE, card.visibility)
        assertEquals("م1 ح2", p.findViewById<android.widget.TextView>(R.id.nextTitle).text.toString())
        assertTrue(p.findViewById<android.widget.TextView>(R.id.nextCount).text.contains("10"))
        // back says no to this episode
        p.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK))
        p.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        assertEquals(android.view.View.GONE, card.visibility)
        assertTrue(!p.isFinishing)
        ctl.pause().stop().destroy()
    }

    @Test fun liveGuideJumpsByNumber() {
        assertEquals("M1", initialsOf("MBC 1 HD"))
        assertEquals("ال", initialsOf("الجزيرة"))
        assertEquals("BS", initialsOf("|AR| beIN Sports"))   // provider codes and quality tags are dropped
        val live = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
        val chans = live.findViewById<RecyclerView>(R.id.channels)
        assertEquals(2, chans.adapter!!.itemCount)
        chans.measure(0, 0); chans.layout(0, 0, 800, 600)
        val row = chans.findViewHolderForAdapterPosition(0)!!.itemView
        assertEquals("قناة 1", row.findViewById<android.widget.TextView>(R.id.name).text.toString())
        // the guide gives each row its programme on now
        repeat(4) { idle() }
        chans.adapter!!.notifyItemChanged(0); chans.measure(0, 0); chans.layout(0, 0, 800, 600); repeat(4) { idle() }
        assertTrue(chans.findViewHolderForAdapterPosition(0)!!.itemView.findViewById<android.widget.TextView>(R.id.now).text.contains("نشرة"))
        // typing 2 on the remote plays the second channel
        live.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_2))
        assertEquals("2", live.findViewById<android.widget.TextView>(R.id.numEntry).text.toString())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1600))
        assertTrue(ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("last", "")!!.contains("102"))
        assertEquals("قناة 2", live.findViewById<android.widget.TextView>(R.id.infoName).text.toString())
    }

    @Test fun torboxListsAndPlaysTheOwnLibrary() {
        TorBox.base = server.url("/tb").toString()
        val cfg = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        // a wrong key is rejected
        cfg.edit().putString("torboxKey", "bad").commit()
        assertTrue(runCatching { TorBox.library(ctx) }.exceptionOrNull() is TorBoxAuth)

        cfg.edit().putString("torboxKey", "good-key").commit()
        val lib = TorBox.library(ctx)
        assertEquals(1, lib.size)
        assertEquals("My.Movie.2024", lib[0].title)
        // only the video file shows, not the readme
        assertEquals(1, lib[0].files.size)
        assertEquals("My.Movie.2024.mkv", lib[0].files[0].name)
        // and it resolves to a direct, playable link
        val url = TorBox.link(ctx, lib[0].files[0])
        assertTrue(url, url.endsWith("/stream/movie.mkv"))

        // the screen shows the library and opens the player on a tap
        val a = Robolectric.buildActivity(TorBoxActivity::class.java).setup().get()
        idle()
        val list = a.findViewById<RecyclerView>(R.id.list)
        assertEquals(1, list.adapter!!.itemCount)
        list.measure(0, 0); list.layout(0, 0, 1200, 800)
        list.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        idle()
        assertEquals(PlayerActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
    }

    @Test fun torboxAsksToConnectWithoutAKey() {
        val a = Robolectric.buildActivity(TorBoxActivity::class.java).setup().get()
        assertEquals(android.view.View.VISIBLE, a.findViewById<android.view.View>(R.id.connect).visibility)
    }

    @Test fun activationGateRejectsWrongCodes() {
        // the real code lives only in the owner's build; the test checks the gate, never the secret
        assertTrue(!Activation.isActive(ctx))
        assertTrue(!Activation.activate(ctx, "wrong-code"))
        assertTrue(!Activation.activate(ctx, ""))
        assertTrue(!Activation.isActive(ctx))

        val gate = Robolectric.buildActivity(ActivationActivity::class.java).setup().get()
        gate.findViewById<android.widget.EditText>(R.id.code).setText("nope")
        gate.findViewById<android.view.View>(R.id.enter).performClick()
        assertEquals(android.view.View.VISIBLE, gate.findViewById<android.view.View>(R.id.error).visibility)
        assertEquals(null, shadowOf(gate).nextStartedActivity)   // the gate does not open
    }

    @Test fun activationStoresADeviceTokenNotTheCode() {
        // the stored value must be neither the code nor its hash, so it is not a copyable flag
        val salt = field<String>("SALT")
        val hash = field<String>("HASH")
        assertEquals(64, hash.length)                         // a full SHA-256 of the owner's code
        assertTrue(salt.isNotBlank())
        // the key the app persists under is "act"; before activation there is nothing
        assertEquals(null, ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("act", null))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(name: String): T =
        Activation::class.java.getDeclaredField(name).apply { isAccessible = true }.get(Activation) as T
}
