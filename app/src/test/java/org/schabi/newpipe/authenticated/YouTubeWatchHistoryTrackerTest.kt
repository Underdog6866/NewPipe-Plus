package org.schabi.newpipe.authenticated

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

class YouTubeWatchHistoryTrackerTest {

    @Test
    fun testGetSapisidHashValidCookie() {
        val cookies = "__Secure-3PAPISID=test_sapisid_value_12345; SID=abcdef"
        val hash = YoutubeAuthenticatedExtractor.getSapisidHash(cookies)

        assertNotNull(hash)
        assertTrue(hash!!.startsWith("SAPISIDHASH "))
        val parts = hash.substringAfter("SAPISIDHASH ").split("_")
        assertEquals(2, parts.size)
        assertTrue(parts[0].toLong() > 0)
        assertEquals(40, parts[1].length) // SHA-1 hex string length
    }

    @Test
    fun testGetSapisidHashFallbackSapisid() {
        val cookies = "SAPISID=test_fallback_sapisid; OTHER=123"
        val hash = YoutubeAuthenticatedExtractor.getSapisidHash(cookies)

        assertNotNull(hash)
        assertTrue(hash!!.startsWith("SAPISIDHASH "))
    }

    @Test
    fun testGetSapisidHashInvalidCookie() {
        val hashNull = YoutubeAuthenticatedExtractor.getSapisidHash(null)
        assertNull(hashNull)

        val hashEmpty = YoutubeAuthenticatedExtractor.getSapisidHash("")
        assertNull(hashEmpty)

        val hashNoSapisid = YoutubeAuthenticatedExtractor.getSapisidHash("PREF=f2=8000000; VISITOR_INFO1_LIVE=xyz")
        assertNull(hashNoSapisid)
    }

    @Test
    fun testTrackerLifecycleMethodsDoNotCrash() {
        val youtubeServiceId = ServiceList.YouTube.serviceId
        val videoId = "dQw4w9WgXcQ"
        val videoUrl = "https://www.youtube.com/watch?v=$videoId"

        // Test startSession for non-logged-in user (should gracefully skip without throwing)
        YouTubeWatchHistoryTracker.startSession(
            serviceId = youtubeServiceId,
            videoUrl = videoUrl,
            videoId = videoId,
            durationSec = 212L,
            initialPositionMs = 0L
        )

        // Test progress, pause, resume, seek, completion, and stop calls
        YouTubeWatchHistoryTracker.onProgress(10000L)
        YouTubeWatchHistoryTracker.onPause(15000L)
        YouTubeWatchHistoryTracker.onResume(15000L)
        YouTubeWatchHistoryTracker.onSeek(15000L, 60000L)
        YouTubeWatchHistoryTracker.onCompleted(212000L)
        YouTubeWatchHistoryTracker.stopSession()
    }

    @Test
    fun testNonYoutubeServiceIgnored() {
        val soundCloudServiceId = 1 // Non-YouTube service
        YouTubeWatchHistoryTracker.startSession(
            serviceId = soundCloudServiceId,
            videoUrl = "https://soundcloud.com/test/track",
            videoId = "track",
            durationSec = 180L,
            initialPositionMs = 0L
        )
        // Should ignore non-YouTube service
        YouTubeWatchHistoryTracker.onProgress(5000L)
        YouTubeWatchHistoryTracker.stopSession()
    }
}
