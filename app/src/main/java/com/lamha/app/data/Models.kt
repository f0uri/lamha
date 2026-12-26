package com.lamha.app.data

data class Reel(
    val bvid: String,
    val cid: Long = 0L,
    val title: String,
    val author: String,
    val avatar: String?,
    val cover: String,
    val durationSec: Int,
    val likeCount: Long = 0L,
    val shareCount: Long = 0L,
    val portrait: Boolean = true,
    val playUrl: String? = null,
    val playUrls: List<String> = emptyList(),
    val playError: String? = null,
)

enum class Feed(val rid: Int?) {
    FOR_YOU(null),
    ANIME(1),
    DONGHUA(167),
    MEMES(119),
    DANCE(129),
    FILM(181),
    FOOD(211),
    GAMES(4);
}

fun compactCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(java.util.Locale.US, "%.1fK", n / 1_000.0)
    n > 0 -> n.toString()
    else -> ""
}
