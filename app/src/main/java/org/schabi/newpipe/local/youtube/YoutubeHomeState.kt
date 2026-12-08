package org.schabi.newpipe.local.youtube

import androidx.annotation.StringRes
import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.stream.StreamInfoItem

sealed class YoutubeHomeState {
    data class ProgressState(
        val currentProgress: Int = -1,
        val maxProgress: Int = -1,
        @StringRes val progressMessage: Int = 0
    ) : YoutubeHomeState()

    data class LoadedState(
        val items: List<StreamInfoItem>,
        val oldestUpdate: OffsetDateTime?,
        val notLoadedCount: Long,
        val itemsErrors: List<Throwable>,
        val isLoadingMore: Boolean = false
    ) : YoutubeHomeState()

    data class ErrorState(
        val error: Throwable? = null
    ) : YoutubeHomeState()
}
