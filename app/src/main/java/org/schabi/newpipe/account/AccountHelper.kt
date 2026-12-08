package org.schabi.newpipe.account

/**
 * Helper class for managing YouTube account sessions and cookies
 */
object AccountHelper {

    /**
     * Clears all YouTube-related account data
     */
    @JvmStatic
    fun clearYoutubeAccountData() {
        val accountManager = AccountManager.getInstance()
        // Clear the YouTube cookies and set logged in to false
        accountManager.setLoggedIn(false)
        accountManager.clearYoutubeCookies()
        accountManager.setYoutubeAccountId("")
    }

    /**
     * Checks if a user is logged into YouTube
     */
    @JvmStatic
    fun isYoutubeLoggedIn(): Boolean {
        return try {
            AccountManager.getInstance().isLoggedIn()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Gets the YouTube account name (if logged in)
     */
    @JvmStatic
    fun getYoutubeAccountName(): String? {
        return AccountManager.getInstance().getYoutubeAccountName()
    }

    /**
     * Gets the YouTube account ID (if logged in)
     */
    @JvmStatic
    fun getYoutubeAccountId(): String? {
        return AccountManager.getInstance().getYoutubeAccountId()
    }
}
