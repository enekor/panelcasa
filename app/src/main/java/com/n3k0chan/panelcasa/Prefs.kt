package com.n3k0chan.panelcasa

import android.content.Context
import com.n3k0chan.panelcasa.emt.EmtStop
import com.n3k0chan.panelcasa.renfe.DisplayMode
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Ajustes del usuario. Sin secretos: no hay tokens ni cuentas. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("panel", Context.MODE_PRIVATE)

    var stationId: String?
        get() = sp.getString(KEY_STATION, null)
        set(v) = sp.edit().putString(KEY_STATION, v).apply()

    var displayMode: DisplayMode
        get() = runCatching { DisplayMode.valueOf(sp.getString(KEY_MODE, null) ?: "AUTO") }.getOrDefault(DisplayMode.AUTO)
        set(v) = sp.edit().putString(KEY_MODE, v.name).apply()

    /** Trenes por sentido en la presentación por sentidos (A). Si no caben, la columna se desplaza. */
    var trainsPerDirection: Int
        get() = sp.getInt(KEY_PER_DIRECTION, 2).coerceIn(1, MAX_TRAINS)
        set(v) = sp.edit().putInt(KEY_PER_DIRECTION, v.coerceIn(1, MAX_TRAINS)).apply()

    /** Trenes de la lista única (B). */
    var trainsSingleList: Int
        get() = sp.getInt(KEY_SINGLE_LIST, 4).coerceIn(1, MAX_TRAINS)
        set(v) = sp.edit().putInt(KEY_SINGLE_LIST, v.coerceIn(1, MAX_TRAINS)).apply()

    /** Columnas del panel, en orden. */
    var columns: List<String>
        get() = Columns.parse(sp.getString(KEY_COLUMNS, null))
        set(v) = sp.edit().putString(KEY_COLUMNS, Columns.parse(v.joinToString(",")).joinToString(",")).apply()

    /** Primera columna visible: el panel se queda donde se dejó, también tras reiniciar. */
    var columnStart: Int
        get() = Columns.clampStart(sp.getInt(KEY_COLUMN_START, 0), columns.size)
        set(v) = sp.edit().putInt(KEY_COLUMN_START, v).apply()

    /**
     * Paradas de autobús registradas (EMT e interurbanos), en el orden de la columna. La v3 guardaba solo
     * el número de las de la EMT («72»): se convierte al código del CRTM («6_72»).
     */
    var emtStops: List<EmtStop>
        get() = runCatching { json.decodeFromString(stopsSerializer, sp.getString(KEY_EMT_STOPS, null) ?: "[]") }
            .getOrDefault(emptyList())
            .map { if (it.id.isNotEmpty() && it.id.all { c -> c.isDigit() }) it.copy(id = "6_" + it.id) else it }
        set(v) = sp.edit().putString(KEY_EMT_STOPS, json.encodeToString(stopsSerializer, v.distinctBy { it.id })).apply()

    /** Temporizadores en marcha o sonando, en JSON (ver [Timers]). */
    var timersJson: String
        get() = sp.getString(KEY_TIMERS, null) ?: "[]"
        set(v) = sp.edit().putString(KEY_TIMERS, v).apply()

    /** Siguiente identificador de temporizador (también es el código de su alarma). */
    fun nextTimerId(): Int {
        val id = sp.getInt(KEY_TIMER_SEQ, 0).let { if (it >= 1_000_000) 1 else it + 1 }
        sp.edit().putInt(KEY_TIMER_SEQ, id).apply()
        return id
    }

    /** Coordenadas manuales para la meteo; null = las de la estación. */
    var manualCoords: Pair<Double, Double>?
        get() {
            val lat = sp.getString(KEY_LAT, null)?.toDoubleOrNull() ?: return null
            val lon = sp.getString(KEY_LON, null)?.toDoubleOrNull() ?: return null
            return lat to lon
        }
        set(v) = sp.edit().apply {
            if (v == null) { remove(KEY_LAT); remove(KEY_LON) } else { putString(KEY_LAT, v.first.toString()); putString(KEY_LON, v.second.toString()) }
        }.apply()

    /** Componentes («paquete/clase») de las apps fijadas, en orden. */
    var pinnedApps: List<String>
        get() = sp.getString(KEY_PINNED, "")!!.split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString(KEY_PINNED, v.joinToString("\n")).apply()

    var pinnedInitialized: Boolean
        get() = sp.getBoolean(KEY_PINNED_INIT, false)
        set(v) = sp.edit().putBoolean(KEY_PINNED_INIT, v).apply()

    /** Brillo de la ventana del panel en %, o -1 para usar el del sistema. */
    var brightness: Int
        get() = sp.getInt(KEY_BRIGHTNESS, -1)
        set(v) = sp.edit().putInt(KEY_BRIGHTNESS, v).apply()

    companion object {
        /** Límite de trenes por bloque: suficiente para ver más de una hora en un nudo como Atocha. */
        const val MAX_TRAINS = 30
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val stopsSerializer = ListSerializer(EmtStop.serializer())
        private const val KEY_COLUMNS = "columns"
        private const val KEY_COLUMN_START = "column_start"
        private const val KEY_EMT_STOPS = "emt_stops"
        private const val KEY_TIMERS = "timers"
        private const val KEY_TIMER_SEQ = "timer_seq"
        private const val KEY_PER_DIRECTION = "trains_per_direction"
        private const val KEY_SINGLE_LIST = "trains_single_list"
        private const val KEY_STATION = "station_id"
        private const val KEY_MODE = "display_mode"
        private const val KEY_LAT = "manual_lat"
        private const val KEY_LON = "manual_lon"
        private const val KEY_PINNED = "pinned_apps"
        private const val KEY_PINNED_INIT = "pinned_init"
        private const val KEY_BRIGHTNESS = "brightness"
    }
}
