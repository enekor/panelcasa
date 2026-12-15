package com.n3k0chan.panelcasa.meteo

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

@Serializable
data class Current(val temp: Double, val symbol: String)

/** [time] en milisegundos Unix; [precip] en mm durante la hora que empieza en [time]. */
@Serializable
data class Hour(val time: Long, val temp: Double, val symbol: String, val precip: Double)

/** [date] en formato ISO (yyyy-mm-dd), en la zona horaria local. */
@Serializable
data class Day(val date: String, val min: Double, val max: Double, val symbol: String, val precip: Double)

@Serializable
data class Forecast(
    val updatedAt: Long,
    val current: Current?,
    val hours: List<Hour>,
    val days: List<Day>,
)

/**
 * Respuesta de Open-Meteo ya leída. Se lee una vez por descarga y luego [forecast] solo elige
 * las entradas que tocan a cada minuto, sin volver a leer el JSON.
 * Los símbolos se traducen a los symbol_code de Met.no que entiende panel/icons.js.
 */
class OpenMeteoData(
    val fetchedAt: Long,
    private val zone: ZoneId,
    private val currentAt: Long,
    private val current: Current?,
    private val hourTimes: LongArray,
    private val hourTemps: DoubleArray,
    private val hourSymbols: Array<String>,
    /** Precipitación de la hora que EMPIEZA en hourTimes[i] (ya desplazada, ver [parse]). */
    private val hourPrecip: DoubleArray,
    private val days: List<Day>,
) {
    fun forecast(now: Instant, hours: Int = 6, dayCount: Int = 4): Forecast {
        val nowMs = now.toEpochMilli()
        // El bloque «current» vale 15 minutos; si los datos son viejos (sin red), se usa la hora en curso.
        val cur = if (current != null && nowMs - currentAt < STALE_CURRENT_MS) {
            current
        } else {
            val i = hourTimes.indexOfLast { it <= nowMs }
            if (i >= 0) Current(hourTemps[i], hourSymbols[i]) else current
        }
        val hourList = ArrayList<Hour>(hours)
        for (i in hourTimes.indices) {
            if (hourTimes[i] <= nowMs) continue
            if (hourList.size == hours) break
            hourList.add(Hour(hourTimes[i], hourTemps[i], hourSymbols[i], hourPrecip[i]))
        }
        val today = now.atZone(zone).toLocalDate().toString()
        // Fechas ISO: el orden de texto es el de calendario.
        val dayList = days.filter { it.date >= today }.take(dayCount)
        return Forecast(fetchedAt, cur, hourList, dayList)
    }

    companion object {
        private const val STALE_CURRENT_MS = 30 * 60_000L
        private val json = Json { ignoreUnknownKeys = true }

        @Throws(IOException::class)
        fun parse(body: String, fetchedAt: Long): OpenMeteoData {
            val r = try {
                json.decodeFromString(Response.serializer(), body)
            } catch (e: Exception) {
                throw IOException("Respuesta de Open-Meteo no válida", e)
            }
            val zone = r.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: throw IOException("Open-Meteo: falta la zona horaria")
            val h = r.hourly ?: throw IOException("Open-Meteo: faltan las horas")
            val d = r.daily ?: throw IOException("Open-Meteo: faltan los días")

            // Solo las horas con temperatura y símbolo.
            val idx = h.time.indices.filter { h.temperature.getOrNull(it) != null && h.weatherCode.getOrNull(it) != null }
            if (idx.isEmpty()) throw IOException("Open-Meteo: sin datos por horas")
            // Open-Meteo da la lluvia de la hora ANTERIOR a cada marca; el panel muestra la de la hora que empieza.
            val precipNext = { i: Int -> h.precipitation.getOrNull(i + 1) ?: 0.0 }

            val current = r.current?.let { c ->
                val t = c.temperature ?: return@let null
                val code = c.weatherCode ?: return@let null
                Current(t, WmoSymbols.symbol(code, c.isDay != 0))
            }
            val days = d.time.indices.mapNotNull { i ->
                val min = d.min.getOrNull(i) ?: return@mapNotNull null
                val max = d.max.getOrNull(i) ?: return@mapNotNull null
                val code = d.weatherCode.getOrNull(i) ?: return@mapNotNull null
                Day(
                    date = Instant.ofEpochSecond(d.time[i]).atZone(zone).toLocalDate().toString(),
                    min = min, max = max,
                    symbol = WmoSymbols.symbol(code, day = true),
                    precip = Math.round((d.precipitation.getOrNull(i) ?: 0.0) * 10) / 10.0,
                )
            }
            return OpenMeteoData(
                fetchedAt = fetchedAt,
                zone = zone,
                currentAt = (r.current?.time ?: 0L) * 1000,
                current = current,
                hourTimes = LongArray(idx.size) { h.time[idx[it]] * 1000 },
                hourTemps = DoubleArray(idx.size) { h.temperature[idx[it]]!! },
                hourSymbols = Array(idx.size) { WmoSymbols.symbol(h.weatherCode[idx[it]]!!, h.isDay.getOrNull(idx[it]) != 0) },
                hourPrecip = DoubleArray(idx.size) { precipNext(idx[it]) },
                days = days,
            )
        }
    }

    // Formato de la respuesta (timeformat=unixtime). Open-Meteo pone null en los huecos.

    @Serializable
    internal class Response(
        val timezone: String? = null,
        val current: CurrentBlock? = null,
        val hourly: HourlyBlock? = null,
        val daily: DailyBlock? = null,
    )

    @Serializable
    internal class CurrentBlock(
        val time: Long = 0,
        @SerialName("temperature_2m") val temperature: Double? = null,
        @SerialName("weather_code") val weatherCode: Int? = null,
        @SerialName("is_day") val isDay: Int = 1,
    )

    @Serializable
    internal class HourlyBlock(
        val time: List<Long>,
        @SerialName("temperature_2m") val temperature: List<Double?> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        val precipitation: List<Double?> = emptyList(),
        @SerialName("is_day") val isDay: List<Int?> = emptyList(),
    )

    @Serializable
    internal class DailyBlock(
        val time: List<Long>,
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        @SerialName("temperature_2m_max") val max: List<Double?> = emptyList(),
        @SerialName("temperature_2m_min") val min: List<Double?> = emptyList(),
        @SerialName("precipitation_sum") val precipitation: List<Double?> = emptyList(),
    )
}

/** Códigos WMO de Open-Meteo → symbol_code al estilo de Met.no, que es lo que dibuja panel/icons.js. */
object WmoSymbols {
    fun symbol(code: Int, day: Boolean): String {
        val dn = if (day) "_day" else "_night"
        return when (code) {
            0 -> "clearsky$dn"
            1 -> "fair$dn"
            2 -> "partlycloudy$dn"
            3 -> "cloudy"
            45, 48 -> "fog"
            51, 53 -> "lightrain"
            55 -> "rain"
            56 -> "lightsleet"
            57 -> "sleet"
            61 -> "lightrain"
            63 -> "rain"
            65 -> "heavyrain"
            66 -> "lightsleet"
            67 -> "sleet"
            71, 77 -> "lightsnow"
            73 -> "snow"
            75 -> "heavysnow"
            80 -> "lightrainshowers$dn"
            81 -> "rainshowers$dn"
            82 -> "heavyrainshowers$dn"
            85 -> "lightsnowshowers$dn"
            86 -> "heavysnowshowers$dn"
            95 -> "rainandthunder"
            96, 97, 99 -> "heavyrainandthunder"
            else -> "cloudy"
        }
    }
}
