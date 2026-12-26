package com.lamha.app.ui

import android.content.Intent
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
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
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
import com.lamha.app.util.Sound

/**
 * Chips that actually return vertical short video. 国创 (167) is left out on purpose:
 * three pages of that partition came back with no portrait video at all, so a chip for it
 * would open an empty feed.
 */
private val CHIPS = listOf(
    Feed.FOR_YOU, Feed.ANIME, Feed.MEMES, Feed.DANCE, Feed.FILM, Feed.FOOD, Feed.GAMES
)

private fun labelOf(feed: Feed): Int = when (feed) {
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

private fun buildPlayer(context: android.content.Context): ExoPlayer {
    val ok = BiliApi.defaultClient()
    val httpFactory = OkHttpDataSource.Factory(ok).setDefaultRequestProperties(
        mapOf("Referer" to BiliApi.REFERER, "User-Agent" to BiliApi.UA)
    )
    val dsFactory = DefaultDataSource.Factory(context, httpFactory)
    return ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
        .build()
        .apply { repeatMode = Player.REPEAT_MODE_ONE }
}

@Composable
fun FeedScreen(vm: FeedViewModel = viewModel()) {
    val context = LocalContext.current
    val player = remember { buildPlayer(context) }
    DisposableEffect(Unit) { onDispose { player.release() } }

    val pagerState = rememberPagerState(pageCount = { vm.items.size })

    LaunchedEffect(vm.feed) {
        if (vm.items.isEmpty()) pagerState.scrollToPage(0)
    }
    LaunchedEffect(pagerState.currentPage, vm.items.size) {
        if (vm.items.isNotEmpty() && pagerState.currentPage >= vm.items.size - 2) vm.loadMore()
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        WashBackground()

        if (vm.items.isNotEmpty()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                key = { index -> vm.items.getOrNull(index)?.bvid ?: index }
            ) { index ->
                val reel = vm.items.getOrNull(index) ?: return@HorizontalPager
                ReelPage(
                    reel = reel,
                    active = pagerState.currentPage == index,
                    player = player,
                    resolve = { vm.resolve(it) }
                )
            }
        }

        when (val s = vm.state) {
            is LoadState.Loading -> if (vm.items.isEmpty()) LoadingState()
            is LoadState.Failed -> if (vm.items.isEmpty()) ErrorState(onRetry = vm::retry)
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

@Composable
private fun ReelPage(
    reel: Reel,
    active: Boolean,
    player: ExoPlayer,
    resolve: suspend (Reel) -> Pair<Reel?, String?>
) {
    val context = LocalContext.current
    var resolved by remember(reel.bvid) { mutableStateOf(reel) }
    var error by remember(reel.bvid) { mutableStateOf<String?>(null) }
    var attempt by remember(reel.bvid) { mutableIntStateOf(0) }
    var saved by remember(reel.bvid) { mutableStateOf(Downloads.saved[reel.bvid] == true) }
    var liked by remember(reel.bvid) { mutableStateOf(false) }

    LaunchedEffect(reel.bvid) {
        if (reel.playUrl == null) {
            val (ready, problem) = resolve(reel)
            if (problem != null) error = problem
            if (ready != null) resolved = ready
        }
    }

    // If a mirror refuses the media, try the next one before giving up, and say why if all fail.
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                val next = attempt + 1
                if (next < resolved.playUrls.size) {
                    attempt = next
                } else {
                    error = e.errorCodeName + (e.message?.let { ": " + it.take(90) } ?: "")
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(active, resolved.playUrls, attempt) {
        val url = resolved.playUrls.getOrNull(attempt)
        if (active && url != null) {
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.playWhenReady = true
        } else if (!active) {
            player.pause()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = reel.cover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        if (active) {
            var view: PlayerView? = null
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        this.player = player
                    }.also { view = it }
                },
                modifier = Modifier.fillMaxSize()
            )
            DisposableEffect(Unit) {
                onDispose { view?.player = null }
            }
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
            error?.let { message ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = message,
                    color = Color(0xFFFF6B6B),
                    fontSize = 10.sp,
                    maxLines = 3,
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
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "https://www.bilibili.com/video/${reel.bvid}")
                    }
                    context.startActivity(Intent.createChooser(send, null))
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
                        val url = resolved.playUrls.firstOrNull()
                        if (url != null) {
                            Downloads.start(reel.bvid)
                            DownloadService.enqueue(context, url, reel.title, reel.bvid)
                        } else {
                            error = "no source to download"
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
private fun ErrorState(onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.error_title),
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
