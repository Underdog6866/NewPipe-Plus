package org.schabi.newpipe.worker

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.schabi.newpipe.account.AccountHelper
import org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.util.ExtractorHelper

class YoutubeHistorySyncWorker(context: Context, workerParams: WorkerParameters) :
    Worker(context, workerParams) {

    override fun doWork(): Result {
        Log.d(TAG, "Syncing YouTube watch history...")

        if (!AccountHelper.isYoutubeLoggedIn()) {
            Log.d(TAG, "User not logged in to YouTube, skipping background sync")
            return Result.success()
        }

        try {
            val recordManager = HistoryRecordManager(applicationContext)
            val historyEntries = recordManager.getStreamHistorySortedById().blockingFirst()

            for (entry in historyEntries.take(10)) {
                try {
                    val info = ExtractorHelper.getStreamInfo(
                        entry.streamEntity.serviceId,
                        entry.streamEntity.url,
                        false
                    ).blockingGet()
                    YoutubeAuthenticatedExtractor.updateWatchHistory(info).blockingGet()
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync entry ${entry.streamEntity.url}", e)
                }
            }
            Log.d(TAG, "Completed watch history sync")
            return Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error in YoutubeHistorySyncWorker", e)
            return Result.retry()
        }
    }

    companion object {
        private const val TAG = "YoutubeHistorySyncWorker"
    }
}
