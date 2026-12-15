package com.n3k0chan.panelcasa.meteo

import com.n3k0chan.panelcasa.net.Fetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Instant

/**
 * La muestra es una respuesta real de Open-Meteo para Madrid descargada el 15/12/2026 a las 17:22 (hora local),
 * con los mismos parámetros que pide la app. «current» es de las 17:15; las horas van de 17:00 a 04:00.
 */
class OpenMeteoParserTest {
    private val body = javaClass.getResourceAsStream("/openmeteo.json")!!.use { String(it.readBytes(), Charsets.UTF_8) }
    private val now = Instant.parse("2026-12-15T16:22:00Z")
    private val data = OpenMeteoData.parse(body, now.toEpochMilli())

    @Test
    fun currentComesFromTheFifteenMinuteBlock() {
        assertEquals(Current(11.9, "clearsky_day"), data.forecast(now).current)
    }

    @Test
    fun oldDataFallsBackToTheHourInProgress() {
        // Tres horas sin red: el «current» de las 17:15 ya no vale; se usa la hora de las 20:00.
        val later = Instant.parse("2026-12-15T19:30:00Z")
        assertEquals(Current(7.6, "cloudy"), data.forecast(later).current)
    }

    @Test
    fun nextSixHoursStartAfterNow() {
        val f = data.forecast(now)
        assertEquals(6, f.hours.size)
        assertEquals(Instant.parse("2026-12-15T17:00:00Z").toEpochMilli(), f.hours.first().time)
        assertEquals(Instant.parse("2026-12-15T22:00:00Z").toEpochMilli(), f.hours.last().time)
        assertEquals(listOf(10.3, 8.8, 7.6, 6.9, 5.2, 2.8), f.hours.map { it.temp })
        // Las 18:00 son de noche y parcialmente nubosas.
        assertEquals("partlycloudy_night", f.hours[1].symbol)
    }

    @Test
    fun fourDaysInLocalTimeWithDaySymbols() {
        val f = data.forecast(now)
        assertEquals(listOf("2026-12-15", "2026-12-16", "2026-12-17", "2026-12-18"), f.days.map { it.date })
        assertEquals(Day("2026-12-16", -2.0, 10.3, "rain", 3.8), f.days[1])
        assertTrue(f.days.none { it.symbol.endsWith("_night") })
    }

    @Test
    fun pastDaysAreDropped() {
        val f = data.forecast(Instant.parse("2026-12-16T09:00:00Z"))
        assertEquals("2026-12-16", f.days.first().date)
        assertEquals(3, f.days.size)
    }

    @Test
    fun wmoCodesMapToIconFamilies() {
        assertEquals("fair_night", WmoSymbols.symbol(1, day = false))
        assertEquals("fog", WmoSymbols.symbol(48, day = true))
        assertEquals("lightrainshowers_day", WmoSymbols.symbol(80, day = true))
        assertEquals("heavysnow", WmoSymbols.symbol(75, day = true))
        assertEquals("heavyrainandthunder", WmoSymbols.symbol(99, day = true))
        assertEquals("cloudy", WmoSymbols.symbol(1234, day = true))
    }

    @Test
    fun precipitationIsShiftedToTheHourThatStarts() {
        // Open-Meteo da la lluvia de la hora anterior a cada marca: la de 17:00-18:00 viene en la marca de las 18:00.
        val body = """{"timezone":"Europe/Madrid",
            "hourly":{"time":[1797350400,1797354000,1797357600],"temperature_2m":[1,2,3],"weather_code":[61,61,0],"precipitation":[9.9,0.4,0.0],"is_day":[1,1,1]},
            "daily":{"time":[1797289200],"weather_code":[61],"temperature_2m_max":[3],"temperature_2m_min":[1],"precipitation_sum":[0.44]}}"""
        val f = OpenMeteoData.parse(body, 0).forecast(Instant.ofEpochSecond(1797350400L - 60))
        assertEquals(listOf(0.4, 0.0, 0.0), f.hours.map { it.precip })
        assertEquals(0.4, f.days[0].precip, 1e-9)
    }

    @Test(expected = IOException::class)
    fun invalidBodyFails() {
        OpenMeteoData.parse("<html>", 0)
    }

    @Test(expected = IOException::class)
    fun errorObjectFails() {
        OpenMeteoData.parse("""{"error":true,"reason":"Latitude must be in range of -90 to 90°."}""", 0)
    }
}

class MeteoRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val body = javaClass.getResourceAsStream("/openmeteo.json")!!.readBytes()

    private class FakeFetcher(var code: Int, var body: ByteArray?) : Fetcher {
        val urls = ArrayList<String>()
        override fun get(url: String, etag: String?, lastModified: String?, maxBytes: Int): Fetcher.Response {
            urls.add(url)
            return Fetcher.Response(code, if (code == 200) body else null, null, null, null)
        }
        override fun download(url: String, dest: File, etag: String?, lastModified: String?, onProgress: ((Long, Long) -> Unit)?) = throw UnsupportedOperationException()
    }

    private val t0 = Instant.parse("2026-12-15T16:22:00Z").toEpochMilli()

    @Test
    fun urlUsesFourDecimalsAndAsksOnlyForWhatThePanelShows() {
        val url = MeteoRepository.url(40.416912345, -3.70349999)
        assertTrue(url, url.startsWith("https://api.open-meteo.com/v1/forecast?latitude=40.4169&longitude=-3.7035&"))
        assertTrue(url.contains("forecast_days=4"))
        assertTrue(url.contains("timeformat=unixtime"))
    }

    @Test
    fun fetchesThenWaitsFifteenMinutes() {
        var now = t0
        val fetcher = FakeFetcher(200, body)
        val repo = MeteoRepository(tmp.root, fetcher, clock = { now })
        assertEquals(MeteoRepository.Outcome.UPDATED, repo.refresh(40.4169, -3.7035))
        now += 14 * 60_000L
        assertEquals(MeteoRepository.Outcome.SKIPPED, repo.refresh(40.4169, -3.7035))
        now += 60_000L
        assertEquals(MeteoRepository.Outcome.UPDATED, repo.refresh(40.4169, -3.7035))
        assertEquals(2, fetcher.urls.size)
        assertNotNull(repo.forecast(Instant.ofEpochMilli(now)))
    }

    @Test
    fun changingLocationFetchesImmediately() {
        var now = t0
        val fetcher = FakeFetcher(200, body)
        val repo = MeteoRepository(tmp.root, fetcher, clock = { now })
        repo.refresh(40.4169, -3.7035)
        now += 60_000
        assertEquals(MeteoRepository.Outcome.UPDATED, repo.refresh(41.3790, 2.1400))
        assertTrue(fetcher.urls.last().contains("latitude=41.3790&longitude=2.1400"))
    }

    @Test
    fun clockGoingBackwardsDoesNotBlockUpdates() {
        var now = t0
        val fetcher = FakeFetcher(200, body)
        val repo = MeteoRepository(tmp.root, fetcher, clock = { now })
        repo.refresh(40.4169, -3.7035)
        now -= 24 * 3600_000L // la tablet arranca con la fecha mal y luego se corrige
        assertEquals(MeteoRepository.Outcome.UPDATED, repo.refresh(40.4169, -3.7035))
    }

    @Test
    fun invalidResponseKeepsPreviousForecast() {
        var now = t0
        val fetcher = FakeFetcher(200, body)
        val repo = MeteoRepository(tmp.root, fetcher, clock = { now })
        repo.refresh(40.4169, -3.7035)
        now += 2 * MeteoRepository.REFRESH_MS
        fetcher.body = "no es json".toByteArray()
        try {
            repo.refresh(40.4169, -3.7035)
            throw AssertionError("Debería fallar")
        } catch (e: IOException) {
            // esperado
        }
        assertNotNull(repo.forecast(Instant.ofEpochMilli(t0)))
        // Y también tras reiniciar la app (sin la copia en memoria).
        assertNotNull(MeteoRepository(tmp.root, fetcher, clock = { now }).forecast(Instant.ofEpochMilli(t0)))
    }

    @Test
    fun noDataYieldsNull() {
        assertNull(MeteoRepository(tmp.root, FakeFetcher(500, null)).forecast(Instant.now()))
    }

    @Test(expected = IOException::class)
    fun serverErrorFails() {
        MeteoRepository(tmp.root, FakeFetcher(503, null)).refresh(40.0, -3.0)
    }
}
