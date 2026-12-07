package org.schabi.newpipe.authenticated

import android.util.Log
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.net.URLEncoder
import java.util.Locale
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.account.AccountHelper
import org.schabi.newpipe.account.AccountManager
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * Dedicated component responsible for synchronizing YouTube account watch history
 * and real-time playback progress using YouTube InnerTube tracking endpoints.
 */
object YouTubeWatchHistoryTracker {

    private const val TAG = "YTWatchHistoryTracker"
    private const val YOUTUBE_BASE_URL = "https://www.youtube.com"
    private const val PROGRESS_REPORT_INTERVAL_MS = 10_000L // 10 seconds

    private fun logD(tag: String, msg: String) {
        try {
            Log.d(tag, msg)
        } catch (_: Throwable) {
            println("[$tag] D: $msg")
        }
    }

    private fun logW(tag: String, msg: String, tr: Throwable? = null) {
        try {
            Log.w(tag, msg, tr)
        } catch (_: Throwable) {
            println("[$tag] W: $msg ${tr ?: ""}")
        }
    }

    private fun logE(tag: String, msg: String, tr: Throwable? = null) {
        try {
            Log.e(tag, msg, tr)
        } catch (_: Throwable) {
            println("[$tag] E: $msg ${tr ?: ""}")
        }
    }

    enum class SessionState {
        IDLE,
        PLAYING,
        PAUSED,
        STOPPED,
        COMPLETED
    }

    data class TrackingUrls(
        val playbackUrl: String,
        val watchtimeUrl: String
    )

    private data class PlaybackSession(
        val videoId: String,
        val durationSec: Long,
        val cpn: String,
        val trackingUrls: TrackingUrls,
        var state: SessionState,
        var segmentStartTimeSec: Double,
        var segmentStartWallClockMs: Long,
        var lastMediaPositionSec: Double,
        var lastProgressReportMs: Long,
        val isPlaybackPingSent: AtomicBoolean = AtomicBoolean(false)
    )

    @Volatile
    private var currentSession: PlaybackSession? = null

    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "YouTubeWatchHistoryTracker-Worker")
    }

    private fun generateCpn(): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val random = Random()
        return (1..16).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    /**
     * Starts a new YouTube watch history tracking session for active playback.
     */
    @JvmStatic
    fun startSession(
        serviceId: Int,
        videoUrl: String?,
        videoId: String?,
        durationSec: Long,
        initialPositionMs: Long
    ) {
        if (serviceId != ServiceList.YouTube.serviceId) return
        val extractedId = videoId?.takeIf { it.isNotEmpty() }
            ?: videoUrl?.substringAfter("v=", "")?.substringBefore("&")?.takeIf { it.isNotEmpty() }
            ?: return

        if (!AccountHelper.isYoutubeLoggedIn()) {
            logD(TAG, "User not logged in to YouTube; skipping watch history session start")
            return
        }

        executor.execute {
            val existing = currentSession
            if (existing != null && existing.videoId == extractedId && (existing.state == SessionState.PLAYING || existing.state == SessionState.PAUSED)) {
                logD(TAG, "startSession: session for $extractedId is already active with cpn=${existing.cpn}, reusing active session")
                if (existing.state == SessionState.PAUSED) {
                    existing.state = SessionState.PLAYING
                    existing.segmentStartWallClockMs = System.currentTimeMillis()
                }
                return@execute
            }

            stopSessionInternal()

            val cpn = generateCpn()
            val initialPositionSec = (initialPositionMs.coerceAtLeast(0L) / 1000.0)
            val nowMs = System.currentTimeMillis()

            val trackingUrls = fetchTrackingUrls(extractedId)

            val session = PlaybackSession(
                videoId = extractedId,
                durationSec = if (durationSec > 0) durationSec else 0L,
                cpn = cpn,
                trackingUrls = trackingUrls,
                state = SessionState.PLAYING,
                segmentStartTimeSec = initialPositionSec,
                segmentStartWallClockMs = nowMs,
                lastMediaPositionSec = initialPositionSec,
                lastProgressReportMs = nowMs
            )

            currentSession = session
            logD(TAG, "Started tracking session for video $extractedId with cpn=$cpn")

            // Send initial playback ping
            sendStatsPing(
                session = session,
                url = session.trackingUrls.playbackUrl,
                cmtSec = initialPositionSec,
                stSec = initialPositionSec,
                etSec = initialPositionSec,
                rtSec = 0.0,
                state = "playing"
            )
            session.isPlaybackPingSent.set(true)

            // Send initial watchtime ping
            sendStatsPing(
                session = session,
                url = session.trackingUrls.watchtimeUrl,
                cmtSec = initialPositionSec,
                stSec = initialPositionSec,
                etSec = initialPositionSec,
                rtSec = 0.0,
                state = "playing"
            )
        }
    }

    /**
     * Reports periodic progress updates during playback.
     */
    @JvmStatic
    fun onProgress(currentPositionMs: Long) {
        val session = currentSession ?: return
        if (session.state != SessionState.PLAYING) return

        val nowMs = System.currentTimeMillis()
        if (nowMs - session.lastProgressReportMs < PROGRESS_REPORT_INTERVAL_MS) return

        executor.execute {
            val s = currentSession ?: return@execute
            if (s.state != SessionState.PLAYING) return@execute

            val currentPosSec = currentPositionMs.coerceAtLeast(0L) / 1000.0
            val rtSec = ((System.currentTimeMillis() - s.segmentStartWallClockMs) / 1000.0).coerceAtLeast(0.0)

            sendStatsPing(
                session = s,
                url = s.trackingUrls.watchtimeUrl,
                cmtSec = currentPosSec,
                stSec = s.segmentStartTimeSec,
                etSec = currentPosSec,
                rtSec = rtSec,
                state = "playing"
            )

            s.segmentStartTimeSec = currentPosSec
            s.segmentStartWallClockMs = System.currentTimeMillis()
            s.lastMediaPositionSec = currentPosSec
            s.lastProgressReportMs = System.currentTimeMillis()
        }
    }

    /**
     * Handles playback pause event.
     */
    @JvmStatic
    fun onPause(currentPositionMs: Long) {
        val session = currentSession ?: return
        executor.execute {
            val s = currentSession ?: return@execute
            if (s.state == SessionState.PAUSED || s.state == SessionState.COMPLETED) return@execute

            val currentPosSec = currentPositionMs.coerceAtLeast(0L) / 1000.0
            val rtSec = ((System.currentTimeMillis() - s.segmentStartWallClockMs) / 1000.0).coerceAtLeast(0.0)

            sendStatsPing(
                session = s,
                url = s.trackingUrls.watchtimeUrl,
                cmtSec = currentPosSec,
                stSec = s.segmentStartTimeSec,
                etSec = currentPosSec,
                rtSec = rtSec,
                state = "paused"
            )

            s.state = SessionState.PAUSED
            s.lastMediaPositionSec = currentPosSec
        }
    }

    /**
     * Handles playback resume event.
     */
    @JvmStatic
    fun onResume(currentPositionMs: Long) {
        val session = currentSession ?: return
        executor.execute {
            val s = currentSession ?: return@execute
            if (s.state == SessionState.PLAYING) return@execute

            val currentPosSec = currentPositionMs.coerceAtLeast(0L) / 1000.0
            val nowMs = System.currentTimeMillis()

            s.segmentStartTimeSec = currentPosSec
            s.segmentStartWallClockMs = nowMs
            s.lastMediaPositionSec = currentPosSec
            s.lastProgressReportMs = nowMs
            s.state = SessionState.PLAYING

            sendStatsPing(
                session = s,
                url = s.trackingUrls.watchtimeUrl,
                cmtSec = currentPosSec,
                stSec = currentPosSec,
                etSec = currentPosSec,
                rtSec = 0.0,
                state = "playing"
            )
        }
    }

    /**
     * Handles playback seeking event.
     */
    @JvmStatic
    fun onSeek(fromPositionMs: Long, toPositionMs: Long) {
        val session = currentSession ?: return
        executor.execute {
            val s = currentSession ?: return@execute
            val fromSec = fromPositionMs.coerceAtLeast(0L) / 1000.0
            val toSec = toPositionMs.coerceAtLeast(0L) / 1000.0
            val rtSec = ((System.currentTimeMillis() - s.segmentStartWallClockMs) / 1000.0).coerceAtLeast(0.0)

            // Flush segment before seek
            sendStatsPing(
                session = s,
                url = s.trackingUrls.watchtimeUrl,
                cmtSec = fromSec,
                stSec = s.segmentStartTimeSec,
                etSec = fromSec,
                rtSec = rtSec,
                state = if (s.state == SessionState.PLAYING) "playing" else "paused"
            )

            // Reset segment to new position
            val nowMs = System.currentTimeMillis()
            s.segmentStartTimeSec = toSec
            s.segmentStartWallClockMs = nowMs
            s.lastMediaPositionSec = toSec
            s.lastProgressReportMs = nowMs

            sendStatsPing(
                session = s,
                url = s.trackingUrls.watchtimeUrl,
                cmtSec = toSec,
                stSec = toSec,
                etSec = toSec,
                rtSec = 0.0,
                state = if (s.state == SessionState.PLAYING) "playing" else "paused"
            )
        }
    }

    /**
     * Handles video completion event.
     */
    @JvmStatic
    fun onCompleted(durationMs: Long) {
        val session = currentSession ?: return
        executor.execute {
            val s = currentSession ?: return@execute
            if (s.state == SessionState.COMPLETED) return@execute

            val durSec = if (durationMs > 0) durationMs / 1000.0 else (s.durationSec.toDouble().takeIf { it > 0 } ?: s.lastMediaPositionSec)
            val rtSec = ((System.currentTimeMillis() - s.segmentStartWallClockMs) / 1000.0).coerceAtLeast(0.0)

            sendStatsPing(
                session = s,
                url = s.trackingUrls.watchtimeUrl,
                cmtSec = durSec,
                stSec = s.segmentStartTimeSec,
                etSec = durSec,
                rtSec = rtSec,
                state = "completed"
            )

            s.state = SessionState.COMPLETED
            logD(TAG, "Completed watch history tracking for video ${s.videoId}")
        }
    }

    /**
     * Stops the active tracking session (e.g., when video is stopped or player is destroyed).
     */
    @JvmStatic
    fun stopSession() {
        if (currentSession == null) return
        executor.execute {
            stopSessionInternal()
        }
    }

    private fun stopSessionInternal() {
        val s = currentSession ?: return
        if (s.state != SessionState.COMPLETED && s.state != SessionState.STOPPED) {
            val rtSec = ((System.currentTimeMillis() - s.segmentStartWallClockMs) / 1000.0).coerceAtLeast(0.0)
            sendStatsPing(
                session = s,
                url = s.trackingUrls.watchtimeUrl,
                cmtSec = s.lastMediaPositionSec,
                stSec = s.segmentStartTimeSec,
                etSec = s.lastMediaPositionSec,
                rtSec = rtSec,
                state = "stopped"
            )
            s.state = SessionState.STOPPED
        }
        currentSession = null
        logD(TAG, "Stopped watch history tracking session for video ${s.videoId}")
    }

    /**
     * One-shot update method compatible with [StreamInfo].
     */
    @JvmStatic
    fun updateWatchHistory(info: StreamInfo, positionMs: Long = 0L): Single<Unit> {
        return Single.fromCallable {
            try {
                if (info.serviceId != ServiceList.YouTube.serviceId) return@fromCallable
                val videoId = info.id ?: info.url?.substringAfter("v=", "")?.substringBefore("&") ?: return@fromCallable
                if (!AccountHelper.isYoutubeLoggedIn()) return@fromCallable

                val activeSession = currentSession
                if (activeSession != null && activeSession.videoId == videoId) {
                    logD(TAG, "updateWatchHistory: video $videoId is already actively tracked by player session, skipping one-shot ping")
                    return@fromCallable
                }

                val cookies = AccountManager.getInstance().getYoutubeCookies()
                if (cookies.isNullOrEmpty()) return@fromCallable

                val durationSec = if (info.duration > 0) info.duration else 10L
                val posSec = (positionMs.coerceAtLeast(0L) / 1000.0).coerceAtMost(durationSec.toDouble())
                val cpn = generateCpn()

                val urls = fetchTrackingUrls(videoId)
                val session = PlaybackSession(
                    videoId = videoId,
                    durationSec = durationSec,
                    cpn = cpn,
                    trackingUrls = urls,
                    state = SessionState.PLAYING,
                    segmentStartTimeSec = 0.0,
                    segmentStartWallClockMs = System.currentTimeMillis(),
                    lastMediaPositionSec = posSec,
                    lastProgressReportMs = System.currentTimeMillis()
                )

                // Playback init
                sendStatsPing(session, urls.playbackUrl, posSec, 0.0, posSec, 0.0, "playing")
                // Watchtime progress
                val rt = if (posSec > 0) posSec else 1.0
                sendStatsPing(session, urls.watchtimeUrl, posSec, 0.0, posSec, rt, "playing")
            } catch (e: Exception) {
                logW(TAG, "Error in updateWatchHistory", e)
            }
        }.subscribeOn(Schedulers.io()).map { }
    }

    private fun fetchTrackingUrls(videoId: String): TrackingUrls {
        val fallbackPlayback = "$YOUTUBE_BASE_URL/api/stats/playback?ns=yt&el=detailpage&docid=$videoId&ver=2"
        val fallbackWatchtime = "$YOUTUBE_BASE_URL/api/stats/watchtime?ns=yt&el=detailpage&docid=$videoId&ver=2"

        try {
            val cookies = AccountManager.getInstance().getYoutubeCookies()
            if (cookies.isNullOrEmpty()) {
                logW(TAG, "No cookies found in AccountManager for $videoId")
                return TrackingUrls(fallbackPlayback, fallbackWatchtime)
            }

            val cookieKeys = cookies.split(";").mapNotNull {
                val parts = it.split("=", limit = 2)
                if (parts.isNotEmpty()) parts[0].trim() else null
            }
            logD(TAG, "Cookie keys present: $cookieKeys")

            val sapisidHash = YoutubeAuthenticatedExtractor.getSapisidHash(cookies)
            logD(TAG, "sapisidHash generated: ${sapisidHash != null}")

            val playerUrl = "$YOUTUBE_BASE_URL/youtubei/v1/player?key=AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"

            val bodyJson = JSONObject().apply {
                put(
                    "context",
                    JSONObject().apply {
                        put(
                            "client",
                            JSONObject().apply {
                                put("clientName", "WEB")
                                put("clientVersion", "2.20240101.00.00")
                                put("hl", "en")
                                put("gl", "US")
                            }
                        )
                    }
                )
                put("videoId", videoId)
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val reqBuilder = Request.Builder()
                .url(playerUrl)
                .post(bodyJson.toString().toRequestBody(mediaType))
                .addHeader("User-Agent", DownloaderImpl.USER_AGENT)
                .addHeader("Cookie", cookies)
                .addHeader("Origin", YOUTUBE_BASE_URL)
                .addHeader("X-Origin", YOUTUBE_BASE_URL)
                .addHeader("Referer", "$YOUTUBE_BASE_URL/watch?v=$videoId")
                .addHeader("X-Youtube-Client-Name", "1")
                .addHeader("X-Youtube-Client-Version", "2.20240101.00.00")

            if (!sapisidHash.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", sapisidHash)
            }

            val client = DownloaderImpl.getInstance()?.client ?: return TrackingUrls(fallbackPlayback, fallbackWatchtime)
            val response = client.newCall(reqBuilder.build()).execute()
            val code = response.code
            val bodyStr = response.body.string()
            response.close()

            logD(TAG, "Player API response code for $videoId: $code")

            if (bodyStr.isNotEmpty()) {
                val json = JSONObject(bodyStr)
                val pbTracking = json.optJSONObject("playbackTracking")
                var pbUrl = pbTracking?.optJSONObject("videostatsPlaybackUrl")?.optString("baseUrl")
                var wtUrl = pbTracking?.optJSONObject("videostatsWatchtimeUrl")?.optString("baseUrl")

                if (!pbUrl.isNullOrEmpty() && !wtUrl.isNullOrEmpty()) {
                    pbUrl = pbUrl.replace("https://s.youtube.com", YOUTUBE_BASE_URL)
                    wtUrl = wtUrl.replace("https://s.youtube.com", YOUTUBE_BASE_URL)
                    logD(TAG, "pbUrl: $pbUrl, wtUrl: $wtUrl")
                    return TrackingUrls(pbUrl, wtUrl)
                }
            }
        } catch (e: Exception) {
            logW(TAG, "Failed to fetch player tracking URLs for $videoId, using fallback", e)
        }

        return TrackingUrls(fallbackPlayback, fallbackWatchtime)
    }

    private fun sendStatsPing(
        session: PlaybackSession,
        url: String,
        cmtSec: Double,
        stSec: Double,
        etSec: Double,
        rtSec: Double,
        state: String
    ) {
        val cookies = AccountManager.getInstance().getYoutubeCookies()
        if (cookies.isNullOrEmpty()) return

        val sapisidHash = YoutubeAuthenticatedExtractor.getSapisidHash(cookies)
        val lactMs = (System.currentTimeMillis() - session.lastProgressReportMs).coerceIn(500L, 5000L)

        val delimiter = if (url.contains("?")) "&" else "?"
        val fullUrlBuilder = StringBuilder(url)
            .append(delimiter)
            .append("cpn=").append(session.cpn)
            .append("&cmt=").append(String.format(Locale.US, "%.3f", cmtSec))
            .append("&st=").append(String.format(Locale.US, "%.3f", stSec))
            .append("&et=").append(String.format(Locale.US, "%.3f", etSec))
            .append("&rt=").append(String.format(Locale.US, "%.3f", rtSec))
            .append("&state=").append(state)
            .append("&lact=").append(lactMs)
            .append("&volume=100")
            .append("&muted=0")

        if (!url.contains("ver=")) {
            fullUrlBuilder.append("&ver=2")
        }
        if (!url.contains("c=")) {
            fullUrlBuilder.append("&c=WEB&cver=2.20240101.00.00")
        }
        if (!url.contains("referrer=")) {
            fullUrlBuilder.append("&referrer=").append(URLEncoder.encode("$YOUTUBE_BASE_URL/watch?v=${session.videoId}", "UTF-8"))
        }

        val fullUrl = fullUrlBuilder.toString()

        val reqBuilder = Request.Builder()
            .url(fullUrl)
            .get()
            .addHeader("User-Agent", DownloaderImpl.USER_AGENT)
            .addHeader("Cookie", cookies)
            .addHeader("Origin", YOUTUBE_BASE_URL)
            .addHeader("X-Origin", YOUTUBE_BASE_URL)
            .addHeader("Referer", "$YOUTUBE_BASE_URL/watch?v=${session.videoId}")
            .addHeader("X-Youtube-Client-Name", "1")
            .addHeader("X-Youtube-Client-Version", "2.20240101.00.00")

        if (!sapisidHash.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", sapisidHash)
        }

        val client = DownloaderImpl.getInstance()?.client ?: return
        try {
            logD(TAG, "sendStatsPing [$state]: $fullUrl")
            val response = client.newCall(reqBuilder.build()).execute()
            val code = response.code
            response.close()
            if (code in 200..299) {
                logD(TAG, "Successfully sent $state stats ping for video ${session.videoId} (cmt=%.1f, HTTP $code)".format(Locale.US, cmtSec))
            } else {
                logW(TAG, "Stats ping returned HTTP $code for video ${session.videoId}")
            }
        } catch (e: Exception) {
            logE(TAG, "Network error sending stats ping for video ${session.videoId}", e)
        }
    }
}
