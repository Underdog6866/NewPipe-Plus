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
     * Fetches the user's subscriptions feed.
     *
     * @return a Single that emits a list of [StreamInfoItem].
     */
    @JvmStatic
    fun getSubscriptions(): Single<List<StreamInfoItem>> {
        return fetchBrowseFeed("FEsubscriptions").map { it.items }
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
                        "videoRenderer",
                        "compactVideoRenderer",
                        "gridVideoRenderer",
                        "historyVideoRenderer",
                        "playlistVideoRenderer",
                        "videoWithContextRenderer" -> {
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
                            val lockupNode = node.optJSONObject(key)
                            if (lockupNode != null) {
                                parseLockupViewModel(lockupNode)?.let { item ->
                                    if (!item.isShortFormContent && !item.url.contains("/shorts/")) {
                                        list.add(item)
                                    }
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

    private fun extractTitle(json: JSONObject): String {
        val directTitle = json.optString("title").takeIf { it.isNotEmpty() }
        if (directTitle != null) return directTitle

        val titleObj = json.optJSONObject("title")
            ?: json.optJSONObject("headline")
            ?: json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.optJSONObject("title")
            ?: json.optJSONObject("lockupMetadataViewModel")?.optJSONObject("title")
            ?: json.optJSONObject("overlayMetadata")?.optJSONObject("primaryText")
            ?: json.optJSONObject("primaryText")

        val extracted = parseRunsOrSimpleText(titleObj)
        if (!extracted.isNullOrEmpty()) return extracted

        val accessibilityText = json.optJSONObject("accessibility")
            ?.optJSONObject("accessibilityData")
            ?.optString("label")
            ?.takeIf { it.isNotEmpty() }
        if (!accessibilityText.isNullOrEmpty()) return accessibilityText

        return "YouTube Video"
    }

    private fun extractUploaderName(json: JSONObject): String {
        val directOwner = json.optString("channelTitle").takeIf { it.isNotEmpty() }
            ?: json.optString("uploaderName").takeIf { it.isNotEmpty() }
        if (directOwner != null) return directOwner

        val uploaderObj = json.optJSONObject("longBylineText")
            ?: json.optJSONObject("shortBylineText")
            ?: json.optJSONObject("ownerText")
            ?: json.optJSONObject("bylineText")
        val parsed = parseRunsOrSimpleText(uploaderObj)
        if (!parsed.isNullOrEmpty()) return parsed

        val metadataObj = json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")
        val metadataLines = metadataObj?.optJSONArray("metadataLines")
        if (metadataLines != null && metadataLines.length() > 0) {
            for (i in 0 until metadataLines.length()) {
                val lineObj = metadataLines.optJSONObject(i) ?: continue
                val lineItems = lineObj.optJSONArray("lineItems")
                if (lineItems != null && lineItems.length() > 0) {
                    for (j in 0 until lineItems.length()) {
                        val itemObj = lineItems.optJSONObject(j) ?: continue
                        val textObj = itemObj.optJSONObject("text")
                        val name = parseRunsOrSimpleText(textObj)
                        if (!name.isNullOrEmpty() && !name.contains("view") && !name.contains("ago")) {
                            return name
                        }
                    }
                }
            }
        }

        return ""
    }

    private fun parseVideoRenderer(json: JSONObject): StreamInfoItem? {
        val videoId = json.optString("videoId").takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { it.isNotEmpty() }

        try {
            val nanoJson = com.grack.nanojson.JsonParser.`object`().from(json.toString())
            val extractor = YoutubeStreamInfoItemExtractor(nanoJson, null)
            if (extractor.isShortFormContent || extractor.url.contains("/shorts/")) {
                return null // Ignore Shorts
            }
            val item = StreamInfoItem(
                ServiceList.YouTube.serviceId,
                extractor.url,
                extractor.name,
                extractor.streamType
            )
            item.uploaderName = extractor.uploaderName ?: ""
            item.uploaderUrl = extractor.uploaderUrl ?: ""
            item.uploaderAvatars = extractor.uploaderAvatars
            item.thumbnails = extractor.thumbnails
            item.duration = extractor.duration
            item.viewCount = extractor.viewCount
            item.textualUploadDate = extractor.textualUploadDate ?: ""
            item.isShortFormContent = extractor.isShortFormContent
            item.contentAvailability = extractor.contentAvailability
            if (item.name.isNotEmpty() && item.name != "YouTube Video" && item.uploaderName.isNotEmpty()) {
                return item
            }
        } catch (e: Exception) {
            // Fallback to direct JSON extraction
        }

        if (videoId.isNullOrEmpty()) return null

        val title = extractTitle(json)
        val uploaderName = extractUploaderName(json)

        var uploaderUrl = ""
        val uploaderObj = json.optJSONObject("longBylineText")
            ?: json.optJSONObject("shortBylineText")
            ?: json.optJSONObject("ownerText")
            ?: json.optJSONObject("bylineText")
        uploaderObj?.optJSONArray("runs")?.optJSONObject(0)?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")?.let { browseEp ->
                val canonical = browseEp.optString("canonicalBaseUrl")
                val browseId = browseEp.optString("browseId")
                uploaderUrl = when {
                    canonical.isNotEmpty() -> "$YOUTUBE_BASE_URL$canonical"
                    browseId.isNotEmpty() -> "$YOUTUBE_BASE_URL/channel/$browseId"
                    else -> ""
                }
            }

        val uploaderAvatars = mutableListOf<Image>()
        val channelThumbnail = json.optJSONObject("channelThumbnailSupportedRenderers")
            ?.optJSONObject("channelThumbnailWithLinkRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?: json.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: json.optJSONObject("avatar")?.optJSONArray("thumbnails")
        if (channelThumbnail != null) {
            for (i in 0 until channelThumbnail.length()) {
                val obj = channelThumbnail.optJSONObject(i) ?: continue
                var url = obj.optString("url")
                if (url.startsWith("//")) url = "https:$url"
                val w = obj.optInt("width", 48)
                val h = obj.optInt("height", 48)
                uploaderAvatars.add(Image(url, h, w, Image.ResolutionLevel.MEDIUM))
            }
        }

        val thumbnails = extractThumbnails(json, videoId)

        var durationSeconds = 0L
        json.optJSONObject("lengthText")?.let { lengthObj ->
            val text = parseRunsOrSimpleText(lengthObj) ?: ""
            durationSeconds = parseDurationToSeconds(text)
        }
        if (durationSeconds <= 0) {
            val secStr = json.optString("lengthSeconds")
            if (secStr.isNotEmpty()) {
                durationSeconds = secStr.toLongOrNull() ?: 0L
            }
        }
        if (durationSeconds <= 0) {
            json.optJSONArray("thumbnailOverlays")?.let { overlays ->
                for (i in 0 until overlays.length()) {
                    val overlayObj = overlays.optJSONObject(i) ?: continue
                    val timeStatusRenderer = overlayObj.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                    if (timeStatusRenderer != null) {
                        val text = parseRunsOrSimpleText(timeStatusRenderer.optJSONObject("text")) ?: ""
                        if (text.isNotEmpty() && !text.lowercase().contains("live")) {
                            durationSeconds = parseDurationToSeconds(text)
                            if (durationSeconds > 0) break
                        }
                    }
                }
            }
        }

        var viewCount = -1L
        val viewText = parseRunsOrSimpleText(json.optJSONObject("viewCountText") ?: json.optJSONObject("shortViewCountText"))
        if (!viewText.isNullOrEmpty()) {
            viewCount = parseViewCount(viewText)
        }

        val uploadDateText = parseRunsOrSimpleText(json.optJSONObject("publishedTimeText")) ?: ""

        val isLive = json.optJSONObject("badges")?.toString()?.lowercase()?.contains("live") == true ||
            json.optJSONObject("thumbnailOverlays")?.toString()?.lowercase()?.contains("live") == true ||
            json.has("upcomingEventData")
        val streamType = if (isLive) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM

        var isMembersOnly = false
        val badgesObj = json.optJSONArray("badges")
        if (badgesObj != null) {
            for (i in 0 until badgesObj.length()) {
                val badge = badgesObj.optJSONObject(i) ?: continue
                val badgeRenderer = badge.optJSONObject("metadataBadgeRenderer")
                val style = badgeRenderer?.optString("style") ?: badge.optString("style")
                val label = badgeRenderer?.optString("label")?.ifEmpty { parseRunsOrSimpleText(badgeRenderer.optJSONObject("text")) ?: "" } ?: ""
                if (style.contains("MEMBERS_ONLY") || label.lowercase().contains("members only")) {
                    isMembersOnly = true
                    break
                }
            }
        }
        if (!isMembersOnly && json.toString().contains("MEMBERS_ONLY")) {
            isMembersOnly = true
        }

        val item = StreamInfoItem(
            ServiceList.YouTube.serviceId,
            "$YOUTUBE_BASE_URL/watch?v=$videoId",
            title,
            streamType
        )
        item.uploaderName = uploaderName
        item.uploaderUrl = uploaderUrl
        item.uploaderAvatars = uploaderAvatars
        item.thumbnails = thumbnails
        item.duration = durationSeconds
        item.viewCount = viewCount
        item.textualUploadDate = uploadDateText

        if (isMembersOnly) {
            item.contentAvailability = ContentAvailability.MEMBERSHIP
        }

        return item
    }

    private fun parseLockupViewModel(json: JSONObject): StreamInfoItem? {
        val contentId = json.optString("contentId").takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("rendererContext")
                ?.optJSONObject("commandContext")
                ?.optJSONObject("onTap")
                ?.optJSONObject("innertubeCommand")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("onTap")
                ?.optJSONObject("innertubeCommand")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("rendererContext")
                ?.optJSONObject("commandContext")
                ?.optJSONObject("onTap")
                ?.optJSONObject("innertubeCommand")
                ?.optJSONObject("reelWatchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.isNotEmpty() }

        val contentType = json.optString("contentType")
        if (contentType == "LOCKUP_CONTENT_TYPE_SHORTS") {
            return null // Ignore Shorts
        }

        try {
            val nanoJson = com.grack.nanojson.JsonParser.`object`().from(json.toString())
            val extractor = YoutubeStreamInfoItemExtractor(nanoJson, null)
            if (extractor.isShortFormContent || extractor.url.contains("/shorts/")) {
                return null // Ignore Shorts
            }
            val item = StreamInfoItem(
                ServiceList.YouTube.serviceId,
                extractor.url,
                extractor.name,
                extractor.streamType
            )
            item.uploaderName = extractor.uploaderName ?: ""
            item.uploaderUrl = extractor.uploaderUrl ?: ""
            item.uploaderAvatars = extractor.uploaderAvatars
            item.thumbnails = extractor.thumbnails
            item.duration = extractor.duration
            item.viewCount = extractor.viewCount
            item.textualUploadDate = extractor.textualUploadDate ?: ""
            item.isShortFormContent = extractor.isShortFormContent
            item.contentAvailability = extractor.contentAvailability
            if (item.name.isNotEmpty() && item.name != "YouTube Video" && item.uploaderName.isNotEmpty()) {
                return item
            }
        } catch (e: Exception) {
            // Fallback to direct JSON extraction
        }

        if (contentId.isNullOrEmpty()) return null

        val title = extractTitle(json)
        val thumbnails = extractThumbnails(json, contentId)

        var uploaderName = extractUploaderName(json)
        var uploaderUrl = ""
        var viewCount = -1L
        var uploadDateText = ""

        val metadataObj = json.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("lockupMetadataViewModel")
            ?: json.optJSONObject("metadata")
            ?: json.optJSONObject("lockupMetadata")
        val metadataLines = metadataObj?.optJSONArray("metadataLines")
        if (metadataLines != null && metadataLines.length() > 0) {
            for (i in 0 until metadataLines.length()) {
                val lineObj = metadataLines.optJSONObject(i) ?: continue
                val lineItems = lineObj.optJSONArray("lineItems") ?: continue
                for (j in 0 until lineItems.length()) {
                    val itemObj = lineItems.optJSONObject(j) ?: continue
                    val textObj = itemObj.optJSONObject("text")
                    val textStr = parseRunsOrSimpleText(textObj) ?: continue

                    itemObj.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.let { browseEp ->
                        val canonical = browseEp.optString("canonicalBaseUrl")
                        val browseId = browseEp.optString("browseId")
                        if (uploaderUrl.isEmpty()) {
                            uploaderUrl = when {
                                canonical.isNotEmpty() -> "$YOUTUBE_BASE_URL$canonical"
                                browseId.isNotEmpty() -> "$YOUTUBE_BASE_URL/channel/$browseId"
                                else -> ""
                            }
                        }
                    }

                    if (textStr.contains("view") || textStr.contains("views") || textStr.contains("watching")) {
                        viewCount = parseViewCount(textStr)
                    } else if (textStr.contains("ago") || textStr.contains("Streamed") || textStr.contains("Premiered")) {
                        uploadDateText = textStr
                    } else if (uploaderName.isEmpty() && !textStr.contains("subscribers")) {
                        uploaderName = textStr
                    }
                }
            }
        }

        var durationSeconds = 0L
        var isLive = false
        var isMembersOnly = false

        if (contentType == "LOCKUP_CONTENT_TYPE_LIVE") {
            isLive = true
        }

        val jsonStr = json.toString()
        if (jsonStr.contains("MEMBERS_ONLY") || jsonStr.lowercase().contains("members only")) {
            isMembersOnly = true
        }

        val overlays = json.optJSONArray("overlays")
            ?: json.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")?.optJSONArray("overlays")
        if (overlays != null && overlays.length() > 0) {
            for (i in 0 until overlays.length()) {
                val overlayObj = overlays.optJSONObject(i) ?: continue
                val timeStatusRenderer = overlayObj.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                    ?: overlayObj.optJSONObject("timeStatusViewModel")
                if (timeStatusRenderer != null) {
                    val style = timeStatusRenderer.optString("style")
                    val text = parseRunsOrSimpleText(timeStatusRenderer.optJSONObject("text"))
                        ?: timeStatusRenderer.optString("text")
                    if (style.lowercase().contains("live") || text.lowercase().contains("live")) {
                        isLive = true
                    } else if (text.isNotEmpty()) {
                        durationSeconds = parseDurationToSeconds(text)
                    }
                }

                val badgeViewModel = overlayObj.optJSONObject("lockupBadgeViewModel")
                    ?: overlayObj.optJSONObject("badgeViewModel")
                if (badgeViewModel != null) {
                    val label = badgeViewModel.optString("label")
                        .ifEmpty { parseRunsOrSimpleText(badgeViewModel.optJSONObject("text")) ?: "" }
                    if (label.lowercase().contains("live")) {
                        isLive = true
                    }
                    if (label.lowercase().contains("members only")) {
                        isMembersOnly = true
                    }
                }
            }
        }

        val streamType = if (isLive) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM

        val item = StreamInfoItem(
            ServiceList.YouTube.serviceId,
            "$YOUTUBE_BASE_URL/watch?v=$contentId",
            title,
            streamType
        )
        item.uploaderName = uploaderName
        item.uploaderUrl = uploaderUrl
        item.thumbnails = thumbnails
        item.duration = durationSeconds
        item.viewCount = viewCount
        item.textualUploadDate = uploadDateText

        if (isMembersOnly) {
            item.contentAvailability = ContentAvailability.MEMBERSHIP
        }

        return item
    }

    private fun parseShortsLockupViewModel(json: JSONObject): StreamInfoItem? {
        val contentId = json.optString("contentId").takeIf { it.isNotEmpty() }
            ?: json.optString("entityId").takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")?.optString("videoId")?.takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("rendererContext")?.optJSONObject("commandContext")?.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")?.optString("videoId")?.takeIf { it.isNotEmpty() }
            ?: return null

        val title = extractTitle(json)
        val uploaderName = extractUploaderName(json)
        val thumbnails = extractThumbnails(json, contentId)

        var viewCount = -1L
        val secondaryText = json.optJSONObject("overlayMetadata")?.optJSONObject("secondaryText")
        val viewText = parseRunsOrSimpleText(secondaryText)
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
        val uploaderName = extractUploaderName(json)
        val thumbnails = extractThumbnails(json, videoId)

        var viewCount = -1L
        val viewText = parseRunsOrSimpleText(json.optJSONObject("viewCountText"))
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
        if (jsonObj == null) return null
        if (jsonObj.has("content")) {
            val content = jsonObj.optString("content")
            if (content.isNotEmpty()) return content
        }
        if (jsonObj.has("simpleText")) {
            val simple = jsonObj.optString("simpleText")
            if (simple.isNotEmpty()) return simple
        }
        val runs = jsonObj.optJSONArray("runs")
        if (runs != null && runs.length() > 0) {
            val sb = StringBuilder()
            for (i in 0 until runs.length()) {
                val run = runs.optJSONObject(i) ?: continue
                val text = run.optString("text")
                if (text.isNotEmpty()) sb.append(text)
            }
            val text = sb.toString()
            if (text.isNotEmpty()) return text
        }
        return null
    }

    private fun parseDurationToSeconds(text: String): Long {
        if (text.isEmpty()) return 0L
        val parts = text.trim().split(":").map { it.trim() }
        return try {
            when (parts.size) {
                1 -> parts[0].toLongOrNull() ?: 0L
                2 -> (parts[0].toLongOrNull() ?: 0L) * 60 + (parts[1].toLongOrNull() ?: 0L)
                3 -> (parts[0].toLongOrNull() ?: 0L) * 3600 + (parts[1].toLongOrNull() ?: 0L) * 60 + (parts[2].toLongOrNull() ?: 0L)
                else -> 0L
            }
        } catch (e: Exception) {
            0L
        }
    }

    private fun parseViewCount(text: String): Long {
        if (text.isEmpty()) return -1L
        val lower = text.lowercase().replace(",", "").trim()
        if (lower.contains("no views")) return 0L

        val regex = Regex("""([\d.]+)\s*([kmb])?""")
        val match = regex.find(lower) ?: return -1L
        val numStr = match.groupValues[1]
        val unit = match.groupValues[2]

        val number = numStr.toDoubleOrNull() ?: return -1L
        val multiplier = when (unit) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            else -> 1.0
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
                val title = parseRunsOrSimpleText(header?.optJSONObject("accountName"))
                if (!title.isNullOrEmpty()) return title
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse account name", e)
        }
        return null
    }
}
