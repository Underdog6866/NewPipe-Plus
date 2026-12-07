package org.schabi.newpipe.local.youtube

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.reactivex.rxjava3.disposables.CompositeDisposable
import org.schabi.newpipe.account.AccountHelper
import org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.util.ExtractorHelper

class YoutubeHomeViewModel(application: Application) : AndroidViewModel(application) {

    enum class FeedType {
        RECOMMENDATIONS,
        SUBSCRIPTIONS,
        HISTORY
    }

    private val _state = MutableLiveData<YoutubeHomeState>()
    val state: LiveData<YoutubeHomeState> = _state

    private var currentFeedType = FeedType.RECOMMENDATIONS
    private val disposables = CompositeDisposable()

    private val loadedItems = mutableListOf<StreamInfoItem>()
    private var currentContinuationToken: String? = null
    private var isLoadingMore = false

    fun setFeedType(feedType: FeedType) {
        currentFeedType = feedType
        loadContent()
    }

    fun getCurrentFeedType(): FeedType = currentFeedType

    fun loadContent() {
        _state.value = YoutubeHomeState.ProgressState()
        loadedItems.clear()
        currentContinuationToken = null
        isLoadingMore = false

        val serviceId = ServiceList.YouTube.serviceId
        val service = NewPipe.getService(serviceId)

        if (currentFeedType == FeedType.RECOMMENDATIONS) {
            disposables.add(
                YoutubeAuthenticatedExtractor.getHomeFeed(null)
                    .subscribe({ result ->
                        loadedItems.addAll(result.items)
                        currentContinuationToken = result.continuationToken
                        _state.postValue(
                            YoutubeHomeState.LoadedState(
                                items = ArrayList(loadedItems),
                                oldestUpdate = null,
                                notLoadedCount = 0,
                                itemsErrors = emptyList()
                            )
                        )
                    }, { _ ->
                        loadTrendingKiosk(serviceId, service)
                    })
            )
        } else if (AccountHelper.isYoutubeLoggedIn()) {
            val singleCall = when (currentFeedType) {
                FeedType.RECOMMENDATIONS -> YoutubeAuthenticatedExtractor.getHomeFeed(null).map { it.items }
                FeedType.SUBSCRIPTIONS -> YoutubeAuthenticatedExtractor.getSubscriptions()
                FeedType.HISTORY -> YoutubeAuthenticatedExtractor.getWatchHistory()
            }

            disposables.add(
                singleCall.subscribe({ items ->
                    loadedItems.addAll(items)
                    _state.postValue(
                        YoutubeHomeState.LoadedState(
                            items = ArrayList(loadedItems),
                            oldestUpdate = null,
                            notLoadedCount = 0,
                            itemsErrors = emptyList()
                        )
                    )
                }, { error ->
                    _state.postValue(YoutubeHomeState.ErrorState(error))
                })
            )
        } else {
            _state.postValue(
                YoutubeHomeState.LoadedState(
                    items = emptyList(),
                    oldestUpdate = null,
                    notLoadedCount = 0,
                    itemsErrors = emptyList()
                )
            )
        }
    }

    fun loadMoreContent() {
        if (isLoadingMore || currentFeedType != FeedType.RECOMMENDATIONS) return
        val token = currentContinuationToken ?: return
        if (token.isEmpty()) return

        isLoadingMore = true
        disposables.add(
            YoutubeAuthenticatedExtractor.getHomeFeed(token)
                .subscribe({ result ->
                    isLoadingMore = false
                    val newItems = result.items.filter { newItem -> loadedItems.none { it.url == newItem.url } }
                    loadedItems.addAll(newItems)
                    currentContinuationToken = result.continuationToken
                    _state.postValue(
                        YoutubeHomeState.LoadedState(
                            items = ArrayList(loadedItems),
                            oldestUpdate = null,
                            notLoadedCount = 0,
                            itemsErrors = emptyList()
                        )
                    )
                }, { _ ->
                    isLoadingMore = false
                })
        )
    }

    private fun loadTrendingKiosk(serviceId: Int, service: org.schabi.newpipe.extractor.StreamingService) {
        val defaultKioskId = service.kioskList.defaultKioskId
        val url = service.kioskList.getListLinkHandlerFactoryByType(defaultKioskId)
            .fromId(defaultKioskId).url

        disposables.add(
            ExtractorHelper.getKioskInfo(serviceId, url, true)
                .map { kioskInfo ->
                    @Suppress("UNCHECKED_CAST")
                    val items = kioskInfo.relatedItems as List<StreamInfoItem>
                    loadedItems.addAll(items)
                    YoutubeHomeState.LoadedState(
                        items = ArrayList(loadedItems),
                        oldestUpdate = null,
                        notLoadedCount = 0,
                        itemsErrors = emptyList()
                    )
                }
                .subscribe({ state ->
                    _state.postValue(state)
                }, { error ->
                    _state.postValue(YoutubeHomeState.ErrorState(error))
                })
        )
    }

    override fun onCleared() {
        super.onCleared()
        disposables.clear()
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return YoutubeHomeViewModel(application) as T
        }
    }
}
