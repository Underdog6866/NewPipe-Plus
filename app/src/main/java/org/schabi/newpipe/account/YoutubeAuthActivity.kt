package org.schabi.newpipe.account

import android.annotation.SuppressLint
import android.os.Bundle
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.authenticated.YoutubeAuthenticatedExtractor

class YoutubeAuthActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_youtube_auth)

        webView = findViewById(R.id.webview_auth)
        setupWebView()
        webView.loadUrl("https://www.youtube.com/signin")
    }

    private fun setupWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        val chromeUserAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UD1A.230803.041) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            userAgentString = chromeUserAgent
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)

                if (url != null && (url.contains("youtube.com") || url.contains("myaccount.google.com"))) {
                    view?.postDelayed({
                        val cookies = cookieManager.getCookie("https://www.youtube.com") ?: ""
                        val hasAuthCookie = cookies.contains("SAPISID=") ||
                            cookies.contains("__Secure-3PAPISID=") ||
                            cookies.contains("SID=") ||
                            cookies.contains("LOGIN_INFO=")

                        if (hasAuthCookie) {
                            AccountManager.getInstance().setYoutubeCookies(cookies)
                            AccountManager.getInstance().setLoggedIn(true)

                            YoutubeAuthenticatedExtractor.fetchAccountName()
                                .subscribe({ name ->
                                    Log.d("YoutubeAuthActivity", "Account authenticated for: $name")
                                }, { err ->
                                    Log.e("YoutubeAuthActivity", "Failed to fetch account name", err)
                                })

                            Toast.makeText(this@YoutubeAuthActivity, "Authentication successful!", Toast.LENGTH_SHORT).show()
                            finish()
                        }
                    }, 1000)
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        webView.apply {
            stopLoading()
            destroy()
        }
    }
}
