package com.n3k0chan.panelcasa.emt

import java.io.BufferedReader
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Paradas de la EMT empaquetadas en la app (sacadas del GTFS abierto de la EMT, licencia ODC-BY), para
 * buscar en el mapa sin red ni cuenta. Una línea por parada: `número|nombre|latitud|longitud`.
 * Las paradas que devuelve llevan el código del CRTM («6_72»).
 * ~4.900 paradas en arrays planos: unos 200 KB de memoria, solo mientras el mapa está abierto.
 */
class StopIndex private constructor(
    private val ids: Array<String>,
    private val names: Array<String>,
    private val lats: DoubleArray,
    private val lons: DoubleArray,
) {
    val size get() = ids.size

    /** Paradas a menos de [radiusM] metros, de la más cercana a la más lejana; como mucho [limit]. */
    fun near(lat: Double, lon: Double, radiusM: Int, limit: Int = 30): List<EmtStop> {
        // A esta escala basta la aproximación plana (error < 1 m en 500 m).
        val kx = M_PER_DEG * cos(Math.toRadians(lat))
        val r2 = radiusM.toDouble() * radiusM
        val hits = ArrayList<Pair<Int, Double>>()
        for (i in ids.indices) {
            val dy = (lats[i] - lat) * M_PER_DEG
            val dx = (lons[i] - lon) * kx
            val d2 = dx * dx + dy * dy
            if (d2 <= r2) hits.add(i to d2)
        }
        return hits.sortedBy { it.second }.take(limit).map { (i, d2) ->
            EmtStop("6_" + ids[i], names[i], lats[i], lons[i], meters = sqrt(d2).roundToInt())
        }
    }

    /** Por número de la marquesina («72»). */
    fun byNumber(number: String): EmtStop? {
        val i = ids.indexOf(number)
        return if (i < 0) null else EmtStop("6_" + ids[i], names[i], lats[i], lons[i])
    }

    companion object {
        private const val M_PER_DEG = 111_320.0

        /** Lee el formato empaquetado; ignora las líneas que no lo cumplen. */
        fun read(reader: BufferedReader): StopIndex {
            val ids = ArrayList<String>(5000)
            val names = ArrayList<String>(5000)
            val lats = ArrayList<Double>(5000)
            val lons = ArrayList<Double>(5000)
            reader.forEachLine { line ->
                val p = line.split('|')
                if (p.size != 4) return@forEachLine
                val lat = p[2].toDoubleOrNull() ?: return@forEachLine
                val lon = p[3].toDoubleOrNull() ?: return@forEachLine
                if (p[0].isEmpty() || p[0].any { !it.isDigit() }) return@forEachLine
                ids.add(p[0]); names.add(p[1]); lats.add(lat); lons.add(lon)
            }
            return StopIndex(ids.toTypedArray(), names.toTypedArray(), lats.toDoubleArray(), lons.toDoubleArray())
        }
    }
}
