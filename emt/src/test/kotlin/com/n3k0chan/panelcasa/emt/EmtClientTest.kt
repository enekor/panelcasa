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
        val list = EmtClient(f).arrivals("72")
        assertEquals("GET https://www.crtm.es/widgets/api/GetStopsTimes.php?codStop=6_72&type=1&orderBy=2&stopTimesByIti=3", f.urls.single())
        assertEquals(9, list.size)
        assertEquals(BusArrival("150", "Virgen del Cortijo", java.time.OffsetDateTime.parse("2026-12-16T15:45:32+01:00").toInstant().toEpochMilli()), list[0])
        assertEquals(list.sortedBy { it.arrivesAt }, list)
        assertTrue(list.any { it.line == "C03" && it.destination == "Argüelles" })
    }

    @Test
    fun singleArrivalComesAsObjectNotList() {
        val one = """{"stopTimes":{"stop":{},"times":{"Time":{"line":{"shortDescription":"27"},"destination":"Plaza Castilla","time":"2026-12-16T15:53:17+01:00"}}}}"""
        assertEquals(listOf("27"), EmtClient(FakeFetcher(200 to one)).arrivals("72").map { it.line })
        val none = """{"stopTimes":{"stop":{},"times":{}}}"""
        assertTrue(EmtClient(FakeFetcher(200 to none)).arrivals("72").isEmpty())
    }

    @Test(expected = IOException::class)
    fun serviceErrorIsAnErrorNotAnEmptyList() {
        EmtClient(FakeFetcher(502 to res("crtm_times_bad.json"))).arrivals("999999")
    }

    @Test(expected = IOException::class)
    fun htmlInsteadOfJsonFails() {
        EmtClient(FakeFetcher(200 to "<html>mantenimiento</html>")).arrivals("72")
    }

    @Test
    fun stopInfoFromRealResponse() {
        val s = EmtClient(FakeFetcher(200 to res("crtm_info_72.json"))).stop("72")
        assertEquals("72", s.id)
        assertEquals("Cibeles-Casa de América", s.name)
        assertEquals(40.41998, s.lat, 1e-6)
        assertEquals(-3.69229, s.lon, 1e-6)
        assertTrue(s.lines.containsAll(listOf("5", "14", "27", "37", "45")))
    }

    @Test
    fun unknownStopSaysSo() {
        try {
            EmtClient(FakeFetcher(200 to res("crtm_info_bad.json"))).stop("999999")
            throw AssertionError("debería fallar")
        } catch (e: EmtException) {
            assertEquals("No existe la parada 999999 de la EMT.", e.message)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun stopIdMustBeNumeric() {
        EmtClient(FakeFetcher()).arrivals("72&codStop=x")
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
        assertEquals(listOf("72", "73"), near.map { it.id })
        assertEquals(0, near[0].meters)
        assertTrue(near[1].meters in 100..150)
        assertTrue(index.near(40.5, -3.5, 300).isEmpty())
        assertEquals("Atocha", index.byId("1834")?.name)
    }

    @Test
    fun csvWithQuotedCommas() {
        assertEquals(listOf("1", "Plaza, Mayor", "x\"y", ""), splitCsv("1,\"Plaza, Mayor\",\"x\"\"y\","))
    }
}
