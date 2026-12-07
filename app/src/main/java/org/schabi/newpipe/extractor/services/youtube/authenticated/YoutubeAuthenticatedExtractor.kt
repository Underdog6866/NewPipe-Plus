package org.schabi.newpipe.extractor.services.youtube.authenticated

import io.reactivex.rxjava3.core.Single
import org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor.HomeFeedResult
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Authenticated extractor for YouTube services.
 * Delegates to [org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor].
 */
object YoutubeAuthenticatedExtractor {

    @JvmStatic
    fun updateWatchHistory(info: StreamInfo): Single<Unit> {
        return org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor.updateWatchHistory(info)
    }

    @JvmStatic
    @JvmOverloads
    fun getHomeFeed(continuationToken: String? = null): Single<HomeFeedResult> {
        return org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor.getHomeFeed(continuationToken)
    }

    @JvmStatic
    fun getSubscriptions(): Single<List<StreamInfoItem>> {
        return org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor.getSubscriptions()
    }

    @JvmStatic
    fun getWatchHistory(): Single<List<StreamInfoItem>> {
        return org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor.getWatchHistory()
    }
}
