package com.bustool.bus1878

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.bustool.bus1878.databinding.ActivityMainBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pendingRouteKey: String? = null
    private var pageReady = false

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Geolocation callbacks handled by WebChromeClient */ }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        pendingRouteKey = intent.getStringExtra(EXTRA_ROUTE_KEY)
        requestLocationIfNeeded()

        binding.webView.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.setGeolocationEnabled(true)
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            addJavascriptInterface(AndroidBusBridge(), "AndroidBusBridge")

            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: GeolocationPermissions.Callback?
                ) {
                    callback?.invoke(origin, true, false)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pageReady = true
                    pendingRouteKey?.let { key ->
                        focusRouteInWebView(key)
                        pendingRouteKey = null
                    }
                }
            }

            loadUrl("file:///android_asset/map.html")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val routeKey = intent.getStringExtra(EXTRA_ROUTE_KEY)
        if (!routeKey.isNullOrEmpty()) {
            if (pageReady) {
                focusRouteInWebView(routeKey)
            } else {
                pendingRouteKey = routeKey
            }
        }
    }

    private fun focusRouteInWebView(routeKey: String) {
        val safeKey = JSONObject.quote(routeKey)
        binding.webView.evaluateJavascript("window.focusRouteFromAndroid($safeKey);", null)
    }

    private fun requestLocationIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            locationPermLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        binding.webView.destroy()
    }

    inner class AndroidBusBridge {
        @JavascriptInterface
        fun requestGeometries() {
            scope.launch {
                val geom = Bus1878Repository.fetchAllGeometries(applicationContext)
                val quoted = JSONObject.quote(geom.toString())
                binding.webView.evaluateJavascript("window.onAndroidGeometries($quoted);", null)
            }
        }

        @JavascriptInterface
        fun requestStatuses() {
            scope.launch {
                val status = Bus1878Repository.fetchAllStatuses(applicationContext)
                Bus1878WidgetProvider.refreshAllWidgets(applicationContext)
                val quoted = JSONObject.quote(status.toString())
                binding.webView.evaluateJavascript("window.onAndroidStatuses($quoted);", null)
            }
        }
    }

    companion object {
        const val EXTRA_ROUTE_KEY = "extra_route_key"
    }
}
