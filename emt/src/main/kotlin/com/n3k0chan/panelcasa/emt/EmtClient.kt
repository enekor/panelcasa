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

/**
 * Parada de autobús. [id] es el código del Consorcio: «6_72» (EMT, parada 72) o «8_07901» (interurbano).
 * [lines]: etiquetas tal como se ven en la marquesina («27», «N2»…). [alias]: nombre que le pone el usuario.
 */
@Serializable
data class EmtStop(
    val id: String,
    val name: String,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val lines: List<String> = emptyList(),
    /** Distancia al punto buscado, en metros (solo en la búsqueda por zona). */
    val meters: Int = -1,
    val alias: String = "",
) {
    /** Número de la marquesina, sin el prefijo del modo. */
    val number: String get() = id.substringAfter('_')
    val interurban: Boolean get() = id.startsWith(EmtClient.INTERURBAN + "_")
    /** Lo que se enseña: el nombre del usuario o, si no hay, el oficial. */
    val shown: String get() = alias.ifBlank { name }
}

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
 * Próximas llegadas e información de paradas de autobús (EMT e interurbanos) a través del servicio público
 * del Consorcio Regional de Transportes de Madrid (CRTM), el que usa su web para «Próximas llegadas».
 * No necesita cuenta. Las paradas de la EMT son el modo 6 («6_72») y las de interurbanos el 8 («8_07901»).
 * Los urbanos de otros municipios (Getafe, Fuenlabrada…) comparten parada con los interurbanos, pero el
 * CRTM no da sus tiempos.
 *
 * No es una API documentada: si el CRTM la cambia, fallará aquí (y lo dirá el diagnóstico). Las respuestas
 * vienen de XML convertido a JSON, así que una lista con un solo elemento llega como objeto: se aceptan ambos.
 * Comprobado el 16/12/2026; ejemplos reales en las pruebas.
 */
class EmtClient(
    private val fetcher: Fetcher,
    private val base: String = BASE,
    private val stopsLayer: String = INTERURBAN_STOPS,
) {
    /** Próximos autobuses de una parada, ordenados por llegada. */
    @Throws(IOException::class)
    fun arrivals(code: String): List<BusArrival> {
        val resp = fetcher.send("GET", "$base/GetStopsTimes.php?codStop=${check(code)}&type=1&orderBy=2&stopTimesByIti=3")
        val root = parse(resp)
        if (resp.code !in 200..299 || root["error"] != null) {
            // El CRTM responde 502 «service_unavailable» tanto si cae como si la parada no existe.
            throw IOException("CRTM: HTTP ${resp.code} ${EmtParser.str(root, "error").orEmpty()}".trim())
        }
        return EmtParser.arrivals(root)
    }

    /** Datos de una parada por su código («6_72», «8_07901»). */
    @Throws(IOException::class)
    fun stop(code: String): EmtStop {
        val resp = fetcher.send("GET", "$base/GetStopsInformation.php?codStop=${check(code)}")
        if (resp.code !in 200..299) throw IOException("CRTM: HTTP ${resp.code}")
        return EmtParser.stopInfo(parse(resp)) ?: throw EmtException(
            "No existe la parada ${code.substringAfter('_')} de ${if (code.startsWith("8_")) "interurbanos" else "la EMT"}."
        )
    }

    /**
     * Paradas de interurbanos a menos de [radiusM] metros, de la más cercana a la más lejana. Capa de datos
     * abiertos del CRTM en ArcGIS («Elementos de la Red de Autobuses Interurbanos»), consultada por zona.
     */
    @Throws(IOException::class)
    fun interurbanAround(lat: Double, lon: Double, radiusM: Int): List<EmtStop> {
        val dLat = radiusM / M_PER_DEG
        val dLon = radiusM / (M_PER_DEG * Math.cos(Math.toRadians(lat)))
        val box = String.format(java.util.Locale.ROOT, "%.6f%%2C%.6f%%2C%.6f%%2C%.6f", lon - dLon, lat - dLat, lon + dLon, lat + dLat)
        val url = "$stopsLayer/query?geometry=$box&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects" +
            "&outFields=IDESTACION%2CDENOMINACION%2CLINEAS&returnGeometry=true&outSR=4326&resultRecordCount=200&f=json"
        val resp = fetcher.send("GET", url)
        val root = parse(resp)
        if (resp.code !in 200..299 || root["error"] != null) throw IOException("Paradas del CRTM: HTTP ${resp.code}")
        return EmtParser.arcgisStops(root).mapNotNull { s ->
            val m = distanceM(lat, lon, s.lat, s.lon)
            if (m <= radiusM) s.copy(meters = m) else null
        }.sortedBy { it.meters }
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
        const val INTERURBAN_STOPS = "https://services5.arcgis.com/UxADft6QPcvFyDU1/arcgis/rest/services/M8_Red/FeatureServer/0"
        const val EMT = "6"
        const val INTERURBAN = "8"
        private const val M_PER_DEG = 111_320.0
        private val CODE = Regex("[68]_[0-9]{1,6}")

        /** Código del CRTM a partir del número de la marquesina. Interurbanos: 5 cifras con ceros delante. */
        fun code(mode: String, number: String): String {
            val n = number.trim()
            require(n.isNotEmpty() && n.length <= 6 && n.all { it.isDigit() }) { "Número de parada no válido: $number" }
            return when (mode) {
                EMT -> "6_" + n.trimStart('0').ifEmpty { "0" }
                INTERURBAN -> "8_" + n.padStart(5, '0')
                else -> throw IllegalArgumentException("Modo $mode")
            }
        }

        /** Distancia en metros con la aproximación plana (error < 1 m a estas distancias). */
        fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
            val dy = (lat2 - lat1) * M_PER_DEG
            val dx = (lon2 - lon1) * M_PER_DEG * Math.cos(Math.toRadians(lat1))
            return Math.round(Math.sqrt(dx * dx + dy * dy)).toInt()
        }
        internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Solo códigos «6_…»/«8_…» con cifras: nada de construir URL con texto arbitrario. */
        private fun check(code: String): String {
            require(CODE.matches(code)) { "Código de parada no válido: $code" }
            return code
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
            BusArrival(line = line.trim(), destination = destination(str(o, "destination").orEmpty()), arrivesAt = at)
        }.sortedBy { it.arrivesAt }
    }

    /**
     * En interurbanos el destino llega como «ORIGEN (…)-DESTINO (…)»: se deja solo el destino. Se corta por «)-»
     * porque dentro de los paréntesis también hay guiones («Norte - Montepinos»).
     */
    internal fun destination(raw: String): String {
        val t = raw.trim()
        val cut = t.lastIndexOf(")-")
        return if (cut > 0 && cut + 2 < t.length) t.substring(cut + 2).trim() else t
    }

    fun stopInfo(root: JsonObject): EmtStop? {
        val o = (root["stops"] as? JsonObject)?.get("StopInformation")?.let { list(it).firstOrNull() } ?: return null
        val id = str(o, "codStop") ?: return null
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

    /** Paradas de la capa ArcGIS del CRTM (IDESTACION «8_07901», LINEAS «482, 485»). */
    fun arcgisStops(root: JsonObject): List<EmtStop> = list(root["features"]).mapNotNull { f ->
        val a = f["attributes"] as? JsonObject ?: return@mapNotNull null
        val g = f["geometry"] as? JsonObject ?: return@mapNotNull null
        val id = str(a, "IDESTACION")?.takeIf { it.matches(Regex("8_[0-9]{1,6}")) } ?: return@mapNotNull null
        EmtStop(
            id = id,
            name = str(a, "DENOMINACION")?.trim().orEmpty().ifEmpty { id.substringAfter('_') },
            lat = num(g, "y") ?: return@mapNotNull null,
            lon = num(g, "x") ?: return@mapNotNull null,
            lines = str(a, "LINEAS").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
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
