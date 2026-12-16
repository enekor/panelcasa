package com.n3k0chan.panelcasa

import com.n3k0chan.panelcasa.net.Fetcher
import java.io.File

/**
 * Teselas del mapa de OpenStreetMap para elegir paradas. Las descarga la app (no el WebView) para
 * identificarse con su User-Agent, como piden las normas de uso de OSM, y validar con las raíces
 * empaquetadas. Se guardan en la caché 30 días; como mucho [MAX_FILES] ficheros (~25 MB).
 */
class TileCache(private val dir: File, private val fetcher: Fetcher, private val clock: () -> Long = System::currentTimeMillis) {
    init {
        dir.mkdirs()
    }

    /** PNG de la tesela, o null si no hay red ni copia guardada. Solo coordenadas válidas: nada de URL arbitrarias. */
    fun get(z: Int, x: Int, y: Int): ByteArray? {
        if (z !in 0..19) return null
        val n = 1 shl z
        if (x !in 0 until n || y !in 0 until n) return null
        val f = File(dir, "${z}_${x}_$y.png")
        if (f.isFile && clock() - f.lastModified() < MAX_AGE_MS) return f.readBytes()
        val fresh = runCatching { fetcher.get("https://tile.openstreetmap.org/$z/$x/$y.png", maxBytes = 512 * 1024) }.getOrNull()
        val body = fresh?.body
        if (fresh != null && fresh.ok && body != null) {
            runCatching {
                f.writeBytes(body)
                prune()
            }
            return body
        }
        // Sin red: mejor una tesela vieja que un hueco.
        return if (f.isFile) f.readBytes() else null
    }

    private fun prune() {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES + MAX_FILES / 4).forEach { it.delete() }
    }

    companion object {
        const val MAX_FILES = 1500
        const val MAX_AGE_MS = 30L * 24 * 3600 * 1000

        private val TILE = Regex("^https://tile\\.openstreetmap\\.org/(\\d{1,2})/(\\d{1,7})/(\\d{1,7})\\.png$")

        /** «https://tile.openstreetmap.org/17/62228/49840.png» → (17, 62228, 49840). */
        fun parse(url: String): Triple<Int, Int, Int>? =
            TILE.find(url)?.groupValues?.let { Triple(it[1].toInt(), it[2].toInt(), it[3].toInt()) }
    }
}
