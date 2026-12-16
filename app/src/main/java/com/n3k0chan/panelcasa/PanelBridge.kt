package com.n3k0chan.panelcasa

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

/**
 * Lo que el panel web puede pedir a la app (window.PanelNative). El WebView solo carga los ficheros
 * empaquetados y no navega a ningún sitio, así que nadie más puede llamar a estos métodos.
 * Se ejecutan en un hilo del WebView: todo se pasa al hilo principal y se validan los valores.
 */
class PanelBridge(private val app: PanelApp) {
    private val main = Handler(Looper.getMainLooper())

    /** Tras deslizar: columnas que se ven (separadas por comas) y posición de la primera. */
    @JavascriptInterface
    fun columnsShown(csv: String, start: Int) {
        val cols = csv.split(',').filter { it in Columns.ALL }.toSet()
        main.post {
            app.prefs.columnStart = Columns.clampStart(start, app.prefs.columns.size)
            app.engine.setVisibleColumns(cols)
        }
    }

    @JavascriptInterface
    fun startTimer(seconds: Int) {
        main.post { app.timers.start(seconds) }
    }

    @JavascriptInterface
    fun addToTimer(id: Int, seconds: Int) {
        main.post { app.timers.add(id, seconds) }
    }

    @JavascriptInterface
    fun cancelTimer(id: Int) {
        main.post { app.timers.cancel(id) }
    }

    @JavascriptInterface
    fun stopRinging() {
        main.post { app.timers.stopRinging() }
    }

    companion object {
        const val NAME = "PanelNative"
    }
}
