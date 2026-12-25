package com.rodalaju.rental.ui.common

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.rodalaju.rental.data.GeoPoint
import com.rodalaju.rental.data.Polyline

/** Peta OpenStreetMap (Leaflet di WebView, tanpa API key): showroom, tujuan, rute, dan mobil. */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
class RouteMapView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : WebView(context, attrs) {

    /** Dipanggil saat pengguna mengetuk peta (memilih titik antar). */
    var onPick: ((GeoPoint) -> Unit)? = null

    private var ready = false
    private var routeJs: String? = null
    private var carJs: String? = null

    init {
        settings.javaScriptEnabled = true
        // Server ubin OSM mewajibkan identitas aplikasi.
        settings.userAgentString = settings.userAgentString + " RodaLaju-Android/1.0"
        addJavascriptInterface(object {
            @JavascriptInterface
            fun pick(lat: Double, lng: Double) {
                post { onPick?.invoke(GeoPoint(lat, lng)) }
            }
        }, "Android")
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                ready = true
                routeJs?.let { run(it) }
                carJs?.let { run(it) }
            }
        }
        fun asset(name: String) = context.assets.open("map/$name").bufferedReader().use { it.readText() }
        val html = asset("map.html").replace("/*CSS*/", asset("leaflet.css")).replace("/*JS*/", asset("leaflet.js"))
        loadDataWithBaseURL("https://rodalaju.app/", html, "text/html", "UTF-8", null)
    }

    fun showRoute(origin: GeoPoint, dest: GeoPoint?, polyline: String?) {
        val points = if (dest == null) emptyList()
            else polyline?.let(Polyline::decode)?.takeIf { it.size > 1 } ?: listOf(origin, dest)
        val js = "show(${origin.js()},${dest?.js() ?: "null"},[${points.joinToString(",") { it.js() }}])"
        if (js == routeJs) return
        routeJs = js
        if (ready) run(js)
    }

    /** [fraction] 0..1 dari panjang rute. */
    fun moveCar(fraction: Double) {
        val js = "drive($fraction)"
        carJs = js
        if (ready) run(js)
    }

    private fun run(js: String) = evaluateJavascript(js, null)

    private fun GeoPoint.js() = "[$lat,$lng]"

    /** Supaya geser peta tidak direbut ScrollView induk. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        return super.onTouchEvent(event)
    }
}
