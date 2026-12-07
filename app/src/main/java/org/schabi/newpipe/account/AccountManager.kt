package org.schabi.newpipe.account

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.NonNull
import androidx.annotation.Nullable

class AccountManager private constructor(context: Context) {
    companion object {
        private const val PREFS_NAME = "account_prefs"
        private const val KEY_IS_LOGGED_IN = "is_logged_in"
        private const val KEY_YOUTUBE_COOKIES = "youtube_session_cookies"
        private const val KEY_YOUTUBE_ACCOUNT_NAME = "youtube_account_name"
        private const val KEY_YOUTUBE_ACCOUNT_ID = "youtube_account_id"

        @Volatile
        private var INSTANCE: AccountManager? = null

        @JvmStatic
        @NonNull
        fun init(@NonNull context: Context): AccountManager {
            return INSTANCE ?: synchronized(this) {
                val instance = AccountManager(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }

        @JvmStatic
        @NonNull
        fun getInstance(): AccountManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    try {
                        val appContext = org.schabi.newpipe.App.instance
                        init(appContext)
                    } catch (e: Throwable) {
                        throw IllegalStateException(
                            "AccountManager must be initialized with context before use.",
                            e
                        )
                    }
                }
            }
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isLoggedIn(): Boolean = prefs.getBoolean(KEY_IS_LOGGED_IN, false) || hasYoutubeCookies()

    fun hasYoutubeCookies(): Boolean = !getYoutubeCookies().isNullOrEmpty()

    fun setLoggedIn(loggedIn: Boolean) {
        prefs.edit().putBoolean(KEY_IS_LOGGED_IN, loggedIn).apply()
    }

    @Nullable
    fun getYoutubeCookies(): String? = prefs.getString(KEY_YOUTUBE_COOKIES, null)

    fun setYoutubeCookies(@NonNull cookies: String) {
        prefs.edit().putString(KEY_YOUTUBE_COOKIES, cookies).apply()
        if (cookies.isNotEmpty()) {
            setLoggedIn(true)
        }
    }

    fun clearYoutubeCookies() {
        prefs.edit().remove(KEY_YOUTUBE_COOKIES).apply()
    }

    @Nullable
    fun getYoutubeAccountName(): String? = prefs.getString(KEY_YOUTUBE_ACCOUNT_NAME, null)

    fun setYoutubeAccountName(@NonNull accountName: String) {
        prefs.edit().putString(KEY_YOUTUBE_ACCOUNT_NAME, accountName).apply()
    }

    @Nullable
    fun getYoutubeAccountId(): String? = prefs.getString(KEY_YOUTUBE_ACCOUNT_ID, null)

    fun setYoutubeAccountId(@NonNull accountId: String) {
        prefs.edit().putString(KEY_YOUTUBE_ACCOUNT_ID, accountId).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
