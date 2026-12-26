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
import kotlinx.coroutines.launch

sealed interface LoadState {
    data object Loading : LoadState
    data object Ready : LoadState
    data object Empty : LoadState
    data class Failed(val message: String) : LoadState
}

class FeedViewModel(app: Application) : AndroidViewModel(app) {

    private val api = BiliApi(BiliApi.defaultClient())

    var feed by mutableStateOf(Feed.FOR_YOU)
        private set
    var items by mutableStateOf<List<Reel>>(emptyList())
        private set
    var state by mutableStateOf<LoadState>(LoadState.Loading)
        private set

    private var page = 0
    private var loading = false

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
        if (loading) return
        if (state is LoadState.Empty || state is LoadState.Failed) return
        load(reset = false)
    }

    fun load(reset: Boolean) {
        if (loading) return
        loading = true
        if (reset) {
            page = 0
            items = emptyList()
            state = LoadState.Loading
        }
        val target = feed
        viewModelScope.launch {
            try {
                val collected = ArrayList<Reel>()
                var attempts = 0
                var dry = 0
                while (collected.size < 5 && attempts < 6 && dry < 2) {
                    page += 1
                    attempts += 1
                    val batch = if (target == Feed.FOR_YOU) api.forYou(page) else api.partition(target, page)
                    if (batch.isEmpty()) dry += 1 else dry = 0
                    for (r in batch) {
                        if (target != Feed.FOR_YOU && !r.portrait) continue
                        if (items.any { it.bvid == r.bvid } || collected.any { it.bvid == r.bvid }) continue
                        collected.add(r)
                    }
                }
                if (target != feed) return@launch
                if (collected.isEmpty()) {
                    state = if (items.isEmpty()) LoadState.Empty else LoadState.Ready
                } else {
                    items = items + collected
                    state = LoadState.Ready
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
