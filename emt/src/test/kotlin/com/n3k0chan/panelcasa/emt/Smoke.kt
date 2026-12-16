package com.n3k0chan.panelcasa.emt

import com.n3k0chan.panelcasa.net.Fetcher
import com.n3k0chan.panelcasa.net.HttpFetcher

/**
 * Prueba de extremo a extremo contra el servicio de llegadas del CRTM (sin cuenta). Imprime el principio
 * de las respuestas para ver si cambia el formato. Uso: ./gradlew :emt:smoke [-Pstop=6_72]
 */
fun main(args: Array<String>) {
    val http = HttpFetcher("panelcasa-smoke/1.0")
    val logging = object : Fetcher by http {
        override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, maxBytes: Int): Fetcher.Response {
            val r = http.send(method, url, headers, body, maxBytes)
            println("$method ${url.substringAfter("crtm.es")} → HTTP ${r.code}\n${r.body?.let { String(it, Charsets.UTF_8) }.orEmpty().take(800)}\n")
            return r
        }
    }
    val client = EmtClient(logging)
    val id = args.getOrNull(0) ?: "6_72"
    println("Parada: " + client.stop(id))
    println("Interurbanos junto a Leganés: " + client.interurbanAround(40.3310, -3.7620, 300).take(4).joinToString { "${it.id} ${it.name} ${it.lines} ${it.meters} m" })
    val now = System.currentTimeMillis()
    println("Llegadas: " + client.arrivals(id).joinToString { "${it.line}→${it.destination} ${(it.arrivesAt - now) / 60000} min" })
}
