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
        Catalog.items.clear(); Catalog.cats.clear()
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
}
