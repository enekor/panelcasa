package com.n3k0chan.panelcasa.emt

import com.n3k0chan.panelcasa.net.Fetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Respuestas reales del CRTM capturadas el 16/12/2026 (src/test/resources/crtm_*.json). */
class EmtClientTest {
    private class FakeFetcher(vararg responses: Pair<Int, String>) : Fetcher {
        val queue = ArrayDeque(responses.toList())
        val urls = ArrayList<String>()
        override fun get(url: String, etag: String?, lastModified: String?, maxBytes: Int) = throw UnsupportedOperationException()
        override fun download(url: String, dest: File, etag: String?, lastModified: String?, onProgress: ((Long, Long) -> Unit)?) = throw UnsupportedOperationException()
        override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, maxBytes: Int): Fetcher.Response {
            urls.add("$method $url")
            val (code, text) = queue.removeFirst()
            return Fetcher.Response(code, text.toByteArray(), null, null, null)
        }
    }

    private fun res(name: String) = javaClass.classLoader.getResource(name)!!.readText()

    @Test
    fun arrivalsFromRealResponseAreSortedWithLineAndDestination() {
        val f = FakeFetcher(200 to res("crtm_times_72.json"))
        val list = EmtClient(f).arrivals("6_72")
        assertEquals("GET https://www.crtm.es/widgets/api/GetStopsTimes.php?codStop=6_72&type=1&orderBy=2&stopTimesByIti=3", f.urls.single())
        assertEquals(9, list.size)
        assertEquals(BusArrival("150", "Virgen del Cortijo", java.time.OffsetDateTime.parse("2026-12-16T15:45:32+01:00").toInstant().toEpochMilli()), list[0])
        assertEquals(list.sortedBy { it.arrivesAt }, list)
        assertTrue(list.any { it.line == "C03" && it.destination == "Argüelles" })
    }

    @Test
    fun singleArrivalComesAsObjectNotList() {
        val one = """{"stopTimes":{"stop":{},"times":{"Time":{"line":{"shortDescription":"27"},"destination":"Plaza Castilla","time":"2026-12-16T15:53:17+01:00"}}}}"""
        assertEquals(listOf("27"), EmtClient(FakeFetcher(200 to one)).arrivals("6_72").map { it.line })
        val none = """{"stopTimes":{"stop":{},"times":{}}}"""
        assertTrue(EmtClient(FakeFetcher(200 to none)).arrivals("6_72").isEmpty())
    }

    @Test(expected = IOException::class)
    fun serviceErrorIsAnErrorNotAnEmptyList() {
        EmtClient(FakeFetcher(502 to res("crtm_times_bad.json"))).arrivals("6_999999")
    }

    @Test(expected = IOException::class)
    fun htmlInsteadOfJsonFails() {
        EmtClient(FakeFetcher(200 to "<html>mantenimiento</html>")).arrivals("6_72")
    }

    @Test
    fun stopInfoFromRealResponse() {
        val s = EmtClient(FakeFetcher(200 to res("crtm_info_72.json"))).stop("6_72")
        assertEquals("6_72", s.id)
        assertEquals("72", s.number)
        assertEquals("Cibeles-Casa de América", s.name)
        assertEquals(40.41998, s.lat, 1e-6)
        assertEquals(-3.69229, s.lon, 1e-6)
        assertTrue(s.lines.containsAll(listOf("5", "14", "27", "37", "45")))
    }

    @Test
    fun unknownStopSaysSo() {
        try {
            EmtClient(FakeFetcher(200 to res("crtm_info_bad.json"))).stop("6_999999")
            throw AssertionError("debería fallar")
        } catch (e: EmtException) {
            assertEquals("No existe la parada 999999 de la EMT.", e.message)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun stopIdMustBeNumeric() {
        EmtClient(FakeFetcher()).arrivals("6_72&codStop=x")
    }
}

class InterurbanTest {
    private class OneShot(private val code: Int, private val text: String) : Fetcher {
        var url = ""
        override fun get(url: String, etag: String?, lastModified: String?, maxBytes: Int) = throw UnsupportedOperationException()
        override fun download(url: String, dest: File, etag: String?, lastModified: String?, onProgress: ((Long, Long) -> Unit)?) = throw UnsupportedOperationException()
        override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, maxBytes: Int): Fetcher.Response {
            this.url = url
            return Fetcher.Response(code, text.toByteArray(), null, null, null)
        }
    }

    private fun res(name: String) = javaClass.classLoader.getResource(name)!!.readText()

    @Test
    fun interurbanStopsAroundLeganesFromRealLayer() {
        val f = OneShot(200, res("arcgis_m8_leganes.json"))
        val stops = EmtClient(f).interurbanAround(40.330710, -3.762082, 350)
        assertTrue(f.url.startsWith(EmtClient.INTERURBAN_STOPS + "/query?geometry=-3.766"))
        assertTrue(f.url.contains("inSR=4326") && f.url.contains("outSR=4326"))
        val first = stops.first()
        assertEquals("8_07901", first.id)
        assertEquals("AV.FUENLABRADA-CONSTITUCIÓN", first.name)
        assertEquals(listOf("482", "485", "491", "492", "493", "497", "N803"), first.lines)
        assertTrue(first.interurban)
        assertEquals(0, first.meters)
        assertEquals(stops.sortedBy { it.meters }, stops)
        assertTrue(stops.all { it.meters <= 350 })
    }

    @Test
    fun interurbanStopInfoFromRealResponse() {
        val s = EmtClient(OneShot(200, res("crtm_info_8_07901.json"))).stop("8_07901")
        assertEquals("8_07901", s.id)
        assertEquals("07901", s.number)
        assertTrue(s.lines.contains("482"))
    }

    @Test
    fun codesFromTheNumberOnTheStop() {
        assertEquals("6_72", EmtClient.code(EmtClient.EMT, "072"))
        assertEquals("8_07901", EmtClient.code(EmtClient.INTERURBAN, "7901"))
        assertEquals("8_07901", EmtClient.code(EmtClient.INTERURBAN, "07901"))
    }

    @Test
    fun interurbanDestinationKeepsOnlyWhereTheBusGoes() {
        assertEquals("MADRID (Intercambiador Aluche)", EmtParser.destination("LEGANÉS (Norte - Montepinos)-MADRID (Intercambiador Aluche)"))
        assertEquals("Plaza Castilla", EmtParser.destination("Plaza Castilla"))
        assertEquals("Cuatro Caminos", EmtParser.destination(" Cuatro Caminos "))
    }

    @Test
    fun aliasReplacesTheShownName() {
        assertEquals("Casa", EmtStop("8_07901", "AV.FUENLABRADA", alias = "Casa").shown)
        assertEquals("AV.FUENLABRADA", EmtStop("8_07901", "AV.FUENLABRADA", alias = " ").shown)
    }
}

class StopIndexTest {
    private val index = StopIndex.read(
        """
        72|Cibeles - Casa De América|40.42031|-3.69214
        73|Cibeles|40.41950|-3.69330
        1834|Atocha|40.40660|-3.68940
        roto
        x1|Mal|40.0|-3.0
        """.trimIndent().reader().buffered()
    )

    @Test
    fun nearReturnsClosestFirstWithDistance() {
        assertEquals(3, index.size)
        val near = index.near(40.42031, -3.69214, 300)
        assertEquals(listOf("6_72", "6_73"), near.map { it.id })
        assertEquals(0, near[0].meters)
        assertTrue(near[1].meters in 100..150)
        assertTrue(index.near(40.5, -3.5, 300).isEmpty())
        assertEquals("Atocha", index.byNumber("1834")?.name)
    }

    @Test
    fun csvWithQuotedCommas() {
        assertEquals(listOf("1", "Plaza, Mayor", "x\"y", ""), splitCsv("1,\"Plaza, Mayor\",\"x\"\"y\","))
    }
}
