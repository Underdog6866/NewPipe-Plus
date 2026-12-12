package org.schabi.newpipe.authenticated

import android.util.Log
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.IOException
import java.security.MessageDigest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.account.AccountManager
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/**
 * Authenticated extractor for YouTube services.
 * This class handles requests that require user authentication via cookies.
 */
object YoutubeAuthenticatedExtractor {

    private const val TAG = "YoutubeAuthExtractor"
    private val MEDIA_TYPE_JSON = "application/json; charset=utf-8".toMediaType()
    private const val YOUTUBE_BASE_URL = "https://www.youtube.com"
    private const val INNERTUBE_URL = "$YOUTUBE_BASE_URL/youtubei/v1"
    private const val API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"

    /**
     * Calculates the SAPISIDHASH token required for authenticated InnerTube API requests.
     */
    fun getSapisidHash(cookies: String?, origin: String = YOUTUBE_BASE_URL): String? {
        if (cookies.isNullOrEmpty()) return null
        val cookieMap = cookies.split(";").mapNotNull {
            val parts = it.split("=", limit = 2)
            if (parts.size == 2) parts[0].trim() to parts[1].trim() else null
        }.toMap()

        val sapisid = cookieMap["__Secure-3PAPISID"]
            ?: cookieMap["__Secure-1PAPISID"]
            ?: cookieMap["SAPISID"]
            ?: cookieMap["APISID"]
            ?: return null

        if (sapisid.isEmpty()) return null

        val timestamp = System.currentTimeMillis() / 1000L
        val valueToHash = "$timestamp $sapisid $origin"
        val md = MessageDigest.getInstance("SHA-1")
        val digest = md.digest(valueToHash.toByteArray(Charsets.UTF_8))
        val hexString = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${timestamp}_$hexString"
    }

    /**
     * Updates YouTube watch history for the given stream and syncs to YouTube account history.
     *
     * @param info the stream information
     * @return a Single that emits Unit on success
     */
    @JvmStatic
    fun updateWatchHistory(info: StreamInfo): Single<Unit> {
        return YouTubeWatchHistoryTracker.updateWatchHistory(info)
    }

    /**
     * Fetches personalized video recommendations (related items) for a specific video using InnerTube /next API.
     *
     * @param videoId the YouTube video ID
     * @return a Single emitting a list of [StreamInfoItem] recommended for this video.
     */
    @JvmStatic
    fun getVideoRecommendations(videoId: String): Single<List<StreamInfoItem>> {
        return Single.fromCallable {
            val cookies = AccountManager.getInstance().getYoutubeCookies()
            if (cookies.isNullOrEmpty() || videoId.isEmpty()) {
                return@fromCallable emptyList<StreamInfoItem>()
            }

            val sapisidHash = getSapisidHash(cookies)
            val url = "$INNERTUBE_URL/next?key=$API_KEY"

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

            val reqBuilder = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(MEDIA_TYPE_JSON))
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

            val client = DownloaderImpl.getInstance().client
            val response = client.newCall(reqBuilder.build()).execute()

            if (!response.isSuccessful) {
                response.close()
                return@fromCallable emptyList<StreamInfoItem>()
            }

            val responseBody = response.body?.string() ?: ""
            response.close()

            val json = JSONObject(responseBody)
            val items = mutableListOf<StreamInfoItem>()
            parseVideoItemsRecursively(json, items)

            items.distinctBy { it.url }
        }.subscribeOn(Schedulers.io())
    }

    data class HomeFeedResult(
        val items: List<StreamInfoItem>,
        val continuationToken: String?
    )

    /**
     * Fetches the personalized home feed for the user, with optional continuation token for infinite scrolling.
     */
    @JvmStatic
    @JvmOverloads
    fun getHomeFeed(continuationToken: String? = null): Single<HomeFeedResult> {
        return fetchBrowseFeed("FEwhat_to_watch", continuationToken)
    }

    /**
     * Performs an authenticated, personalized YouTube search for the logged in account.
     *
     * @param query search query
     * @param continuationToken optional continuation token for pagination
     * @return a Single emitting [HomeFeedResult] containing items and continuation token.
     */
    @JvmStatic
    @JvmOverloads
    fun search(query: String, continuationToken: String? = null): Single<HomeFeedResult> {
        return Single.fromCallable {
            val cookies = AccountManager.getInstance().getYoutubeCookies()
            val sapisidHash = if (!cookies.isNullOrEmpty()) getSapisidHash(cookies) else null
            val url = "$INNERTUBE_URL/search?key=$API_KEY"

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
                if (!continuationToken.isNullOrEmpty()) {
                    put("continuation", continuationToken)
                } else {
                    put("query", query)
                }
            }

            val reqBuilder = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(MEDIA_TYPE_JSON))
                .addHeader("User-Agent", DownloaderImpl.USER_AGENT)
                .addHeader("Origin", YOUTUBE_BASE_URL)
                .addHeader("X-Origin", YOUTUBE_BASE_URL)
                .addHeader("Referer", "$YOUTUBE_BASE_URL/results?search_query=$query")
                .addHeader("X-Youtube-Client-Name", "1")
                .addHeader("X-Youtube-Client-Version", "2.20240101.00.00")

            if (!cookies.isNullOrEmpty()) {
                reqBuilder.addHeader("Cookie", cookies)
            }
            if (!sapisidHash.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", sapisidHash)
            }

            val client = DownloaderImpl.getInstance().client
            val response = client.newCall(reqBuilder.build()).execute()

            if (!response.isSuccessful) {
                val code = response.code
                response.close()
                throw IOException("YouTube API search error $code for query=$query")
            }

            val responseBody = response.body?.string() ?: ""
            response.close()

            val json = JSONObject(responseBody)
            val items = mutableListOf<StreamInfoItem>()
            parseVideoItemsRecursively(json, items)

            val distinctItems = items.distinctBy { it.url }
            val continuation = extractContinuationToken(json)

            HomeFeedResult(distinctItems, continuation)
        }.subscribeOn(Schedulers.io())
    }

    /**
     * Fetches the user's subscriptions feed.
     *
     * @return a Single that emits a list of [StreamInfoItem].
     */
    @JvmStatic
    fun getSubscriptions(): Single<List<StreamInfoItem>> {
        return fetchBrowseFeed("FEsubscriptions").map { it.items }
    }

    /**
     * Fetches all subscribed channels for the authenticated YouTube account directly from InnerTube (browseId = "FEchannels").
     *
     * @return a Single that emits a list of [SubscriptionEntity].
     */
    @JvmStatic
    fun getAccountSubscriptions(): Single<List<SubscriptionEntity>> {
        return Single.fromCallable {
            val cookies = AccountManager.getInstance().getYoutubeCookies()
            if (cookies.isNullOrEmpty()) {
                throw IllegalStateException("User is not logged in to YouTube")
            }

            val sapisidHash = getSapisidHash(cookies)
            val serviceId = ServiceList.YouTube.serviceId
            val subscriptions = mutableListOf<SubscriptionEntity>()
            var continuationToken: String? = null

            do {
                val url = "$INNERTUBE_URL/browse?key=$API_KEY"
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
                    if (!continuationToken.isNullOrEmpty()) {
                        put("continuation", continuationToken)
                    } else {
                        put("browseId", "FEchannels")
                    }
                }

                val reqBuilder = Request.Builder()
                    .url(url)
                    .post(bodyJson.toString().toRequestBody(MEDIA_TYPE_JSON))
                    .addHeader("User-Agent", DownloaderImpl.USER_AGENT)
                    .addHeader("Cookie", cookies)
                    .addHeader("Origin", YOUTUBE_BASE_URL)
                    .addHeader("X-Origin", YOUTUBE_BASE_URL)
                    .addHeader("Referer", "$YOUTUBE_BASE_URL/feed/channels")
                    .addHeader("X-Youtube-Client-Name", "1")
                    .addHeader("X-Youtube-Client-Version", "2.20240101.00.00")

                if (!sapisidHash.isNullOrEmpty()) {
                    reqBuilder.addHeader("Authorization", sapisidHash)
                }

                val client = DownloaderImpl.getInstance().client
                val response = client.newCall(reqBuilder.build()).execute()

                if (!response.isSuccessful) {
                    val code = response.code
                    response.close()
                    if (subscriptions.isNotEmpty()) break
                    throw IOException("YouTube API error $code for browseId=FEchannels")
                }

                val responseBody = response.body?.string() ?: ""
                response.close()

                val json = JSONObject(responseBody)
                parseChannelEntitiesRecursively(json, serviceId, subscriptions)

                continuationToken = extractContinuationToken(json)
            } while (!continuationToken.isNullOrEmpty())

            subscriptions.distinctBy { it.url }
        }.subscribeOn(Schedulers.io())
    }

    private fun parseChannelEntitiesRecursively(
        node: Any,
        serviceId: Int,
        list: MutableList<SubscriptionEntity>
    ) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    when (key) {
                        "channelRenderer",
                        "gridChannelRenderer",
                        "pivotChannelRenderer" -> {
                            val channelNode = node.optJSONObject(key)
                            if (channelNode != null) {
                                parseChannelRenderer(channelNode, serviceId)?.let { entity ->
                                    list.add(entity)
                                }
                            }
                        }

                        "lockupViewModel" -> {
                            val contentType = node.optString("contentType")
                            if (contentType == "LOCKUP_CONTENT_TYPE_CHANNEL") {
                                parseChannelLockupViewModel(node, serviceId)?.let { entity ->
                                    list.add(entity)
                                }
                            } else {
                                val child = node.opt(key)
                                if (child != null) {
                                    parseChannelEntitiesRecursively(child, serviceId, list)
                                }
                            }
                        }

                        else -> {
                            val child = node.opt(key)
                            if (child != null) {
                                parseChannelEntitiesRecursively(child, serviceId, list)
                            }
                        }
                    }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val child = node.opt(i)
                    if (child != null) {
                        parseChannelEntitiesRecursively(child, serviceId, list)
                    }
                }
            }
        }
    }

    private fun parseChannelRenderer(json: JSONObject, serviceId: Int): SubscriptionEntity? {
        val channelId = json.optString("channelId").takeIf { it.isNotEmpty() }
        var name = parseText(json.opt("title")) ?: parseText(json.opt("subscriberCountText")) ?: ""
        var url = ""

        val ep = json.optJSONObject("navigationEndpoint")
            ?: json.optJSONObject("title")?.optJSONObject("navigationEndpoint")
            ?: json.optJSONArray("runs")?.optJSONObject(0)?.optJSONObject("navigationEndpoint")
        if (ep != null) {
            val browseEp = ep.optJSONObject("browseEndpoint")
                ?: ep.optJSONObject("innertubeCommand")?.optJSONObject("browseEndpoint")
            val canonical = browseEp?.optString("canonicalBaseUrl") ?: ""
            val bId = browseEp?.optString("browseId") ?: ""
            url = when {
                canonical.isNotEmpty() -> if (canonical.startsWith("http")) canonical else "$YOUTUBE_BASE_URL$canonical"
                bId.isNotEmpty() -> "$YOUTUBE_BASE_URL/channel/$bId"
                else -> ""
            }
        }

        if (url.isEmpty() && !channelId.isNullOrEmpty()) {
            url = "$YOUTUBE_BASE_URL/channel/$channelId"
        }

        if (url.isEmpty()) return null

        val thumbnails = extractThumbnails(json, "")
        val avatarUrl = thumbnails.firstOrNull()?.url ?: ""
        val description = parseText(json.opt("descriptionSnippet")) ?: ""

        val subCount = extractSubscriberCount(json)

        if (name.isEmpty() || name == "YouTube") {
            if (url.contains("/@")) {
                val handle = url.substringAfter("/@").substringBefore("/").substringBefore("?")
                if (handle.isNotEmpty()) name = "@$handle"
            } else if (!channelId.isNullOrEmpty()) {
                name = channelId
            } else {
                name = "Channel"
            }
        }

        return SubscriptionEntity(
            serviceId = serviceId,
            url = url,
            name = name,
            avatarUrl = avatarUrl,
            subscriberCount = subCount,
            description = description
        )
    }

    private fun parseChannelLockupViewModel(json: JSONObject, serviceId: Int): SubscriptionEntity? {
        val lockup = json.optJSONObject("lockupViewModel") ?: json
        val title = extractTitle(lockup)
        val (uploaderName, uploaderUrl) = extractUploader(lockup)

        val contentId = extractVideoId(lockup) ?: json.optString("contentId").takeIf { it.isNotEmpty() }
        val finalUrl = when {
            uploaderUrl.isNotEmpty() -> uploaderUrl
            !contentId.isNullOrEmpty() -> "$YOUTUBE_BASE_URL/channel/$contentId"
            else -> return null
        }

        val name = when {
            uploaderName.isNotEmpty() && uploaderName != "YouTube" -> uploaderName
            title.isNotEmpty() && title != "YouTube Video" -> title
            else -> "Channel"
        }

        val thumbnails = extractThumbnails(lockup, "")
        val avatarUrl = thumbnails.firstOrNull()?.url ?: ""
        val subCount = extractSubscriberCount(lockup)

        return SubscriptionEntity(
            serviceId = serviceId,
            url = finalUrl,
            name = name,
            avatarUrl = avatarUrl,
            subscriberCount = subCount,
            description = ""
        )
    }

    /**
     * Fetches the user's watch history feed.
     *
     * @return a Single that emits a list of [StreamInfoItem].
     */
    @JvmStatic
    fun getWatchHistory(): Single<List<StreamInfoItem>> {
        return fetchBrowseFeed("FEhistory").map { it.items }
    }

    /**
     * Fetches the account display name from YouTube InnerTube.
     */
    @JvmStatic
    fun fetchAccountName(): Single<String> {
        return Single.fromCallable {
            val cookies = AccountManager.getInstance().getYoutubeCookies()
            if (cookies.isNullOrEmpty()) return@fromCallable "Signed In"

            val sapisidHash = getSapisidHash(cookies)
            val url = "$INNERTUBE_URL/account/account_menu?key=$API_KEY"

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
            }

            val reqBuilder = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(MEDIA_TYPE_JSON))
                .addHeader("User-Agent", DownloaderImpl.USER_AGENT)
                .addHeader("Cookie", cookies)
                .addHeader("Origin", YOUTUBE_BASE_URL)
                .addHeader("X-Origin", YOUTUBE_BASE_URL)
                .addHeader("Referer", "$YOUTUBE_BASE_URL/")

            if (!sapisidHash.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", sapisidHash)
            }

            val client = DownloaderImpl.getInstance().client
            val response = client.newCall(reqBuilder.build()).execute()
            val bodyStr = response.body?.string() ?: ""
            response.close()

            if (bodyStr.isNotEmpty()) {
                val json = JSONObject(bodyStr)
                val accountName = extractAccountNameFromJson(json)
                if (!accountName.isNullOrEmpty()) {
                    AccountManager.getInstance().setYoutubeAccountName(accountName)
                    return@fromCallable accountName
                }
            }
            "Signed In"
        }.subscribeOn(Schedulers.io())
    }

    private fun fetchBrowseFeed(browseId: String, continuationToken: String? = null): Single<HomeFeedResult> {
        return Single.fromCallable {
            val cookies = AccountManager.getInstance().getYoutubeCookies()
            if (cookies.isNullOrEmpty() && browseId != "FEwhat_to_watch") {
                throw IllegalStateException("User is not logged in to YouTube")
            }

            val sapisidHash = if (!cookies.isNullOrEmpty()) getSapisidHash(cookies) else null
            val url = "$INNERTUBE_URL/browse?key=$API_KEY"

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
                if (!continuationToken.isNullOrEmpty()) {
                    put("continuation", continuationToken)
                } else {
                    put("browseId", browseId)
                }
            }

            val reqBuilder = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(MEDIA_TYPE_JSON))
                .addHeader("User-Agent", DownloaderImpl.USER_AGENT)
                .addHeader("Origin", YOUTUBE_BASE_URL)
                .addHeader("X-Origin", YOUTUBE_BASE_URL)
                .addHeader("Referer", "$YOUTUBE_BASE_URL/")
                .addHeader("X-Youtube-Client-Name", "1")
                .addHeader("X-Youtube-Client-Version", "2.20240101.00.00")

            if (!cookies.isNullOrEmpty()) {
                reqBuilder.addHeader("Cookie", cookies)
            }
            if (!sapisidHash.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", sapisidHash)
            }

            val client = DownloaderImpl.getInstance().client
            val response = client.newCall(reqBuilder.build()).execute()

            if (!response.isSuccessful) {
                val code = response.code
                response.close()
                throw IOException("YouTube API error $code for browseId=$browseId")
            }

            val responseBody = response.body?.string() ?: ""
            response.close()

            val json = JSONObject(responseBody)
            val items = mutableListOf<StreamInfoItem>()
            parseVideoItemsRecursively(json, items)

            val distinctItems = items.distinctBy { it.url }
            val continuation = extractContinuationToken(json)

            HomeFeedResult(distinctItems, continuation)
        }.subscribeOn(Schedulers.io())
    }

    private fun extractContinuationToken(node: Any): String? {
        when (node) {
            is JSONObject -> {
                if (node.has("continuationItemRenderer")) {
                    val renderer = node.optJSONObject("continuationItemRenderer")
                    val token = renderer?.optJSONObject("continuationEndpoint")
                        ?.optJSONObject("continuationCommand")
                        ?.optString("token")
                        ?.takeIf { it.isNotEmpty() }
                        ?: renderer?.optJSONObject("nextContinuationData")
                            ?.optString("continuation")
                            ?.takeIf { it.isNotEmpty() }
                    if (!token.isNullOrEmpty()) return token
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = node.opt(key)
                    if (child != null) {
                        val token = extractContinuationToken(child)
                        if (!token.isNullOrEmpty()) return token
                    }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val child = node.opt(i)
                    if (child != null) {
                        val token = extractContinuationToken(child)
                        if (!token.isNullOrEmpty()) return token
                    }
                }
            }
        }
        return null
    }

    private fun parseVideoItemsRecursively(node: Any, list: MutableList<StreamInfoItem>) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    when (key) {
                        "adSlotRenderer",
                        "inFeedAdLayoutRenderer",
                        "adPlacementRenderer",
                        "sparklesWithAsyncCardRenderer",
                        "promotedVideoRenderer",
                        "displayAdRenderer",
                        "compactPromotedItemRenderer",
                        "bannerPromoRenderer",
                        "statementBannerRenderer",
                        "adHeaderRenderer",
                        "searchPyvRenderer",
                        "carouselHeaderRenderer" -> {
                            // Ignore advertisement nodes completely
                        }

                        "videoRenderer",
                        "compactVideoRenderer",
                        "gridVideoRenderer",
                        "pivotVideoRenderer",
                        "historyVideoRenderer",
                        "playlistVideoRenderer",
                        "videoWithContextRenderer",
                        "playlistPanelVideoRenderer" -> {
                            val videoNode = node.optJSONObject(key)
                            if (videoNode != null) {
                                parseVideoRenderer(videoNode)?.let { item ->
                                    if (!item.isShortFormContent && !item.url.contains("/shorts/")) {
                                        list.add(item)
                                    }
                                }
                            }
                        }

                        "lockupViewModel" -> {
                            parseLockupViewModel(node)?.let { item ->
                                if (!item.isShortFormContent && !item.url.contains("/shorts/")) {
                                    list.add(item)
                                }
                            }
                        }

                        // Ignore shortsLockupViewModel and reelItemRenderer explicitly for home feed

                        else -> {
                            val child = node.opt(key)
                            if (child != null) {
                                parseVideoItemsRecursively(child, list)
                            }
                        }
                    }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val child = node.opt(i)
                    if (child != null) {
                        parseVideoItemsRecursively(child, list)
                    }
                }
            }
        }
    }

    private fun extractThumbnails(json: JSONObject, videoId: String): List<Image> {
        val thumbnails = mutableListOf<Image>()

        fun addSourceArray(array: JSONArray?) {
            if (array == null) return
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                var url = obj.optString("url")
                if (url.isEmpty()) continue
                if (url.startsWith("//")) {
                    url = "https:$url"
                }
                val w = obj.optInt("width", 360)
                val h = obj.optInt("height", 202)
                thumbnails.add(Image(url, h, w, Image.ResolutionLevel.MEDIUM))
            }
        }

        addSourceArray(json.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
        addSourceArray(json.optJSONObject("videoThumbnail")?.optJSONArray("thumbnails"))

        val contentImage = json.optJSONObject("contentImage")
        if (contentImage != null) {
            addSourceArray(
                contentImage.optJSONObject("collectionThumbnailViewModel")
                    ?.optJSONObject("primaryThumbnail")
                    ?.optJSONObject("thumbnailViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
            addSourceArray(
                contentImage.optJSONObject("thumbnailViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
            addSourceArray(contentImage.optJSONObject("image")?.optJSONArray("sources"))
            addSourceArray(contentImage.optJSONArray("sources"))
        }

        if (thumbnails.isEmpty() && videoId.isNotEmpty()) {
            thumbnails.add(Image("https://i.ytimg.com/vi/$videoId/hqdefault.jpg", 360, 480, Image.ResolutionLevel.HIGH))
            thumbnails.add(Image("https://i.ytimg.com/vi/$videoId/mqdefault.jpg", 180, 320, Image.ResolutionLevel.MEDIUM))
        }

        return thumbnails
    }

    private fun parseText(node: Any?): String? {
        if (node == null) return null
        if (node is String) {
            val trimmed = node.trim()
            return if (trimmed.isNotEmpty()) trimmed else null
        }
        if (node is JSONObject) {
            val content = node.optString("content").trim()
            if (content.isNotEmpty()) return content
            val simpleText = node.optString("simpleText").trim()
            if (simpleText.isNotEmpty()) return simpleText

            if (node.has("text")) {
                val textObj = node.opt("text")
                if (textObj is String) {
                    val trimmed = textObj.trim()
                    if (trimmed.isNotEmpty()) return trimmed
                } else if (textObj != null) {
                    val childText = parseText(textObj)
                    if (!childText.isNullOrEmpty()) return childText
                }
            }

            val runs = node.optJSONArray("runs")
            if (runs != null && runs.length() > 0) {
                val sb = StringBuilder()
                for (i in 0 until runs.length()) {
                    val runText = parseText(runs.opt(i))
                    if (!runText.isNullOrEmpty()) sb.append(runText)
                }
                val result = sb.toString().trim()
                if (result.isNotEmpty()) return result
            }

            val accessLabel = node.optJSONObject("accessibility")
                ?.optJSONObject("accessibilityData")
                ?.optString("label")
                ?.trim()
            if (!accessLabel.isNullOrEmpty()) return accessLabel
        }
        return null
    }

    private fun extractTitle(json: JSONObject): String {
        val directTitle = json.opt("title")
        if (directTitle is String && directTitle.trim().isNotEmpty()) {
            return directTitle.trim()
        }

        val metadataTitle = json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.opt("title")
            ?: json.optJSONObject("lockupMetadataViewModel")?.opt("title")
            ?: json.optJSONObject("metadata")?.opt("title")

        val parsedMetadataTitle = parseText(metadataTitle)
        if (!parsedMetadataTitle.isNullOrEmpty()) return parsedMetadataTitle

        val titleCandidates = listOfNotNull(
            json.opt("headline"),
            json.optJSONObject("overlayMetadata")?.opt("primaryText"),
            json.opt("primaryText")
        )

        for (candidate in titleCandidates) {
            val text = parseText(candidate)
            if (!text.isNullOrEmpty()) return text
        }

        val accessibilityText = json.optJSONObject("accessibility")
            ?.optJSONObject("accessibilityData")
            ?.optString("label")
            ?.takeIf { it.isNotEmpty() }
        if (!accessibilityText.isNullOrEmpty()) return accessibilityText

        val jsonStr = json.toString()
        val titleMatch = Regex(""""title":\s*\{\s*"content":\s*"((?:[^"\\]|\\.)*?)"""").find(jsonStr)
            ?: Regex(""""title":\s*\{\s*"runs":\s*\[\s*\{\s*"text":\s*"((?:[^"\\]|\\.)*?)"""").find(jsonStr)
            ?: Regex(""""title":\s*\{\s*"simpleText":\s*"((?:[^"\\]|\\.)*?)"""").find(jsonStr)
        if (titleMatch != null) {
            val t = titleMatch.groupValues[1]
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\/", "/")
                .trim()
            if (t.isNotEmpty() && t != "\\") return t
        }

        return "YouTube Video"
    }

    private fun isAdNode(json: JSONObject): Boolean {
        val jsonStr = json.toString()
        if (jsonStr.contains("BADGE_STYLE_TYPE_AD") || jsonStr.contains("BADGE_STYLE_TYPE_SPONSORED") ||
            jsonStr.contains("LOCKUP_CONTENT_TYPE_AD") || jsonStr.contains("googleadservices") ||
            jsonStr.contains("/pagead/") || json.optBoolean("isAd", false) || json.has("adSlot")
        ) {
            return true
        }
        val badges = json.optJSONArray("badges")
            ?: json.optJSONObject("badges")?.optJSONArray("items")
        if (badges != null) {
            val badgesStr = badges.toString().lowercase()
            if (badgesStr.contains("ad") || badgesStr.contains("sponsored") || badgesStr.contains("promoted")) {
                return true
            }
        }
        val badgeViewModel = json.optJSONObject("lockupBadgeViewModel")
            ?: json.optJSONObject("badgeViewModel")
            ?: json.optJSONObject("adBadge")
        if (badgeViewModel != null) {
            val label = (
                badgeViewModel.optString("label")
                    .ifEmpty { parseText(badgeViewModel.opt("text")) ?: "" }
                ).lowercase()
            val style = badgeViewModel.optString("badgeStyle").lowercase()
            if (label == "ad" || label == "sponsored" || label == "promoted" || label.contains("anzeige") ||
                label.contains("publicidad") || style.contains("ad") || style.contains("sponsored")
            ) {
                return true
            }
        }
        return false
    }

    private fun extractUploader(json: JSONObject): Pair<String, String> {
        var uploaderName = json.optString("channelTitle").takeIf { it.isNotEmpty() }
            ?: json.optString("uploaderName").takeIf { it.isNotEmpty() } ?: ""
        var uploaderUrl = ""

        fun parseBrowseEndpoint(endpoint: JSONObject?): String {
            if (endpoint == null) return ""
            val browseEp = endpoint.optJSONObject("browseEndpoint")
                ?: endpoint.optJSONObject("innertubeCommand")?.optJSONObject("browseEndpoint")
                ?: endpoint.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("browseEndpoint")
                ?: endpoint.optJSONObject("command")?.optJSONObject("browseEndpoint")
            val canonical = browseEp?.optString("canonicalBaseUrl") ?: ""
            val browseId = browseEp?.optString("browseId") ?: ""
            val webUrl = endpoint.optJSONObject("commandMetadata")
                ?.optJSONObject("webCommandMetadata")
                ?.optString("url") ?: ""
            return when {
                canonical.isNotEmpty() -> if (canonical.startsWith("http")) canonical else "$YOUTUBE_BASE_URL$canonical"
                webUrl.isNotEmpty() -> if (webUrl.startsWith("http")) webUrl else "$YOUTUBE_BASE_URL$webUrl"
                browseId.isNotEmpty() -> "$YOUTUBE_BASE_URL/channel/$browseId"
                else -> ""
            }
        }

        val bylineCandidates = listOfNotNull(
            json.optJSONObject("longBylineText"),
            json.optJSONObject("shortBylineText"),
            json.optJSONObject("ownerText"),
            json.optJSONObject("bylineText"),
            json.optJSONObject("byline"),
            json.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")?.optJSONObject("title"),
            json.optJSONObject("owner"),
            json.optJSONObject("subtitle"),
            json.optJSONObject("secondaryText")
        )

        for (bylineObj in bylineCandidates) {
            if (uploaderUrl.isEmpty()) {
                val ep = bylineObj.optJSONObject("navigationEndpoint")
                    ?: bylineObj.optJSONArray("runs")?.optJSONObject(0)?.optJSONObject("navigationEndpoint")
                    ?: bylineObj.optJSONArray("commandRuns")?.optJSONObject(0)?.optJSONObject("navigationEndpoint")
                    ?: bylineObj.optJSONArray("commandRuns")?.optJSONObject(0)
                val url = parseBrowseEndpoint(ep)
                if (url.isNotEmpty()) uploaderUrl = url
            }
            val parsed = parseText(bylineObj)
            if (!parsed.isNullOrEmpty()) {
                val lower = parsed.lowercase()
                if (!lower.contains("view") && !lower.contains("watching") && !lower.contains("ago") &&
                    !lower.contains("streamed") && !lower.contains("premiered") && !lower.contains("subscribers")
                ) {
                    if (uploaderName.isEmpty() || uploaderName == "YouTube" || uploaderName.startsWith("@")) {
                        uploaderName = parsed
                    }
                }
            }
        }

        val lockupMeta = json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("metadata")
            ?: json.optJSONObject("lockupMetadata")
            ?: json.optJSONObject("contentMetadata")

        val contentMeta = lockupMeta?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
            ?: json.optJSONObject("contentMetadataViewModel")

        val metadataLines = contentMeta?.optJSONArray("metadataRows")
            ?: lockupMeta?.optJSONArray("metadataLines")
            ?: lockupMeta?.optJSONArray("metadataRows")
            ?: lockupMeta?.optJSONArray("metadataParts")
            ?: lockupMeta?.optJSONArray("items")
            ?: json.optJSONArray("metadataLines")

        if (metadataLines != null && metadataLines.length() > 0) {
            for (i in 0 until metadataLines.length()) {
                val lineObj = metadataLines.optJSONObject(i) ?: continue
                val lineItems = lineObj.optJSONArray("metadataParts")
                    ?: lineObj.optJSONArray("lineItems")
                    ?: lineObj.optJSONArray("items")
                    ?: lineObj.optJSONArray("parts")

                if (lineItems != null && lineItems.length() > 0) {
                    for (j in 0 until lineItems.length()) {
                        val itemObj = lineItems.optJSONObject(j) ?: continue
                        val commandRuns = itemObj.optJSONArray("commandRuns")
                        val itemUrl = parseBrowseEndpoint(
                            itemObj.optJSONObject("navigationEndpoint")
                                ?: commandRuns?.optJSONObject(0)?.optJSONObject("navigationEndpoint")
                                ?: commandRuns?.optJSONObject(0)
                        )
                        if (itemUrl.isNotEmpty() && uploaderUrl.isEmpty()) {
                            uploaderUrl = itemUrl
                        }
                        val itemText = parseText(itemObj.opt("text") ?: itemObj)
                        if (!itemText.isNullOrEmpty()) {
                            val lower = itemText.lowercase()
                            if (!lower.contains("view") && !lower.contains("watching") &&
                                !lower.contains("ago") && !lower.contains("streamed") &&
                                !lower.contains("premiered") && !lower.contains("subscribers")
                            ) {
                                if (uploaderName.isEmpty() || uploaderName == "YouTube" || (uploaderName.startsWith("@") && !itemText.startsWith("@"))) {
                                    uploaderName = itemText
                                }
                            }
                        }
                    }
                } else {
                    val lineText = parseText(lineObj)
                    if (!lineText.isNullOrEmpty()) {
                        val lower = lineText.lowercase()
                        if (!lower.contains("view") && !lower.contains("watching") &&
                            !lower.contains("ago") && !lower.contains("streamed") &&
                            !lower.contains("premiered") && !lower.contains("subscribers")
                        ) {
                            if (uploaderName.isEmpty() || uploaderName == "YouTube" || (uploaderName.startsWith("@") && !lineText.startsWith("@"))) {
                                uploaderName = lineText
                            }
                        }
                    }
                }
            }
        }

        if (uploaderUrl.isEmpty()) {
            val channelThumbnail = json.optJSONObject("channelThumbnailSupportedRenderers")
                ?.optJSONObject("channelThumbnailWithLinkRenderer")
                ?.optJSONObject("navigationEndpoint")
                ?: json.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")?.optJSONObject("navigationEndpoint")
                ?: json.optJSONObject("avatar")?.optJSONObject("navigationEndpoint")
            val url = parseBrowseEndpoint(channelThumbnail)
            if (url.isNotEmpty()) uploaderUrl = url
        }

        if (uploaderUrl.isEmpty()) {
            val jsonStr = json.toString()
            val urlMatch = Regex(""""canonicalBaseUrl":\s*"([^"]+)"""").find(jsonStr)
                ?: Regex(""""browseId":\s*"([^"]+)"""").find(jsonStr)
            if (urlMatch != null) {
                val raw = urlMatch.groupValues[1]
                uploaderUrl = when {
                    raw.startsWith("http") -> raw
                    raw.startsWith("/") || raw.startsWith("@") -> "$YOUTUBE_BASE_URL${if (raw.startsWith("/")) "" else "/"}$raw"
                    else -> "$YOUTUBE_BASE_URL/channel/$raw"
                }
            }
        }

        if ((uploaderName.isEmpty() || uploaderName == "YouTube") && metadataLines != null && metadataLines.length() > 0) {
            val line0Obj = metadataLines.optJSONObject(0)
            if (line0Obj != null) {
                val line0Items = line0Obj.optJSONArray("lineItems")
                    ?: line0Obj.optJSONArray("items")
                    ?: line0Obj.optJSONArray("parts")
                val textCandidate = if (line0Items != null && line0Items.length() > 0) {
                    parseText(line0Items.optJSONObject(0)?.opt("text") ?: line0Items.optJSONObject(0))
                } else {
                    parseText(line0Obj)
                }
                if (!textCandidate.isNullOrEmpty()) {
                    val lower = textCandidate.lowercase()
                    if (!lower.contains("view") && !lower.contains("watching") &&
                        !lower.contains("ago") && !lower.contains("streamed") &&
                        !lower.contains("premiered") && !lower.contains("subscribers")
                    ) {
                        uploaderName = textCandidate
                    }
                }
            }
        }

        if (uploaderName.isEmpty() || uploaderName == "YouTube") {
            if (uploaderUrl.contains("/@")) {
                val rawHandle = uploaderUrl.substringAfter("/@").substringBefore("/").substringBefore("?")
                if (rawHandle.isNotEmpty()) {
                    val decoded = try {
                        java.net.URLDecoder.decode(rawHandle, "UTF-8")
                    } catch (e: Exception) {
                        rawHandle
                    }
                    uploaderName = "@$decoded"
                }
            } else if (uploaderUrl.contains("/channel/")) {
                val cid = uploaderUrl.substringAfter("/channel/").substringBefore("/").substringBefore("?")
                if (cid.isNotEmpty()) {
                    uploaderName = cid
                }
            }
        }

        return Pair(uploaderName, uploaderUrl)
    }

    private fun extractViewCount(json: JSONObject): Long {
        val candidates = listOfNotNull(
            json.opt("viewCountText"),
            json.opt("shortViewCountText"),
            json.opt("videoInfo"),
            json.opt("viewCount")
        )

        for (candidate in candidates) {
            val text = parseText(candidate)
            if (!text.isNullOrEmpty()) {
                val count = parseViewCount(text)
                if (count >= 0) return count
            }
        }

        val metadataObj = json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("metadata")
            ?: json.optJSONObject("lockupMetadata")
            ?: json.optJSONObject("contentMetadata")
        val metadataLines = metadataObj?.optJSONArray("metadataLines")
            ?: metadataObj?.optJSONArray("metadataRows")
            ?: metadataObj?.optJSONArray("metadataParts")
            ?: metadataObj?.optJSONArray("items")
            ?: json.optJSONArray("metadataLines")

        if (metadataLines != null && metadataLines.length() > 0) {
            for (i in 0 until metadataLines.length()) {
                val lineObj = metadataLines.optJSONObject(i) ?: continue
                val lineItems = lineObj.optJSONArray("lineItems")
                    ?: lineObj.optJSONArray("items")
                    ?: lineObj.optJSONArray("parts")

                if (lineItems != null && lineItems.length() > 0) {
                    for (j in 0 until lineItems.length()) {
                        val itemObj = lineItems.optJSONObject(j) ?: continue
                        val text = parseText(itemObj.opt("text") ?: itemObj) ?: continue
                        val count = parseViewCount(text)
                        if (count >= 0) return count
                    }
                } else {
                    val text = parseText(lineObj) ?: continue
                    val count = parseViewCount(text)
                    if (count >= 0) return count
                }
            }
        }

        val jsonStr = json.toString()
        val viewMatch = Regex("""([\d.,]+\s*[kmbKMB]?\s*(?:views|view|watching|Aufrufe|visti|vistas|просмотров))""", RegexOption.IGNORE_CASE).find(jsonStr)
        if (viewMatch != null) {
            val count = parseViewCount(viewMatch.groupValues[1])
            if (count >= 0) return count
        }

        return -1L
    }

    private fun extractUploadDateText(json: JSONObject): String {
        val candidates = listOfNotNull(
            json.opt("publishedTimeText"),
            json.opt("uploadDateText"),
            json.opt("publishedTime"),
            json.opt("publishDate")
        )

        for (candidate in candidates) {
            val text = parseText(candidate)
            if (!text.isNullOrEmpty()) return text
        }

        val metadataObj = json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("metadata")
            ?: json.optJSONObject("lockupMetadata")
            ?: json.optJSONObject("contentMetadata")
        val metadataLines = metadataObj?.optJSONArray("metadataLines")
            ?: metadataObj?.optJSONArray("metadataRows")
            ?: metadataObj?.optJSONArray("metadataParts")
            ?: metadataObj?.optJSONArray("items")
            ?: json.optJSONArray("metadataLines")

        if (metadataLines != null && metadataLines.length() > 0) {
            for (i in 0 until metadataLines.length()) {
                val lineObj = metadataLines.optJSONObject(i) ?: continue
                val lineItems = lineObj.optJSONArray("lineItems")
                    ?: lineObj.optJSONArray("items")
                    ?: lineObj.optJSONArray("parts")

                if (lineItems != null && lineItems.length() > 0) {
                    for (j in 0 until lineItems.length()) {
                        val itemObj = lineItems.optJSONObject(j) ?: continue
                        val text = parseText(itemObj.opt("text") ?: itemObj) ?: continue
                        val lower = text.lowercase()
                        if (lower.contains("ago") || lower.contains("streamed") || lower.contains("premiered") ||
                            lower.contains("yesterday") || lower.contains("hour") || lower.contains("minute") ||
                            lower.contains("day") || lower.contains("week") || lower.contains("month") || lower.contains("year") ||
                            lower.contains("vor ") || lower.contains("il y a") || lower.contains("hace") || lower.contains("前")
                        ) {
                            return text
                        }
                    }
                } else {
                    val text = parseText(lineObj) ?: continue
                    val lower = text.lowercase()
                    if (lower.contains("ago") || lower.contains("streamed") || lower.contains("premiered") ||
                        lower.contains("yesterday") || lower.contains("hour") || lower.contains("minute") ||
                        lower.contains("day") || lower.contains("week") || lower.contains("month") || lower.contains("year") ||
                        lower.contains("vor ") || lower.contains("il y a") || lower.contains("hace") || lower.contains("前")
                    ) {
                        return text
                    }
                }
            }
        }

        val jsonStr = json.toString()
        val dateMatch = Regex("""(\d+\s*(?:second|minute|hour|day|week|month|year)s?\s*ago|Streamed\s*\d+\s*(?:second|minute|hour|day|week|month|year)s?\s*ago|Premiered\s*\d+\s*(?:second|minute|hour|day|week|month|year)s?\s*ago)""", RegexOption.IGNORE_CASE).find(jsonStr)
        if (dateMatch != null) {
            return dateMatch.groupValues[1]
        }

        return ""
    }

    private fun extractDuration(json: JSONObject): Pair<Long, Boolean> {
        var durationSeconds = 0L
        var isLive = false

        json.opt("lengthText")?.let { lengthObj ->
            val text = parseText(lengthObj) ?: ""
            durationSeconds = parseDurationToSeconds(text)
        }
        if (durationSeconds <= 0) {
            val secStr = json.optString("lengthSeconds")
            if (secStr.isNotEmpty()) {
                durationSeconds = secStr.toLongOrNull() ?: 0L
            }
        }

        val overlays = json.optJSONArray("thumbnailOverlays")
            ?: json.optJSONArray("overlays")
            ?: json.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")?.optJSONArray("overlays")

        if (overlays != null && overlays.length() > 0) {
            for (i in 0 until overlays.length()) {
                val overlayObj = overlays.optJSONObject(i) ?: continue
                val timeStatusRenderer = overlayObj.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                    ?: overlayObj.optJSONObject("timeStatusViewModel")
                if (timeStatusRenderer != null) {
                    val style = timeStatusRenderer.optString("style")
                    val text = parseText(timeStatusRenderer.opt("text")) ?: timeStatusRenderer.optString("text")
                    if (style.lowercase().contains("live") || text.lowercase().contains("live")) {
                        isLive = true
                    } else if (text.isNotEmpty() && durationSeconds <= 0) {
                        durationSeconds = parseDurationToSeconds(text)
                    }
                }

                val badgeViewModel = overlayObj.optJSONObject("lockupBadgeViewModel")
                    ?: overlayObj.optJSONObject("badgeViewModel")
                if (badgeViewModel != null) {
                    val label = badgeViewModel.optString("label")
                        .ifEmpty { parseText(badgeViewModel.opt("text")) ?: "" }
                    if (label.lowercase().contains("live")) {
                        isLive = true
                    }
                }
            }
        }

        if (json.optJSONObject("badges")?.toString()?.lowercase()?.contains("live") == true ||
            json.has("upcomingEventData")
        ) {
            isLive = true
        }

        if (durationSeconds <= 0) {
            val jsonStr = json.toString()
            val timeMatch = Regex("""\b(\d{1,2}:[0-5]\d(?::[0-5]\d)?)\b""").find(jsonStr)
            if (timeMatch != null) {
                durationSeconds = parseDurationToSeconds(timeMatch.groupValues[1])
            }
        }

        return Pair(durationSeconds, isLive)
    }

    private fun extractVideoId(json: JSONObject): String? {
        val directId = json.optString("videoId").takeIf { it.isNotEmpty() }
            ?: json.optString("contentId").takeIf { it.isNotEmpty() }
            ?: json.optString("entityId").takeIf { it.isNotEmpty() }

        if (directId != null && !directId.startsWith("FE") && !directId.startsWith("VL") &&
            !directId.startsWith("lockup") && !directId.startsWith("history")
        ) {
            return directId
        }

        val jsonStr = json.toString()
        val match = Regex(""""(?:videoId|addedVideoId|removedVideoId)":\s*"([a-zA-Z0-9_-]{11})"""").find(jsonStr)
            ?: Regex("""/watch\?v=([a-zA-Z0-9_-]{11})""").find(jsonStr)
            ?: Regex("""animationActivationTargetId":\s*"([a-zA-Z0-9_-]{11})"""").find(jsonStr)

        return match?.groupValues?.get(1) ?: directId?.takeIf { !it.startsWith("FE") && !it.startsWith("VL") }
    }

    private fun parseVideoRenderer(json: JSONObject): StreamInfoItem? {
        if (isAdNode(json)) return null
        val videoId = extractVideoId(json) ?: return null

        var itemFromExtractor: StreamInfoItem? = null
        try {
            val nanoJson = com.grack.nanojson.JsonParser.`object`().from(json.toString())
            val extractor = YoutubeStreamInfoItemExtractor(nanoJson, null)
            if (!extractor.isShortFormContent && !extractor.url.contains("/shorts/")) {
                itemFromExtractor = StreamInfoItem(
                    ServiceList.YouTube.serviceId,
                    extractor.url,
                    extractor.name,
                    extractor.streamType
                ).apply {
                    this.uploaderName = extractor.uploaderName ?: ""
                    this.uploaderUrl = extractor.uploaderUrl ?: ""
                    this.uploaderAvatars = extractor.uploaderAvatars
                    this.thumbnails = extractor.thumbnails
                    this.duration = extractor.duration
                    this.viewCount = extractor.viewCount
                    this.textualUploadDate = extractor.textualUploadDate ?: ""
                    this.isShortFormContent = extractor.isShortFormContent
                    this.contentAvailability = extractor.contentAvailability
                }
            }
        } catch (e: Exception) {
            // Extractor failed
        }

        val title = extractTitle(json)
        val (uploaderName, uploaderUrl) = extractUploader(json)
        val viewCount = extractViewCount(json)
        val uploadDateText = extractUploadDateText(json)
        val (durationSeconds, isLive) = extractDuration(json)
        val streamType = if (isLive) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM

        val thumbnails = extractThumbnails(json, videoId)

        val finalTitle = if (!title.isNullOrEmpty() && title != "YouTube Video") {
            title
        } else if (itemFromExtractor != null && itemFromExtractor.name.isNotEmpty() && itemFromExtractor.name != "YouTube Video") {
            itemFromExtractor.name
        } else {
            "YouTube Video"
        }

        val item = StreamInfoItem(
            ServiceList.YouTube.serviceId,
            "$YOUTUBE_BASE_URL/watch?v=$videoId",
            finalTitle,
            streamType
        ).apply {
            if (itemFromExtractor != null) {
                this.uploaderName = itemFromExtractor.uploaderName ?: ""
                this.uploaderUrl = itemFromExtractor.uploaderUrl ?: ""
                this.uploaderAvatars = itemFromExtractor.uploaderAvatars
                this.thumbnails = itemFromExtractor.thumbnails
                this.duration = itemFromExtractor.duration
                this.viewCount = itemFromExtractor.viewCount
                this.textualUploadDate = itemFromExtractor.textualUploadDate ?: ""
                this.isShortFormContent = itemFromExtractor.isShortFormContent
                this.contentAvailability = itemFromExtractor.contentAvailability
            }
        }

        if (!uploaderName.isNullOrEmpty() && uploaderName != "YouTube" && (!uploaderName.startsWith("@") || item.uploaderName.isNullOrEmpty() || item.uploaderName == "YouTube" || item.uploaderName.startsWith("@"))) {
            item.uploaderName = uploaderName
        } else if (item.uploaderName.isNullOrEmpty() || item.uploaderName == "YouTube") {
            item.uploaderName = uploaderName
        }
        if (item.uploaderName.isNullOrEmpty() || item.uploaderName == "YouTube") {
            val url = if (item.uploaderUrl.isNotEmpty()) item.uploaderUrl else uploaderUrl
            if (url.contains("/@")) {
                val handle = url.substringAfter("/@").substringBefore("/").substringBefore("?")
                if (handle.isNotEmpty()) item.uploaderName = "@$handle"
            } else if (url.contains("/channel/")) {
                val cid = url.substringAfter("/channel/").substringBefore("/").substringBefore("?")
                if (cid.isNotEmpty()) item.uploaderName = cid
            }
        }
        if (item.uploaderUrl.isNullOrEmpty()) {
            item.uploaderUrl = uploaderUrl
        }
        if (item.viewCount < 0) {
            item.viewCount = viewCount
        }
        if (item.textualUploadDate.isNullOrEmpty()) {
            item.textualUploadDate = uploadDateText
        }
        if (item.duration <= 0) {
            item.duration = durationSeconds
        }
        if (item.thumbnails.isNullOrEmpty()) {
            item.thumbnails = thumbnails
        }

        var isMembersOnly = false
        val jsonStr = json.toString()
        if (jsonStr.contains("MEMBERS_ONLY") || jsonStr.lowercase().contains("members only")) {
            isMembersOnly = true
        }
        if (isMembersOnly) {
            item.contentAvailability = ContentAvailability.MEMBERSHIP
        }

        if (item.name.isEmpty()) return null
        return item
    }

    private fun parseLockupViewModel(json: JSONObject): StreamInfoItem? {
        val lockup = json.optJSONObject("lockupViewModel") ?: json
        if (isAdNode(json) || isAdNode(lockup)) return null
        val contentType = lockup.optString("contentType").ifEmpty { json.optString("contentType") }
        if (contentType == "LOCKUP_CONTENT_TYPE_SHORTS" || contentType == "LOCKUP_CONTENT_TYPE_AD") {
            return null // Ignore Shorts or Ads
        }

        val contentId = extractVideoId(json) ?: return null

        var itemFromExtractor: StreamInfoItem? = null
        try {
            val nanoJson = com.grack.nanojson.JsonParser.`object`().from(json.toString())
            val extractor = YoutubeStreamInfoItemExtractor(nanoJson, null)
            if (!extractor.isShortFormContent && !extractor.url.contains("/shorts/")) {
                itemFromExtractor = StreamInfoItem(
                    ServiceList.YouTube.serviceId,
                    extractor.url,
                    extractor.name,
                    extractor.streamType
                ).apply {
                    uploaderName = extractor.uploaderName ?: ""
                    uploaderUrl = extractor.uploaderUrl ?: ""
                    uploaderAvatars = extractor.uploaderAvatars
                    thumbnails = extractor.thumbnails
                    duration = extractor.duration
                    viewCount = extractor.viewCount
                    textualUploadDate = extractor.textualUploadDate ?: ""
                    isShortFormContent = extractor.isShortFormContent
                    contentAvailability = extractor.contentAvailability
                }
            }
        } catch (e: Exception) {
            // Extractor failed
        }

        val title = extractTitle(json)
        val (uploaderName, uploaderUrl) = extractUploader(json)
        val viewCount = extractViewCount(json)
        val uploadDateText = extractUploadDateText(json)
        val (durationSeconds, isLiveFromDuration) = extractDuration(json)
        val isLive = isLiveFromDuration || contentType == "LOCKUP_CONTENT_TYPE_LIVE"
        val streamType = if (isLive) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM

        val finalId = contentId

        val thumbnails = extractThumbnails(json, finalId)

        val finalTitle = if (!title.isNullOrEmpty() && title != "YouTube Video") {
            title
        } else if (itemFromExtractor != null && itemFromExtractor.name.isNotEmpty() && itemFromExtractor.name != "YouTube Video") {
            itemFromExtractor.name
        } else {
            "YouTube Video"
        }

        val item = StreamInfoItem(
            ServiceList.YouTube.serviceId,
            itemFromExtractor?.url ?: "$YOUTUBE_BASE_URL/watch?v=$finalId",
            finalTitle,
            streamType
        ).apply {
            if (itemFromExtractor != null) {
                this.uploaderName = itemFromExtractor.uploaderName ?: ""
                this.uploaderUrl = itemFromExtractor.uploaderUrl ?: ""
                this.uploaderAvatars = itemFromExtractor.uploaderAvatars
                this.thumbnails = itemFromExtractor.thumbnails
                this.duration = itemFromExtractor.duration
                this.viewCount = itemFromExtractor.viewCount
                this.textualUploadDate = itemFromExtractor.textualUploadDate ?: ""
                this.isShortFormContent = itemFromExtractor.isShortFormContent
                this.contentAvailability = itemFromExtractor.contentAvailability
            }
        }

        if (!uploaderName.isNullOrEmpty() && uploaderName != "YouTube" && (!uploaderName.startsWith("@") || item.uploaderName.isNullOrEmpty() || item.uploaderName == "YouTube" || item.uploaderName.startsWith("@"))) {
            item.uploaderName = uploaderName
        } else if (item.uploaderName.isNullOrEmpty() || item.uploaderName == "YouTube") {
            item.uploaderName = uploaderName
        }
        if (item.uploaderName.isNullOrEmpty() || item.uploaderName == "YouTube") {
            val url = if (item.uploaderUrl.isNotEmpty()) item.uploaderUrl else uploaderUrl
            if (url.contains("/@")) {
                val handle = url.substringAfter("/@").substringBefore("/").substringBefore("?")
                if (handle.isNotEmpty()) item.uploaderName = "@$handle"
            } else if (url.contains("/channel/")) {
                val cid = url.substringAfter("/channel/").substringBefore("/").substringBefore("?")
                if (cid.isNotEmpty()) item.uploaderName = cid
            }
        }
        if (item.uploaderUrl.isNullOrEmpty()) {
            item.uploaderUrl = uploaderUrl
        }
        if (item.viewCount < 0) {
            item.viewCount = viewCount
        }
        if (item.textualUploadDate.isNullOrEmpty()) {
            item.textualUploadDate = uploadDateText
        }
        if (item.duration <= 0) {
            item.duration = durationSeconds
        }
        if (item.thumbnails.isNullOrEmpty()) {
            item.thumbnails = thumbnails
        }

        var isMembersOnly = false
        val jsonStr = json.toString()
        if (jsonStr.contains("MEMBERS_ONLY") || jsonStr.lowercase().contains("members only")) {
            isMembersOnly = true
        }
        if (isMembersOnly) {
            item.contentAvailability = ContentAvailability.MEMBERSHIP
        }

        if (item.name.isEmpty()) return null
        return item
    }

    private fun parseShortsLockupViewModel(json: JSONObject): StreamInfoItem? {
        val contentId = json.optString("contentId").takeIf { it.isNotEmpty() }
            ?: json.optString("entityId").takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")?.optString("videoId")?.takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("rendererContext")?.optJSONObject("commandContext")?.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")?.optString("videoId")?.takeIf { it.isNotEmpty() }
            ?: return null

        val title = extractTitle(json)
        val (uploaderName, _) = extractUploader(json)
        val thumbnails = extractThumbnails(json, contentId)

        var viewCount = -1L
        val secondaryText = json.optJSONObject("overlayMetadata")?.optJSONObject("secondaryText")
        val viewText = parseText(secondaryText)
        if (!viewText.isNullOrEmpty()) {
            viewCount = parseViewCount(viewText)
        }

        val item = StreamInfoItem(
            ServiceList.YouTube.serviceId,
            "$YOUTUBE_BASE_URL/watch?v=$contentId",
            title,
            StreamType.VIDEO_STREAM
        )
        item.uploaderName = uploaderName
        item.thumbnails = thumbnails
        item.viewCount = viewCount
        item.isShortFormContent = true

        return item
    }

    private fun parseReelItemRenderer(json: JSONObject): StreamInfoItem? {
        val videoId = json.optString("videoId").takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("navigationEndpoint")?.optJSONObject("reelWatchEndpoint")?.optString("videoId")?.takeIf { it.isNotEmpty() }
            ?: return null

        val title = extractTitle(json)
        val (uploaderName, _) = extractUploader(json)
        val thumbnails = extractThumbnails(json, videoId)

        var viewCount = -1L
        val viewText = parseText(json.optJSONObject("viewCountText"))
        if (!viewText.isNullOrEmpty()) {
            viewCount = parseViewCount(viewText)
        }

        val item = StreamInfoItem(
            ServiceList.YouTube.serviceId,
            "$YOUTUBE_BASE_URL/watch?v=$videoId",
            title,
            StreamType.VIDEO_STREAM
        )
        item.uploaderName = uploaderName
        item.thumbnails = thumbnails
        item.viewCount = viewCount
        item.isShortFormContent = true

        return item
    }

    private fun parseRunsOrSimpleText(jsonObj: JSONObject?): String? {
        return parseText(jsonObj)
    }

    private fun parseDurationToSeconds(text: String): Long {
        if (text.isEmpty()) return 0L
        val timeRegex = Regex("""\b(\d+):(\d+)(?::(\d+))?\b""")
        val match = timeRegex.find(text)
        if (match != null) {
            val g1 = match.groupValues[1].toLongOrNull() ?: 0L
            val g2 = match.groupValues[2].toLongOrNull() ?: 0L
            val g3Str = match.groupValues[3]
            return if (g3Str.isNotEmpty()) {
                val g3 = g3Str.toLongOrNull() ?: 0L
                g1 * 3600 + g2 * 60 + g3
            } else {
                g1 * 60 + g2
            }
        }
        return text.trim().toLongOrNull() ?: 0L
    }

    private fun parseViewCount(text: String): Long {
        if (text.isEmpty()) return -1L
        val cleaned = text.replace("\u00A0", " ").replace("\u202F", " ").replace(",", "").trim()
        val lower = cleaned.lowercase()
        if (lower.contains("no views") || lower.contains("no view")) return 0L

        val regex = Regex("""([\d.]+)\s*([kmbKMB])?""")
        val match = regex.find(lower) ?: return -1L
        val numStr = match.groupValues[1]
        val unit = match.groupValues[2].lowercase()

        val number = numStr.toDoubleOrNull() ?: return -1L
        val multiplier = when (unit) {
            "k" -> 1_000.0

            "m" -> 1_000_000.0

            "b" -> 1_000_000_000.0

            else -> {
                if (lower.contains("k views") || lower.contains("k watching")) {
                    1_000.0
                } else if (lower.contains("m views") || lower.contains("m watching")) {
                    1_000_000.0
                } else if (lower.contains("b views") || lower.contains("b watching")) {
                    1_000_000_000.0
                } else {
                    1.0
                }
            }
        }
        return (number * multiplier).toLong()
    }

    private fun extractSubscriberCount(json: JSONObject): Long? {
        val candidates = listOfNotNull(
            json.opt("subscriberCountText"),
            json.opt("shortSubscriberCountText"),
            json.opt("subtitle"),
            json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.opt("subtitle"),
            json.optJSONObject("lockupMetadataViewModel")?.opt("subtitle")
        )

        for (candidate in candidates) {
            val text = parseText(candidate)
            if (!text.isNullOrEmpty()) {
                val count = parseSubscriberCount(text)
                if (count >= 0) return count
            }
        }

        val metadataObj = json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("metadata")
            ?: json.optJSONObject("lockupMetadata")
            ?: json.optJSONObject("contentMetadata")
        val contentMetadataObj = metadataObj?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
            ?: json.optJSONObject("contentMetadataViewModel")
        val metadataLines = contentMetadataObj?.optJSONArray("metadataRows")
            ?: metadataObj?.optJSONArray("metadataRows")
            ?: metadataObj?.optJSONArray("metadataLines")
            ?: metadataObj?.optJSONArray("metadataParts")
            ?: metadataObj?.optJSONArray("items")
            ?: json.optJSONArray("metadataLines")

        if (metadataLines != null && metadataLines.length() > 0) {
            for (i in 0 until metadataLines.length()) {
                val lineObj = metadataLines.optJSONObject(i) ?: continue
                val lineItems = lineObj.optJSONArray("metadataParts")
                    ?: lineObj.optJSONArray("lineItems")
                    ?: lineObj.optJSONArray("items")
                    ?: lineObj.optJSONArray("parts")

                if (lineItems != null && lineItems.length() > 0) {
                    for (j in 0 until lineItems.length()) {
                        val itemObj = lineItems.optJSONObject(j) ?: continue
                        val text = parseText(itemObj.opt("text") ?: itemObj) ?: continue
                        val count = parseSubscriberCount(text)
                        if (count >= 0) return count
                    }
                } else {
                    val text = parseText(lineObj) ?: continue
                    val count = parseSubscriberCount(text)
                    if (count >= 0) return count
                }
            }
        }

        val jsonStr = json.toString()
        val subMatch = Regex("""([\d.]+\s*[kmbKMB]?\s*(?:subscribers|subscriber|Abonnenten|suscriptores|abonnés|подписчиков|subskrybentów|구독자))""", RegexOption.IGNORE_CASE).find(jsonStr)
        if (subMatch != null) {
            val count = parseSubscriberCount(subMatch.groupValues[1])
            if (count >= 0) return count
        }

        return null
    }

    private fun parseSubscriberCount(text: String): Long {
        if (text.isEmpty()) return -1L
        val cleaned = text.replace("\u00A0", " ").replace("\u202F", " ").replace(",", "").trim()
        val lower = cleaned.lowercase()
        if (lower.contains("no subscribers") || lower.contains("no subscriber")) return 0L

        val subRegex = Regex("""([\d.]+)\s*([kmbKMB])?\s*(?:subscribers|subscriber|Abonnenten|suscriptores|abonnés|подписчиков|subskrybentów|구독자)""", RegexOption.IGNORE_CASE)
        val match = subRegex.find(cleaned) ?: return -1L

        val numStr = match.groupValues[1]
        val unit = match.groupValues[2].lowercase()

        val number = numStr.toDoubleOrNull() ?: return -1L
        val multiplier = when (unit) {
            "k" -> 1_000.0

            "m" -> 1_000_000.0

            "b" -> 1_000_000_000.0

            else -> {
                if (lower.contains("k subscribers") || lower.contains("k subscriber") || lower.contains("k abonnenten")) {
                    1_000.0
                } else if (lower.contains("m subscribers") || lower.contains("m subscriber") || lower.contains("m abonnenten")) {
                    1_000_000.0
                } else if (lower.contains("b subscribers") || lower.contains("b subscriber") || lower.contains("b abonnenten")) {
                    1_000_000_000.0
                } else {
                    1.0
                }
            }
        }
        return (number * multiplier).toLong()
    }

    private fun extractAccountNameFromJson(json: JSONObject): String? {
        try {
            val actions = json.optJSONArray("actions")
            if (actions != null && actions.length() > 0) {
                val multiPage = actions.optJSONObject(0)?.optJSONObject("openPopupAction")
                    ?.optJSONObject("popup")?.optJSONObject("multiPageMenuRenderer")
                val header = multiPage?.optJSONObject("header")?.optJSONObject("activeAccountHeaderRenderer")
                val title = parseText(header?.optJSONObject("accountName"))
                if (!title.isNullOrEmpty()) return title
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse account name", e)
        }
        return null
    }
}
