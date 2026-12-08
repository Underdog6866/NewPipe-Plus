package org.schabi.newpipe.local.subscription

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.xwray.groupie.Group
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.processors.BehaviorProcessor
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.account.AccountHelper
import org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor
import org.schabi.newpipe.info_list.ItemViewMode
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.subscription.item.ChannelItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardItem
import org.schabi.newpipe.util.DEFAULT_THROTTLE_TIMEOUT
import org.schabi.newpipe.util.ThemeHelper.getItemViewMode

class SubscriptionViewModel(application: Application) : AndroidViewModel(application) {
    private var feedDatabaseManager: FeedDatabaseManager = FeedDatabaseManager(application)
    private var subscriptionManager = SubscriptionManager(application)
    private val disposables = CompositeDisposable()

    // true -> list view, false -> grid view
    private val listViewMode = BehaviorProcessor.createDefault(
        !shouldUseGridForSubscription(application)
    )
    private val listViewModeFlowable = listViewMode.distinctUntilChanged()

    private val mutableStateLiveData = MutableLiveData<SubscriptionState>()
    private val mutableFeedGroupsLiveData = MutableLiveData<Pair<List<Group>, Boolean>>()
    val stateLiveData: LiveData<SubscriptionState> = mutableStateLiveData
    val feedGroupsLiveData: LiveData<Pair<List<Group>, Boolean>> = mutableFeedGroupsLiveData

    private var feedGroupItemsDisposable = Flowable
        .combineLatest(
            feedDatabaseManager.groups(),
            listViewModeFlowable,
            ::Pair
        )
        .throttleLatest(DEFAULT_THROTTLE_TIMEOUT, TimeUnit.MILLISECONDS)
        .map { (feedGroups, listViewMode) ->
            Pair(
                feedGroups.map(if (listViewMode) ::FeedGroupCardItem else ::FeedGroupCardGridItem),
                listViewMode
            )
        }
        .subscribeOn(Schedulers.io())
        .subscribe(
            { mutableFeedGroupsLiveData.postValue(it) },
            { mutableStateLiveData.postValue(SubscriptionState.ErrorState(it)) }
        )

    private var stateItemsDisposable = subscriptionManager.subscriptions()
        .throttleLatest(DEFAULT_THROTTLE_TIMEOUT, TimeUnit.MILLISECONDS)
        .map { it.map { entity -> ChannelItem(entity.toChannelInfoItem(), entity.uid, ChannelItem.ItemVersion.MINI) } }
        .subscribeOn(Schedulers.io())
        .subscribe(
            { mutableStateLiveData.postValue(SubscriptionState.LoadedState(it)) },
            { mutableStateLiveData.postValue(SubscriptionState.ErrorState(it)) }
        )

    override fun onCleared() {
        super.onCleared()
        stateItemsDisposable.dispose()
        feedGroupItemsDisposable.dispose()
        disposables.dispose()
    }

    private var cachedMixedFeedItems: List<org.schabi.newpipe.extractor.stream.StreamInfoItem>? = null

    @JvmOverloads
    fun getMixedFeedItems(forceRefresh: Boolean = false): io.reactivex.rxjava3.core.Single<List<org.schabi.newpipe.extractor.stream.StreamInfoItem>> {
        val cached = cachedMixedFeedItems
        if (!forceRefresh && cached != null && cached.isNotEmpty()) {
            return io.reactivex.rxjava3.core.Single.just(cached)
        }

        if (AccountHelper.isYoutubeLoggedIn()) {
            return YoutubeAuthenticatedExtractor.getSubscriptions()
                .doOnSuccess { items -> cachedMixedFeedItems = items }
        }

        return feedDatabaseManager.getStreams(
            groupId = org.schabi.newpipe.database.feed.model.FeedGroupEntity.GROUP_ALL_ID,
            includePlayedStreams = true,
            includePartiallyPlayedStreams = true,
            includeFutureStreams = true
        ).map { list -> list.map { it.stream.toStreamInfoItem() } }
            .switchIfEmpty(io.reactivex.rxjava3.core.Single.just(emptyList()))
            .subscribeOn(Schedulers.io())
    }

    @JvmOverloads
    fun downloadAccountSubscriptions(
        onSuccess: ((Int) -> Unit)? = null,
        onError: ((Throwable) -> Unit)? = null
    ) {
        if (!AccountHelper.isYoutubeLoggedIn()) {
            onError?.invoke(IllegalStateException("User is not logged in to YouTube"))
            return
        }

        val disposable = YoutubeAuthenticatedExtractor.getAccountSubscriptions()
            .flatMapCompletable { entities ->
                subscriptionManager.upsertSubscriptions(entities)
                    .andThen(
                        io.reactivex.rxjava3.core.Completable.fromAction {
                            onSuccess?.invoke(entities.size)
                        }
                    )
            }
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(
                { },
                { err -> onError?.invoke(err) }
            )
        disposables.add(disposable)
    }

    fun setListViewMode(newListViewMode: Boolean) {
        listViewMode.onNext(newListViewMode)
    }

    fun getListViewMode(): Boolean {
        return listViewMode.value ?: true
    }

    sealed class SubscriptionState {
        data class LoadedState(val subscriptions: List<Group>) : SubscriptionState()
        data class ErrorState(val error: Throwable? = null) : SubscriptionState()
    }

    companion object {

        /**
         * Returns whether to use GridLayout mode for Subscription Fragment.
         *
         * ### Current mapping:
         *
         *  | ItemViewMode | ItemVersion | Span count |
         *  |---|---|---|
         *  | AUTO | MINI | 1 |
         *  | LIST | MINI | 1 |
         *  | CARD | GRID | > 1 (ThemeHelper defined) |
         *  | GRID | GRID | > 1 (ThemeHelper defined) |
         *
         *  @see [SubscriptionViewModel.shouldUseGridForSubscription] to modify Layout Manager
         */
        fun shouldUseGridForSubscription(context: Context): Boolean {
            val itemViewMode = getItemViewMode(context)
            return itemViewMode == ItemViewMode.GRID || itemViewMode == ItemViewMode.CARD
        }
    }
}
