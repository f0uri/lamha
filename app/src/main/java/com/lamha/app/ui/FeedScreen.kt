package com.lamha.app.ui

import android.content.ClipData
import android.content.Intent
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.lamha.app.R
import com.lamha.app.data.BiliApi
import com.lamha.app.data.Feed
import com.lamha.app.data.Reel
import com.lamha.app.data.compactCount
import com.lamha.app.download.DownloadService
import com.lamha.app.download.Downloads
import com.lamha.app.util.Haptics
import com.lamha.app.util.Share
import com.lamha.app.util.Sound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Chips that actually return vertical short video. 国创 (167) is left out on purpose:
 * three pages of that partition came back with no portrait video at all, so a chip for it
 * would open an empty feed.
 */
private val CHIPS = listOf(
    Feed.ARABIC, Feed.FOR_YOU, Feed.ANIME, Feed.MEMES, Feed.DANCE, Feed.FILM, Feed.FOOD, Feed.GAMES
)

private fun labelOf(feed: Feed): Int = when (feed) {
    Feed.ARABIC -> R.string.feed_arabic
    Feed.FOR_YOU -> R.string.feed_for_you
    Feed.ANIME -> R.string.cat_anime
    Feed.DONGHUA -> R.string.cat_donghua
    Feed.MEMES -> R.string.cat_memes
    Feed.DANCE -> R.string.cat_dance
    Feed.FILM -> R.string.cat_film
    Feed.FOOD -> R.string.cat_food
    Feed.GAMES -> R.string.cat_games
}

@Composable
private fun Modifier.tap(onClick: () -> Unit): Modifier {
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    return this.clickable(interactionSource = source, indication = null) {
        Haptics.tap(view)
        Sound.click()
        onClick()
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun buildPlayer(context: android.content.Context): ExoPlayer {
    val ok = BiliApi.mediaClient
    val httpFactory = OkHttpDataSource.Factory(ok).setDefaultRequestProperties(
        mapOf("Referer" to BiliApi.REFERER, "User-Agent" to BiliApi.UA)
    )
    val dsFactory = DefaultDataSource.Factory(context, httpFactory)
    return ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
        .build()
        .apply { repeatMode = Player.REPEAT_MODE_ONE }
}

/** Plain words for what the player is doing, so a still picture always comes with a reason. */
private fun playerState(p: Player): String {
    val name = when (p.playbackState) {
        Player.STATE_IDLE -> "idle"
        Player.STATE_BUFFERING -> "buffering"
        Player.STATE_READY -> "ready"
        Player.STATE_ENDED -> "ended"
        else -> "state " + p.playbackState
    }
    return "stopped: $name, playWhenReady=${p.playWhenReady}, " +
        "position ${p.currentPosition} ms, buffered ${p.bufferedPosition} ms"
}

@Composable
fun FeedScreen(vm: FeedViewModel = viewModel()) {
    val context = LocalContext.current
    val player = remember { buildPlayer(context).also { Playback.player = it } }
    DisposableEffect(Unit) {
        onDispose {
            Playback.player = null
            player.release()
        }
    }

    val pagerState = rememberPagerState(pageCount = { vm.items.size })
    val current = vm.items.getOrNull(pagerState.currentPage)
    val liveReel = rememberUpdatedState(current)

    var attempt by remember(current?.bvid) { mutableIntStateOf(0) }
    var failure by remember(current?.bvid) { mutableStateOf<String?>(null) }
    var firstFrame by remember(current?.bvid) { mutableStateOf(false) }
    var stallNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.feed) {
        if (vm.items.isEmpty()) pagerState.scrollToPage(0)
    }
    LaunchedEffect(pagerState.currentPage, vm.items.size) {
        if (vm.items.isNotEmpty() && pagerState.currentPage >= vm.items.size - 2) vm.loadMore()
    }

    // Resolve the reel on screen first, then its neighbours, so a swipe never waits on the network.
    LaunchedEffect(current?.bvid, vm.items.size) {
        val at = pagerState.currentPage
        for (i in intArrayOf(at, at + 1, at - 1)) {
            val reel = vm.items.getOrNull(i) ?: continue
            if (reel.playUrls.isEmpty()) vm.resolve(reel)
        }
    }

    // One owner for the player, driven by the current page. Pages never touch playback: a page that
    // paused the shared player is what froze the feed in v47.
    DisposableEffect(player, current?.bvid) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrame = true
            }

            override fun onPlayerError(e: PlaybackException) {
                val urls = liveReel.value?.playUrls.orEmpty()
                if (attempt + 1 < urls.size) {
                    attempt += 1
                } else {
                    failure = e.errorCodeName + (e.message?.let { ": " + it.take(90) } ?: "")
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, current?.bvid, current?.playUrls, attempt) {
        val url = current?.playUrls?.getOrNull(attempt)
        if (url == null) {
            player.pause()
            player.clearMediaItems()
        } else {
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.playWhenReady = true
        }
    }

    // If the picture stops or never arrives, say why. A still frame must never be a mystery again.
    LaunchedEffect(player, current?.bvid) {
        var last = -1L
        var still = 0
        while (true) {
            delay(600)
            val pos = player.currentPosition
            val wanted = liveReel.value?.playUrls?.isNotEmpty() == true
            when {
                !wanted -> {
                    still = 0
                    stallNote = null
                }
                player.isPlaying && pos != last -> {
                    still = 0
                    stallNote =
                        if (pos > 1500 && !firstFrame) "playing, no picture: first frame never rendered"
                        else null
                }
                else -> {
                    still += 1
                    if (still >= 4) stallNote = playerState(player)
                }
            }
            last = pos
        }
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        WashBackground()

        // The one video surface for the whole feed. It is mounted before any media item exists and
        // never swapped, so the player always has a surface to render into. A TextureView draws in
        // normal view order, which is why the pages and their controls sit above it.
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.view_player, null) as PlayerView).apply {
                    useController = false
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (vm.items.isNotEmpty()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                key = { index -> vm.items.getOrNull(index)?.bvid ?: index }
            ) { index ->
                val reel = vm.items.getOrNull(index) ?: return@HorizontalPager
                val active = pagerState.currentPage == index
                ReelPage(
                    reel = reel,
                    showCover = !(active && firstFrame),
                    note = if (active) failure ?: stallNote else null,
                    hint = if (active && vm.exhausted && index == vm.items.lastIndex) {
                        stringResource(R.string.end_of_feed)
                    } else {
                        null
                    }
                )
            }
        }

        when (val s = vm.state) {
            is LoadState.Loading -> if (vm.items.isEmpty()) LoadingState()
            is LoadState.Failed ->
                if (vm.items.isEmpty()) ErrorState(down = vm.sourceDown, onRetry = vm::retry)
            is LoadState.Empty -> EmptyState()
            is LoadState.Ready -> {}
        }

        TopArea(current = vm.feed, onSelect = vm::select)
    }
}

@Composable
private fun TopArea(current: Feed, onSelect: (Feed) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 4.dp)
    ) {
        Text(
            text = stringResource(R.string.wordmark),
            color = TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 18.dp, bottom = 8.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(CHIPS.size) { i ->
                val feed = CHIPS[i]
                Chip(
                    label = stringResource(labelOf(feed)),
                    selected = feed == current,
                    onClick = { onSelect(feed) }
                )
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(30.dp)
    GlassSurface(
        modifier = Modifier.height(30.dp).tap(onClick),
        radius = 30.dp,
        tint = if (selected) Accent else Color.White
    ) {
        Box(
            Modifier
                .then(if (selected) Modifier.border(1.dp, Accent.copy(alpha = 0.55f), shape) else Modifier)
                .padding(horizontal = 13.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Accent else TextPrimary,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
            )
        }
    }
}

/**
 * One page of the feed: the cover while the reel loads, then the caption and the controls. It owns
 * no player and no surface, so nothing here can start, stop or steal playback.
 */
@Composable
private fun ReelPage(
    reel: Reel,
    showCover: Boolean,
    note: String?,
    hint: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember(reel.bvid) { mutableStateOf(Downloads.saved[reel.bvid] == true) }
    var liked by remember(reel.bvid) { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        if (showCover) {
            AsyncImage(
                model = reel.cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xD905070A), Color(0x0005070A))
                    )
                )
        )

        Box(
            Modifier
                .fillMaxWidth()
                .height(280.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0x0005070A), Color(0xC705070A))
                    )
                )
        )

        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 18.dp, end = 84.dp, bottom = 40.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = reel.avatar,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(0x26FFFFFF))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = reel.author,
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = reel.title,
                color = TextPrimary.copy(alpha = 0.97f),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            note?.let { message ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = message,
                    color = Color(0xFFFF6B6B),
                    fontSize = 10.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            hint?.let { message ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = message,
                    color = TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 44.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            RailButton(
                iconRes = if (liked) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                label = compactCount(reel.likeCount + if (liked) 1 else 0),
                tint = if (liked) Accent else TextPrimary,
                onClick = { liked = !liked }
            )
            RailButton(
                iconRes = R.drawable.ic_share,
                label = compactCount(reel.shareCount),
                tint = TextPrimary,
                onClick = {
                    // The sheet can show a title and a thumbnail for shared text from Android 10, which
                    // is what makes the item recognisable. The cover is fetched off the main thread and
                    // a failure simply shares the link alone.
                    scope.launch {
                        val thumb = withContext(Dispatchers.IO) { Share.thumbnail(context, reel) }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                reel.webUrl.ifBlank { "https://www.bilibili.com/video/${reel.bvid}" }
                            )
                            putExtra(Intent.EXTRA_TITLE, reel.title)
                            if (thumb != null) {
                                clipData = ClipData.newRawUri(reel.title, thumb)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        }
                        context.startActivity(Intent.createChooser(send, null))
                    }
                }
            )
            RailButton(
                iconRes = R.drawable.ic_bookmark,
                label = if (saved) stringResource(R.string.saved_label) else "",
                tint = if (saved) Accent else TextPrimary,
                onClick = { saved = !saved }
            )
            RailButton(
                iconRes = R.drawable.ic_download,
                label = "",
                tint = TextPrimary,
                progress = Downloads.progress[reel.bvid],
                onClick = {
                    if (Downloads.progress[reel.bvid] == null && !saved) {
                        val url = reel.playUrls.firstOrNull()
                        if (url != null) {
                            Downloads.start(reel.bvid)
                            DownloadService.enqueue(context, url, reel.title, reel.bvid)
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun RailButton(
    iconRes: Int,
    label: String,
    tint: Color,
    progress: Float? = null,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            GlassSurface(
                modifier = Modifier.size(42.dp).clip(CircleShape).tap(onClick),
                radius = 30.dp,
                tint = Color.White
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Image(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (progress != null) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(46.dp),
                    color = Accent,
                    strokeWidth = 1.5.dp,
                    trackColor = Color(0x33FFFFFF)
                )
            }
        }
        if (label.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(text = label, color = TextTertiary, fontSize = 9.sp, maxLines = 1)
        }
    }
}

@Composable
private fun LoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            color = TextTertiary,
            strokeWidth = 1.5.dp
        )
    }
}

@Composable
private fun ErrorState(down: Boolean, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(if (down) R.string.source_down else R.string.error_title),
                color = TextSecondary,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))
            GlassSurface(
                modifier = Modifier.height(30.dp).tap(onRetry),
                radius = 30.dp
            ) {
                Box(
                    Modifier.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.error_retry),
                        color = TextPrimary,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.empty_title),
            color = TextTertiary,
            fontSize = 12.sp
        )
    }
}
