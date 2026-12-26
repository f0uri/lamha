package com.lamha.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

/** One page of the Arabic feed, or the reason there is none. */
data class TikPage(
    val reels: List<Reel>,
    val cursor: Long,
    val hasMore: Boolean,
    val problem: String?,
)

/**
 * Arabic short video from TikTok, through the same free backend Nazla uses.
 *
 * This is the first source in the app that does not belong to Bilibili, and the first one that can
 * simply die: it is a third-party service behind Cloudflare. Everything it returns is optional, and
 * a failure here never touches the Bilibili feeds.
 */
class TikApi(private val client: OkHttpClient) {

    companion object {
        const val ENDPOINT = "https://www.tikwm.com/api/feed/search"

        /**
         * Curated Arabic hashtags, each one checked live before it was added. Arabic script alone is
         * not a filter: a loose query also returns Urdu, Persian and Uyghur video, so the list is
         * hand-picked rather than generated. Tune it here; nothing else has to change.
         */
        val TAGS = listOf(
            "المغرب",
            "مراكش",
            "مغربي",
            "الدار_البيضاء",
            "كازا",
            "سلا",
            "اكسبلور",
            "طبخ",
            "وصفات",
            "ضحك",
            "أهداف",
            "موسيقى",
            "تيك_توك_المغرب",
        )
    }

    suspend fun feed(tag: String, cursor: Long, count: Int = 12): TikPage =
        withContext(Dispatchers.IO) {
            val url = ENDPOINT + "?keywords=" + URLEncoder.encode("#" + tag, "UTF-8") +
                "&count=" + count + "&cursor=" + cursor
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", BiliApi.UA)
                .header("Referer", "https://www.tikwm.com/")
                .header("Accept", "application/json")
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    // Cloudflare answers a plain client with an HTML challenge, not JSON. Say so
                    // instead of pretending the feed is empty.
                    if (response.code == 403 || body.trimStart().startsWith("<")) {
                        return@withContext TikPage(emptyList(), cursor, false, "blocked")
                    }
                    if (!response.isSuccessful) {
                        return@withContext TikPage(emptyList(), cursor, false, "http " + response.code)
                    }
                    val root = JSONObject(body)
                    if (root.optInt("code") != 0) {
                        return@withContext TikPage(
                            emptyList(), cursor, false, "code " + root.optInt("code")
                        )
                    }
                    val data = root.optJSONObject("data")
                        ?: return@withContext TikPage(emptyList(), cursor, false, "no data")
                    val arr = data.optJSONArray("videos")
                        ?: return@withContext TikPage(emptyList(), cursor, false, "no videos")
                    val out = ArrayList<Reel>(arr.length())
                    for (i in 0 until arr.length()) {
                        val v = arr.optJSONObject(i) ?: continue
                        val id = v.optString("video_id")
                        val play = BiliApi.https(v.optString("play"))
                        if (id.isBlank() || play.isBlank()) continue
                        val seconds = v.optInt("duration")
                        if (seconds > 300) continue
                        val author = v.optJSONObject("author") ?: JSONObject()
                        val handle = author.optString("unique_id")
                        val name = author.optString("nickname").ifBlank { handle }
                        out.add(
                            Reel(
                                bvid = id,
                                title = tidy(v.optString("title")),
                                author = name,
                                avatar = BiliApi.https(author.optString("avatar"))
                                    .takeIf { it.isNotBlank() },
                                cover = BiliApi.https(v.optString("cover")),
                                durationSec = seconds,
                                likeCount = v.optLong("digg_count"),
                                shareCount = v.optLong("share_count"),
                                portrait = true,
                                playUrl = play,
                                playUrls = listOf(play),
                                webUrl = if (handle.isBlank()) {
                                    ""
                                } else {
                                    "https://www.tiktok.com/@" + handle + "/video/" + id
                                },
                            )
                        )
                    }
                    TikPage(out, data.optLong("cursor"), data.optBoolean("hasMore"), null)
                }
            } catch (e: Exception) {
                TikPage(emptyList(), cursor, false, e.message ?: e.javaClass.simpleName)
            }
        }

    private fun tidy(raw: String): String = raw.replace(Regex("\\s+"), " ").trim()
}
