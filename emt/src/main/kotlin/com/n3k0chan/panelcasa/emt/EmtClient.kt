package com.n3k0chan.panelcasa.emt

import com.n3k0chan.panelcasa.net.Fetcher
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.io.IOException
import java.time.OffsetDateTime

/** Parada de autobús. [lines]: etiquetas tal como se ven en la marquesina («27», «N2»…). */
@Serializable
data class EmtStop(
    val id: String,
    val name: String,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val lines: List<String> = emptyList(),
    /** Distancia al punto buscado, en metros (solo en la búsqueda por zona). */
    val meters: Int = -1,
)

/** Llegada prevista de un autobús. [arrivesAt] en milisegundos Unix; [distance] en metros, -1 si no se sabe. */
@Serializable
data class BusArrival(
    val line: String,
    val destination: String,
    val arrivesAt: Long,
    val distance: Int = -1,
    /** Sin estimación (autobús muy lejos o en cabecera): el panel muestra «+20 min». */
    val far: Boolean = false,
)

/** Error que se puede explicar tal cual al usuario (parada inexistente…). */
class EmtException(message: String) : IOException(message)

/**
 * Próximas llegadas e información de paradas de la EMT a través del servicio público del Consorcio
 * Regional de Transportes de Madrid (CRTM), el que usa su web para «Próximas llegadas». No necesita cuenta.
 * Las paradas de la EMT son el modo 6 del CRTM: la parada 72 de la marquesina es «6_72».
 *
 * No es una API documentada: si el CRTM la cambia, fallará aquí (y lo dirá el diagnóstico). Las respuestas
 * vienen de XML convertido a JSON, así que una lista con un solo elemento llega como objeto: se aceptan ambos.
 * Comprobado el 16/12/2026; ejemplos reales en las pruebas.
 */
class EmtClient(
    private val fetcher: Fetcher,
    private val base: String = BASE,
) {
    /** Próximos autobuses de una parada, ordenados por llegada. */
    @Throws(IOException::class)
    fun arrivals(stopId: String): List<BusArrival> {
        val resp = fetcher.send("GET", "$base/GetStopsTimes.php?codStop=6_${enc(stopId)}&type=1&orderBy=2&stopTimesByIti=3")
        val root = parse(resp)
        if (resp.code !in 200..299 || root["error"] != null) {
            // El CRTM responde 502 «service_unavailable» tanto si cae como si la parada no existe.
            throw IOException("CRTM: HTTP ${resp.code} ${EmtParser.str(root, "error").orEmpty()}".trim())
        }
        return EmtParser.arrivals(root)
    }

    /** Datos de una parada por su número (el de la marquesina). */
    @Throws(IOException::class)
    fun stop(stopId: String): EmtStop {
        val resp = fetcher.send("GET", "$base/GetStopsInformation.php?codStop=6_${enc(stopId)}")
        if (resp.code !in 200..299) throw IOException("CRTM: HTTP ${resp.code}")
        return EmtParser.stopInfo(parse(resp)) ?: throw EmtException("No existe la parada $stopId de la EMT.")
    }

    private fun parse(resp: Fetcher.Response): JsonObject {
        val body = resp.body ?: throw IOException("CRTM: HTTP ${resp.code} sin respuesta")
        return try {
            json.parseToJsonElement(String(body, Charsets.UTF_8)) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw IOException("CRTM: respuesta no válida (HTTP ${resp.code})")
    }

    companion object {
        const val BASE = "https://www.crtm.es/widgets/api"
        internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Solo números: nada de construir URL con texto arbitrario. */
        private fun enc(id: String): String {
            require(id.isNotEmpty() && id.length <= 7 && id.all { it.isDigit() }) { "Número de parada no válido: $id" }
            return id
        }
    }
}

/** Lectura de las respuestas del CRTM. */
object EmtParser {
    fun arrivals(root: JsonObject): List<BusArrival> {
        val times = (root["stopTimes"] as? JsonObject)?.get("times") as? JsonObject ?: return emptyList()
        return list(times["Time"]).mapNotNull { o ->
            val line = (o["line"] as? JsonObject)?.let { str(it, "shortDescription") } ?: return@mapNotNull null
            val at = str(o, "time")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
                ?: return@mapNotNull null
            BusArrival(line = line.trim(), destination = str(o, "destination").orEmpty().trim(), arrivesAt = at)
        }.sortedBy { it.arrivesAt }
    }

    fun stopInfo(root: JsonObject): EmtStop? {
        val o = (root["stops"] as? JsonObject)?.get("StopInformation")?.let { list(it).firstOrNull() } ?: return null
        val id = str(o, "shortCodStop") ?: return null
        val name = str(o, "name")?.trim() ?: return null
        val coords = o["coordinates"] as? JsonObject
        val lines = (o["lines"] as? JsonObject)?.get("Line")?.let { el ->
            list(el).filter { (it["active"] as? JsonPrimitive)?.content != "false" }.mapNotNull { str(it, "shortDescription")?.trim() }
        }.orEmpty()
        return EmtStop(
            id = id,
            name = name,
            lat = coords?.let { num(it, "latitude") } ?: 0.0,
            lon = coords?.let { num(it, "longitude") } ?: 0.0,
            lines = lines.distinct(),
        )
    }

    /** XML convertido a JSON: un solo elemento llega como objeto y varios como lista. */
    private fun list(el: JsonElement?): List<JsonObject> = when (el) {
        is JsonArray -> el.filterIsInstance<JsonObject>()
        is JsonObject -> listOf(el)
        else -> emptyList()
    }

    internal fun str(o: JsonObject, key: String): String? =
        (o[key] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

    private fun num(o: JsonObject, key: String): Double? =
        (o[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }
}
