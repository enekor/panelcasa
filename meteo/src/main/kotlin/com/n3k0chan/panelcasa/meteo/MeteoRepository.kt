package com.n3k0chan.panelcasa.meteo

import com.n3k0chan.panelcasa.net.Fetcher
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Descarga la previsión de Open-Meteo (gratuita, sin clave, CC BY 4.0) como mucho cada [minIntervalMs].
 * La respuesta (~1,5 KB) se valida antes de guardarla: si no es válida se conserva la anterior.
 * La respuesta leída se guarda en memoria, así que [forecast] no vuelve a leer el fichero cada minuto.
 */
class MeteoRepository(
    private val dir: File,
    private val fetcher: Fetcher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val minIntervalMs: Long = REFRESH_MS,
) {
    @Serializable
    data class State(
        val lat: Double = 0.0,
        val lon: Double = 0.0,
        val fetchedAt: Long = 0,
    )

    enum class Outcome { UPDATED, SKIPPED }

    private val stateFile = File(dir, "openmeteo_state.json")
    private val bodyFile = File(dir, "openmeteo.json")

    @Volatile
    private var cache: OpenMeteoData? = null

    init {
        dir.mkdirs()
        // Restos de la versión con Met.no.
        File(dir, "meteo.json").delete()
        File(dir, "meteo_state.json").delete()
    }

    fun state(): State = try {
        if (stateFile.isFile) json.decodeFromString(State.serializer(), stateFile.readText()) else State()
    } catch (e: Exception) {
        State()
    }

    /** Momento a partir del cual se puede volver a pedir. */
    fun nextAllowedAt(): Long = state().fetchedAt + minIntervalMs

    @Throws(IOException::class)
    fun refresh(lat: Double, lon: Double): Outcome {
        val la = round4(lat)
        val lo = round4(lon)
        val s = state()
        val now = clock()
        val sameLocation = s.lat == la && s.lon == lo && bodyFile.isFile
        if (sameLocation && now in s.fetchedAt until s.fetchedAt + minIntervalMs) return Outcome.SKIPPED

        val resp = fetcher.get(url(la, lo), maxBytes = 256 * 1024)
        val body = resp.body
        if (!resp.ok || body == null) throw IOException("Open-Meteo: HTTP ${resp.code}")
        val text = String(body, Charsets.UTF_8)
        // Validar antes de guardar: si la respuesta no es válida se conserva la anterior.
        val data = OpenMeteoData.parse(text, now)
        writeAtomic(bodyFile, text)
        writeAtomic(stateFile, json.encodeToString(State.serializer(), State(la, lo, now)))
        cache = data
        return Outcome.UPDATED
    }

    /** Previsión a partir de la última respuesta guardada, calculada para [now]. */
    fun forecast(now: Instant): Forecast? {
        val data = cache ?: load()?.also { cache = it } ?: return null
        return data.forecast(now)
    }

    private fun load(): OpenMeteoData? = try {
        if (bodyFile.isFile) OpenMeteoData.parse(bodyFile.readText(), state().fetchedAt) else null
    } catch (e: IOException) {
        null
    }

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (f.exists() && !f.delete()) throw IOException("No se puede sustituir $f")
        if (!tmp.renameTo(f)) throw IOException("No se puede guardar $f")
    }

    companion object {
        /** Los modelos regionales de Open-Meteo se actualizan cada hora; el valor «actual», cada 15 minutos. */
        const val REFRESH_MS = 15 * 60_000L
        private const val BASE = "https://api.open-meteo.com/v1/forecast"
        private const val FIELDS = "&current=temperature_2m,weather_code,is_day" +
            "&hourly=temperature_2m,weather_code,precipitation,is_day&forecast_hours=12" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum&forecast_days=4" +
            "&timezone=auto&timeformat=unixtime"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun round4(v: Double): Double = Math.round(v * 10_000.0) / 10_000.0

        fun url(lat: Double, lon: Double): String =
            String.format(Locale.ROOT, "%s?latitude=%.4f&longitude=%.4f%s", BASE, round4(lat), round4(lon), FIELDS)

        fun parseHttpDate(s: String?): Long? = s?.let {
            runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
        }
    }
}
