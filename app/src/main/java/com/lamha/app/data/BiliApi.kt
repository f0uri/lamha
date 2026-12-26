package com.lamha.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class PlaySource(val urls: List<String>, val error: String?)

class BiliApi(private val client: OkHttpClient) {

    companion object {
        const val APPKEY = "1d8b6e7d45233436"
        const val APPSEC = "560c52ccd288fed045859ed18bffd973"
        const val UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
        const val REFERER = "https://www.bilibili.com/"

        private val pool = ConnectionPool()
        private val dispatcher = Dispatcher()

        private fun base(): OkHttpClient.Builder = OkHttpClient.Builder()
            .connectionPool(pool)
            .dispatcher(dispatcher)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)

        /** The resolver's client: bounded end to end, so a dead host cannot hold a call open. */
        private val apiClient: OkHttpClient by lazy { base().callTimeout(60, TimeUnit.SECONDS).build() }

        /**
         * The player's client. Same pool, same dispatcher, same connect and read timeouts as the
         * resolver, so a URL that resolved is a request the player can make. Deliberately no call
         * timeout: the media call stays open while a reel plays and a reel can be tens of megabytes,
         * so a total ceiling here would cut a slow download and look exactly like a CDN refusal.
         * A dead connection still dies on the 20 second read timeout.
         */
        val mediaClient: OkHttpClient by lazy { base().build() }

        fun defaultClient(): OkHttpClient = apiClient

        fun md5(input: String): String {
            val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) sb.append(String.format("%02x", b))
            return sb.toString()
        }

        fun signed(params: Map<String, String>): String {
            val p = params.toMutableMap()
            p["appkey"] = APPKEY
            p["ts"] = (System.currentTimeMillis() / 1000).toString()
            val q = p.toSortedMap().entries.joinToString("&") {
                "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
            }
            return "$q&sign=${md5(q + APPSEC)}"
        }

        fun https(url: String?): String = when {
            url == null -> ""
            url.startsWith("//") -> "https:$url"
            url.startsWith("http://") -> "https://" + url.removePrefix("http://")
            else -> url
        }
    }

    private val pace = Mutex()
    private var lastCall = 0L
    private var cookie: String? = null

    /**
     * Bilibili applies risk control to requests that arrive without a device cookie: playurl starts
     * answering with an error code and the app looks like it simply cannot play anything. One call
     * to the finger print endpoint gives us buvid3/buvid4 for the life of the process.
     */
    private suspend fun ensureCookie() {
        if (cookie != null) return
        try {
            val body = get("https://api.bilibili.com/x/frontend/finger/spi", withCookie = false)
            val d = JSONObject(body).optJSONObject("data")
            val b3 = d?.optString("b_3").orEmpty()
            val b4 = d?.optString("b_4").orEmpty()
            if (b3.isNotBlank()) cookie = "buvid3=$b3; buvid4=$b4"
        } catch (_: Exception) {
            // A missing cookie is not fatal, the request still goes out.
        }
    }

    private suspend fun get(url: String, withCookie: Boolean = true): String = withContext(Dispatchers.IO) {
        pace.withLock {
            var last: Exception? = null
            for (attempt in 0..2) {
                val wait = 320L - (System.currentTimeMillis() - lastCall)
                if (wait > 0) delay(wait)
                lastCall = System.currentTimeMillis()
                try {
                    val builder = Request.Builder()
                        .url(url)
                        .header("User-Agent", UA)
                        .header("Referer", REFERER)
                        .header("Accept", "application/json")
                    if (withCookie) cookie?.let { builder.header("Cookie", it) }
                    client.newCall(builder.build()).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful || body.isEmpty()) throw IOException("HTTP ${resp.code}")
                        return@withLock body
                    }
                } catch (e: Exception) {
                    last = e
                    delay(400L * (attempt + 1))
                }
            }
            throw last ?: IOException("request failed")
        }
    }

    suspend fun forYou(page: Int): List<Reel> {
        ensureCookie()
        val params = mapOf(
            "mobi_app" to "android",
            "platform" to "android",
            "build" to "8130300",
            "device_name" to "phone",
            "c_locale" to "zh_CN",
            "s_locale" to "zh_CN",
            "fnval" to "4048",
            "fnver" to "0",
            "fourk" to "1",
            "network" to "wifi",
            "disable_rcmd" to "1",
            "pn" to "1",
            "display_id" to page.toString(),
        )
        val body = get("https://app.bilibili.com/x/v2/feed/index/story?" + signed(params))
        return parseStory(body)
    }

    /**
     * A region's ranking, which is the whole category in one response: 90-odd videos, of which 11 to
     * 64 survive the frame filter. The old newlist endpoint ignored pn entirely (pages 2, 3 and 4
     * returned page 1 again), so a category could never hold more than its first 20 videos.
     */
    suspend fun region(feed: Feed): List<Reel> {
        val rid = feed.rid ?: return emptyList()
        ensureCookie()
        return parseRanking(get("https://api.bilibili.com/x/web-interface/ranking/v2?rid=$rid&type=all"))
    }

    /**
     * A frame that fills a 9:16 reel without gutting the picture: 3:4 or taller, and no longer than
     * five minutes. Measured across the six categories, h > w alone threw away about half of what is
     * actually watchable in a reel.
     */
    private fun usable(w: Int, h: Int, duration: Int): Boolean {
        if (w <= 0 || h <= 0) return false
        if (h * 100 < w * 75) return false
        if (duration > 300) return false
        return true
    }

    suspend fun resolvePlay(reel: Reel): PlaySource {
        ensureCookie()
        var cid = reel.cid
        if (cid == 0L) {
            val pl = get("https://api.bilibili.com/x/player/pagelist?bvid=${reel.bvid}")
            val arr = JSONObject(pl).optJSONArray("data")
            if (arr != null && arr.length() > 0) {
                cid = arr.optJSONObject(0)?.optLong("cid") ?: 0L
            }
            if (cid == 0L) return PlaySource(emptyList(), "no cid for ${reel.bvid}")
        }
        val body = get(
            "https://api.bilibili.com/x/player/playurl?bvid=${reel.bvid}&cid=$cid" +
                "&fnval=1&fnver=0&fourk=1&platform=html5&high_quality=1"
        )
        val root = JSONObject(body)
        val code = root.optInt("code")
        if (code != 0) {
            return PlaySource(emptyList(), "playurl $code ${root.optString("message")}".trim())
        }
        val data = root.optJSONObject("data")
        val durl = data?.optJSONArray("durl")
        if (durl == null || durl.length() == 0) return PlaySource(emptyList(), "playurl returned no durl")
        val first = durl.optJSONObject(0)
        val urls = ArrayList<String>(4)
        first?.optString("url")?.takeIf { it.isNotBlank() }?.let { urls.add(https(it)) }
        val backups = first?.optJSONArray("backup_url")
        if (backups != null) {
            for (i in 0 until backups.length()) {
                val u = backups.optString(i)
                if (u.isNotBlank()) urls.add(https(u))
            }
        }
        if (urls.isEmpty()) return PlaySource(emptyList(), "playurl returned an empty url")
        return PlaySource(urls, null)
    }

    private fun parseStory(body: String): List<Reel> {
        val items = JSONObject(body).optJSONObject("data")?.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<Reel>(items.length())
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            val bvid = it.optString("bvid")
            if (bvid.isBlank()) continue
            val args = it.optJSONObject("player_args") ?: JSONObject()
            val dim = it.optJSONObject("dimension") ?: JSONObject()
            val owner = it.optJSONObject("owner") ?: JSONObject()
            val stat = it.optJSONObject("stat") ?: JSONObject()
            val w = dim.optInt("width")
            val h = dim.optInt("height")
            val duration = it.optInt("duration")
            if (!usable(w, h, duration)) continue
            out.add(
                Reel(
                    bvid = bvid,
                    cid = args.optLong("cid"),
                    title = it.optString("title"),
                    author = owner.optString("name"),
                    avatar = https(owner.optString("face")).takeIf { f -> f.isNotBlank() },
                    cover = https(it.optString("cover")),
                    durationSec = duration,
                    likeCount = stat.optLong("like"),
                    shareCount = stat.optLong("share"),
                    portrait = true,
                )
            )
        }
        return out
    }

    private fun parseRanking(body: String): List<Reel> {
        val root = JSONObject(body)
        if (root.optInt("code") != 0) return emptyList()
        val arr = root.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        val out = ArrayList<Reel>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.optJSONObject(i) ?: continue
            val bvid = v.optString("bvid")
            if (bvid.isBlank()) continue
            val dim = v.optJSONObject("dimension") ?: JSONObject()
            val owner = v.optJSONObject("owner") ?: JSONObject()
            val stat = v.optJSONObject("stat") ?: JSONObject()
            val w = dim.optInt("width")
            val h = dim.optInt("height")
            val duration = v.optInt("duration")
            if (!usable(w, h, duration)) continue
            out.add(
                Reel(
                    bvid = bvid,
                    cid = v.optLong("cid"),
                    title = v.optString("title"),
                    author = owner.optString("name"),
                    avatar = https(owner.optString("face")).takeIf { f -> f.isNotBlank() },
                    cover = https(v.optString("pic")),
                    durationSec = duration,
                    likeCount = stat.optLong("like"),
                    shareCount = stat.optLong("share"),
                    portrait = true,
                )
            )
        }
        return out
    }
}
