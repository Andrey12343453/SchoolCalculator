package com.schoolcalculator

import android.app.Activity
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.graphics.Color
import android.view.View
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var webView: WebView

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(238, 243, 251)
        window.navigationBarColor = Color.rgb(238, 243, 251)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        webView = WebView(this).apply {
            setBackgroundColor(Color.rgb(238, 243, 251))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            addJavascriptInterface(object {
                @JavascriptInterface
                fun checkForUpdates() {
                    UpdateChecker.check(this@MainActivity, true, this@MainActivity::updatePageStatus)
                }
            }, "SchoolCalculatorUpdater")
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            loadUrl("file:///android_asset/school_calculator.html")
        }
        setContentView(webView)
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) UpdateChecker.check(this, false)
    }

    private fun updatePageStatus(message: String) {
        if (!::webView.isInitialized) return
        val safeMessage = JSONObject.quote(message)
        webView.post {
            webView.evaluateJavascript(
                "window.setUpdateStatus && window.setUpdateStatus($safeMessage);",
                null
            )
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("SchoolCalculatorUpdater")
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        super.onDestroy()
    }
}
