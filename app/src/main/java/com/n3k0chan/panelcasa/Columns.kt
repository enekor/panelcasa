package com.n3k0chan.panelcasa

/**
 * Columnas del panel. Se ven de dos en dos y se avanza deslizando; el orden y cuáles salen se eligen en ajustes.
 * Los identificadores son los que usa panel/app.js (atributo data-col).
 */
object Columns {
    const val METEO = "meteo"
    const val RENFE = "renfe"
    const val EMT = "emt"
    const val TIMERS = "timers"

    val ALL = listOf(METEO, RENFE, EMT, TIMERS)
    val DEFAULT = ALL

    fun label(id: String): String = when (id) {
        METEO -> "Tiempo"
        RENFE -> "Trenes de Cercanías"
        EMT -> "Autobuses EMT"
        TIMERS -> "Temporizadores"
        else -> id
    }

    /** Lista guardada → columnas válidas, sin repetir; si no queda ninguna, las de siempre. */
    fun parse(stored: String?): List<String> {
        val list = stored.orEmpty().split(',').map { it.trim() }.filter { it in ALL }.distinct()
        return list.ifEmpty { DEFAULT }
    }

    /** Primera columna visible, dentro de los límites: con 4 columnas, de 0 a 2. */
    fun clampStart(start: Int, count: Int): Int = start.coerceIn(0, maxOf(0, count - 2))

    /** Las dos (o una) columnas que se ven empezando en [start]. */
    fun visible(order: List<String>, start: Int): List<String> {
        val s = clampStart(start, order.size)
        return order.subList(s, minOf(order.size, s + 2))
    }
}
