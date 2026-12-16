package com.n3k0chan.panelcasa

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.n3k0chan.panelcasa.emt.EmtStop
import com.n3k0chan.panelcasa.emt.StopIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale

/**
 * Mapa para elegir paradas de autobús. Al tocar un punto se buscan las paradas cercanas: las de la EMT en la
 * lista empaquetada (assets/emt/paradas.txt, del GTFS abierto de la EMT) y las de interurbanos en la capa de
 * datos abiertos del CRTM (con red). Se propone la más próxima. El mapa es una página propia (assets/map) en un WebView; las teselas de OpenStreetMap
 * las descarga la app ([TileCache]) y cualquier otra petición de red se bloquea.
 * Solo vive mientras está abierto: al salir se libera toda su memoria.
 */
class MapPickerActivity : Activity() {
    private val scope = MainScope()
    private lateinit var app: PanelApp
    private lateinit var tiles: TileCache
    private var web: WebView? = null
    /** Últimas paradas encontradas: «Añadir» solo acepta una de ellas. */
    private var lastFound: List<EmtStop> = emptyList()
    /** Se lee al primer toque y se libera al cerrar el mapa. */
    private var index: StopIndex? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as PanelApp
        tiles = TileCache(File(cacheDir, "tiles"), app.fetcher)
        val lat = intent.getDoubleExtra(EXTRA_LAT, 40.4168)
        val lon = intent.getDoubleExtra(EXTRA_LON, -3.7038)
        val wv = WebView(this).apply {
            setBackgroundColor(0xFF0F1317.toInt())
            overScrollMode = View.OVER_SCROLL_NEVER
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                setGeolocationEnabled(false)
                setSupportZoom(false)
                builtInZoomControls = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                allowContentAccess = false
            }
            webViewClient = MapClient()
            addJavascriptInterface(MapBridge(), "MapNative")
        }
        web = wv
        setContentView(wv)
        wv.loadUrl(String.format(Locale.ROOT, "file:///android_asset/map/index.html?lat=%.6f&lon=%.6f", lat, lon))
    }

    private inner class MapClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        @Deprecated("API < 24")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = true

        /** Hilo del WebView: aquí se puede descargar sin bloquear la interfaz. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (url.startsWith("file:///android_asset/")) return null
            val tile = TileCache.parse(url) ?: return blocked()
            val png = tiles.get(tile.first, tile.second, tile.third) ?: return blocked()
            return WebResourceResponse("image/png", null, ByteArrayInputStream(png))
        }

        private fun blocked() = WebResourceResponse("text/plain", "utf-8", 404, "Bloqueado", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    /** Lo que puede pedir la página del mapa (window.MapNative). Hilo del WebView → hilo principal. */
    private inner class MapBridge {
        @JavascriptInterface
        fun searchAround(lat: Double, lon: Double) {
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return
            scope.launch { search(lat, lon) }
        }

        @JavascriptInterface
        fun addStop(id: String) {
            scope.launch {
                val found = lastFound.firstOrNull { it.id == id } ?: return@launch
                if (app.prefs.emtStops.none { it.id == id }) {
                    // Con red, el CRTM da el nombre de la marquesina y las líneas; si no, vale el de la lista.
                    val stop = runCatching { withContext(Dispatchers.IO) { app.emt.stop(id) } }.getOrNull()
                        ?.let { it.copy(lat = found.lat, lon = found.lon, lines = it.lines.ifEmpty { found.lines }) }
                        ?: found.copy(meters = -1)
                    if (app.prefs.emtStops.none { it.id == id }) {
                        app.prefs.emtStops = app.prefs.emtStops + stop
                        app.engine.emtChanged()
                    }
                }
                js("map.stopAdded(${JsonPrimitive(id)})")
            }
        }
    }

    private suspend fun search(lat: Double, lon: Double) {
        try {
            val idx = index ?: withContext(Dispatchers.IO) {
                assets.open(STOPS_ASSET).bufferedReader(Charsets.UTF_8).use { StopIndex.read(it) }
            }.also { index = it }
            // Los interurbanos necesitan red; sin ella se enseñan igualmente las de la EMT.
            val inter = runCatching { withContext(Dispatchers.IO) { app.emt.interurbanAround(lat, lon, RADIUS_M) } }
            inter.exceptionOrNull()?.let { app.diagnostics.error("mapa: paradas de interurbanos", it) }
            val found = (idx.near(lat, lon, RADIUS_M) + inter.getOrDefault(emptyList())).sortedBy { it.meters }.take(MAX_FOUND)
            lastFound = found
            val added = app.prefs.emtStops.map { it.id }.toSet()
            val payload = json.encodeToString(ListSerializer(EmtStop.serializer()), found)
            js("map.showStops($payload, ${JsonPrimitive(added.joinToString(","))})")
            if (inter.isFailure) message("Sin conexión: solo se ven las paradas de la EMT.")
        } catch (e: Exception) {
            app.diagnostics.error("mapa de paradas", e)
            message("No se pudo leer la lista de paradas.")
        }
    }

    private fun message(text: String) = js("map.showMessage(${JsonPrimitive(text)})")

    private fun js(code: String) {
        web?.evaluateJavascript("window.map&&$code", null)
    }

    override fun onDestroy() {
        scope.cancel()
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        /** Radio de búsqueda alrededor del punto tocado. */
        const val RADIUS_M = 350
        const val MAX_FOUND = 40
        const val STOPS_ASSET = "emt/paradas.txt"
        private val json = Json { encodeDefaults = true }
    }
}
