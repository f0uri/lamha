package com.lamha.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class BiliApi(private val client: OkHttpClient) {

    companion object {
        const val APPKEY = "1d8b6e7d45233436"
        const val APPSEC = "560c52ccd288fed045859ed18bffd973"
        const val UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
        const val REFERER = "https://www.bilibili.com/"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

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

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        pace.withLock {
            var last: Exception? = null
            for (attempt in 0..2) {
                val wait = 320L - (System.currentTimeMillis() - lastCall)
                if (wait > 0) delay(wait)
                lastCall = System.currentTimeMillis()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", UA)
                        .header("Referer", REFERER)
                        .header("Accept", "application/json")
                        .build()
                    client.newCall(req).execute().use { resp ->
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

    suspend fun partition(feed: Feed, page: Int): List<Reel> {
        val rid = feed.rid ?: return emptyList()
        val body = get(
            "https://api.bilibili.com/x/web-interface/newlist?rid=$rid&ps=20&pn=$page&type=0"
        )
        return parseNewlist(body)
    }

    suspend fun resolvePlay(reel: Reel): Reel {
        var cid = reel.cid
        if (cid == 0L) {
            val pl = get("https://api.bilibili.com/x/player/pagelist?bvid=${reel.bvid}")
            val arr = JSONObject(pl).optJSONArray("data")
            if (arr != null && arr.length() > 0) {
                cid = arr.optJSONObject(0)?.optLong("cid") ?: 0L
            }
        }
        if (cid == 0L) return reel
        val body = get(
            "https://api.bilibili.com/x/player/playurl?bvid=${reel.bvid}&cid=$cid" +
                "&fnval=1&fnver=0&fourk=1&platform=html5&high_quality=1"
        )
        val durl = JSONObject(body).optJSONObject("data")?.optJSONArray("durl")
        val url = if (durl != null && durl.length() > 0) durl.optJSONObject(0)?.optString("url") else null
        return reel.copy(cid = cid, playUrl = url?.takeIf { it.isNotBlank() })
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
            out.add(
                Reel(
                    bvid = bvid,
                    cid = args.optLong("cid"),
                    title = it.optString("title"),
                    author = owner.optString("name"),
                    avatar = https(owner.optString("face")).takeIf { f -> f.isNotBlank() },
                    cover = https(it.optString("cover")),
                    durationSec = it.optInt("duration"),
                    likeCount = stat.optLong("like"),
                    shareCount = stat.optLong("share"),
                    portrait = h >= w,
                )
            )
        }
        return out
    }

    private fun parseNewlist(body: String): List<Reel> {
        val arr = JSONObject(body).optJSONObject("data")?.optJSONArray("archives") ?: return emptyList()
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
            val portrait = h > w
            if (!portrait || duration > 300) continue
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
