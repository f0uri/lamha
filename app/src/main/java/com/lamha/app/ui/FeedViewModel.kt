package com.lamha.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lamha.app.data.BiliApi
import com.lamha.app.data.Feed
import com.lamha.app.data.Reel
import com.lamha.app.data.TikApi
import kotlinx.coroutines.launch

sealed interface LoadState {
    data object Loading : LoadState
    data object Ready : LoadState
    data object Empty : LoadState
    data class Failed(val message: String) : LoadState
}

class FeedViewModel(app: Application) : AndroidViewModel(app) {

    private val api = BiliApi(BiliApi.defaultClient())
    private val tik = TikApi(BiliApi.defaultClient())

    var feed by mutableStateOf(Feed.FOR_YOU)
        private set
    var items by mutableStateOf<List<Reel>>(emptyList())
        private set
    var state by mutableStateOf<LoadState>(LoadState.Loading)
        private set

    /** True once there is nothing left to fetch, so the last reel can say so instead of just ending. */
    var exhausted by mutableStateOf(false)
        private set

    /** True when the Arabic source refused us: a third party being down, not a broken app. */
    var sourceDown by mutableStateOf(false)
        private set

    private var page = 0
    private var loading = false
    private var tikTag = 0
    private var tikCursor = 0L
    private var tikPages = 0

    init {
        load(reset = true)
    }

    fun select(next: Feed) {
        if (next == feed) return
        feed = next
        load(reset = true)
    }

    fun retry() = load(reset = items.isEmpty())

    fun loadMore() {
        if (loading || exhausted) return
        load(reset = false)
    }

    private fun append(batch: List<Reel>): Int {
        val fresh = batch.filter { r -> items.none { it.bvid == r.bvid } }
        if (fresh.isEmpty()) return 0
        items = items + fresh
        state = LoadState.Ready
        return fresh.size
    }

    fun load(reset: Boolean) {
        if (loading) return
        if (!reset && exhausted) return
        loading = true
        if (reset) {
            page = 0
            items = emptyList()
            state = LoadState.Loading
            exhausted = false
            sourceDown = false
            tikTag = 0
            tikCursor = 0L
            tikPages = 0
        }
        val target = feed
        viewModelScope.launch {
            try {
                if (target == Feed.FOR_YOU) {
                    // The story feed hands out four videos per page, so filling the screen takes a few
                    // pages. Each page is published as it arrives, so the first reels show immediately.
                    var added = 0
                    var dry = 0
                    var guard = 0
                    while (added < 10 && dry < 2 && guard < 10) {
                        page += 1
                        guard += 1
                        val batch = api.forYou(page)
                        if (batch.isEmpty()) dry += 1 else dry = 0
                        added += append(batch)
                    }
                    exhausted = dry >= 2
                } else if (target == Feed.ARABIC) {
                    // TikTok through tikwm: twelve per call, cursor paging, three pages per hashtag
                    // before moving on so the feed is not one single tag for ever. This source never
                    // runs out, so it is never marked exhausted.
                    var added = 0
                    var guard = 0
                    while (added < 10 && guard < 4) {
                        guard += 1
                        val tag = TikApi.TAGS[tikTag % TikApi.TAGS.size]
                        val page = tik.feed(tag, tikCursor)
                        if (page.problem != null) {
                            sourceDown = true
                            break
                        }
                        added += append(page.reels)
                        tikCursor = page.cursor
                        tikPages += 1
                        if (!page.hasMore || tikPages >= 3) {
                            tikTag = (tikTag + 1) % TikApi.TAGS.size
                            tikCursor = 0L
                            tikPages = 0
                        }
                    }
                } else {
                    // A region ranking is the whole category in one response: ask once, keep all of it.
                    page += 1
                    append(api.region(target))
                    exhausted = true
                }
                if (target != feed) return@launch
                state = when {
                    items.isNotEmpty() -> LoadState.Ready
                    sourceDown -> LoadState.Failed("source")
                    else -> LoadState.Empty
                }
            } catch (e: Exception) {
                if (target != feed) return@launch
                state = if (items.isEmpty()) LoadState.Failed(e.message ?: "") else LoadState.Ready
            } finally {
                loading = false
            }
        }
    }

    suspend fun resolve(reel: Reel): Pair<Reel?, String?> {
        if (reel.playUrl != null) return reel to null
        return try {
            val source = api.resolvePlay(reel)
            if (source.urls.isEmpty()) return null to (source.error ?: "no playable source")
            val updated = reel.copy(playUrl = source.urls.first(), playUrls = source.urls)
            val at = items.indexOfFirst { it.bvid == updated.bvid }
            if (at >= 0) {
                val copy = items.toMutableList()
                copy[at] = updated
                items = copy
            }
            updated to null
        } catch (e: Exception) {
            null to (e.message ?: e.javaClass.simpleName)
        }
    }
}
