package com.n3k0chan.panelcasa

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.n3k0chan.panelcasa.emt.EmtStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

class ColumnsTest {
    @Test
    fun parseKeepsOrderDropsUnknownAndRepeated() {
        assertEquals(listOf("emt", "meteo"), Columns.parse("emt,radio,meteo,emt"))
        assertEquals(Columns.DEFAULT, Columns.parse(""))
        assertEquals(Columns.DEFAULT, Columns.parse(null))
    }

    @Test
    fun twoVisibleAtATimeWithinBounds() {
        val all = listOf("meteo", "renfe", "emt", "timers")
        assertEquals(listOf("meteo", "renfe"), Columns.visible(all, 0))
        assertEquals(listOf("renfe", "emt"), Columns.visible(all, 1))
        assertEquals(listOf("emt", "timers"), Columns.visible(all, 2))
        assertEquals(listOf("emt", "timers"), Columns.visible(all, 7))
        assertEquals(listOf("meteo", "renfe"), Columns.visible(all, -3))
        assertEquals(listOf("timers"), Columns.visible(listOf("timers"), 1))
    }
}

class TileCacheTest {
    @Test
    fun onlyOpenStreetMapTileUrlsAreAccepted() {
        assertEquals(Triple(17, 62228, 49840), TileCache.parse("https://tile.openstreetmap.org/17/62228/49840.png"))
        assertNull(TileCache.parse("https://evil.example/17/1/1.png"))
        assertNull(TileCache.parse("https://tile.openstreetmap.org/17/1/1.png?x=https://evil"))
        assertNull(TileCache.parse("http://tile.openstreetmap.org/17/1/1.png"))
    }

    @Test
    fun outOfRangeTilesAreNotRequested() {
        val dir = Files.createTempDirectory("tiles").toFile()
        val fetcher = object : com.n3k0chan.panelcasa.net.Fetcher {
            override fun get(url: String, etag: String?, lastModified: String?, maxBytes: Int) = throw AssertionError("no debería pedir $url")
            override fun download(url: String, dest: File, etag: String?, lastModified: String?, onProgress: ((Long, Long) -> Unit)?) = throw AssertionError()
        }
        val cache = TileCache(dir, fetcher)
        assertNull(cache.get(2, 4, 0))
        assertNull(cache.get(20, 0, 0))
        assertNull(cache.get(3, -1, 0))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [24])
class TimersTest {
    private val ctx = ApplicationProvider.getApplicationContext<PanelApp>()
    private var now = 1_797_400_000_000L
    private val alarms get() = shadowOf(ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager)

    private fun timers() = Timers(ctx, ctx.prefs) { now }

    @Test
    fun startSchedulesAnExactAlarm() {
        val t = timers()
        assertTrue(t.start(300))
        val alarm = alarms.nextScheduledAlarm!!
        assertEquals(now + 300_000L, alarm.triggerAtTime)
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(1, t.state.value.size)
    }

    @Test
    fun firedRingsAndStopRingingRemovesIt() {
        val t = timers()
        t.start(60)
        t.start(600)
        val first = t.state.value.first()
        now += 60_000
        t.fired(first.id)
        assertTrue(t.ringing)
        assertEquals(first.id, t.state.value.first().id)
        t.stopRinging()
        assertFalse(t.ringing)
        assertEquals(1, t.state.value.size)
    }

    @Test
    fun oneMoreMinuteOnARingingTimerRestartsIt() {
        val t = timers()
        t.start(60)
        val id = t.state.value.single().id
        now += 61_000
        t.fired(id)
        t.add(id, 60)
        val item = t.state.value.single()
        assertFalse(item.ringing)
        assertEquals(now + 60_000L, item.endsAt)
    }

    @Test
    fun cancelRemovesTheAlarm() {
        val t = timers()
        t.start(60)
        t.cancel(t.state.value.single().id)
        assertTrue(t.state.value.isEmpty())
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun limitsAndInvalidDurations() {
        val t = timers()
        assertFalse(t.start(0))
        assertFalse(t.start(Timers.MAX_SECONDS + 1))
        repeat(Timers.MAX_TIMERS) { assertTrue(t.start(60)) }
        assertFalse(t.start(60))
    }

    @Test
    fun restoreAfterRestartReschedulesRingsRecentAndDropsOld() {
        val t = timers()
        t.start(60) // terminará mientras la app está cerrada, hace poco
        t.start(10) // terminó hace mucho
        t.start(3600) // sigue en marcha
        now += 5 * 60_000L
        val restored = timers().also { it.restore() }
        val list = restored.state.value
        assertEquals(1, list.size)
        assertEquals(3600_000L, list.single().duration)
        now = list.single().endsAt + 30_000
        val late = timers().also { it.restore() }
        assertTrue("Terminó hace 30 s: suena al arrancar", late.ringing)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [24])
class TimerRingTest {
    @Test
    fun finishedTimerShowsTheWarningAndTouchStopsIt() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val app = a.application as PanelApp
        val ring = a.window.decorView.findViewWithTag<View>("timer-ring")
        assertEquals(View.GONE, ring.visibility)
        app.timers.start(60)
        app.timers.fired(app.timers.state.value.single().id)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, ring.visibility)
        ring.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(View.GONE, ring.visibility)
        assertTrue(app.timers.state.value.isEmpty())
    }

    @Test
    fun receiverMarksTheTimerAndBringsThePanel() {
        val app = ApplicationProvider.getApplicationContext<PanelApp>()
        app.timers.start(60)
        val id = app.timers.state.value.single().id
        TimerReceiver().onReceive(app, Intent().putExtra(TimerReceiver.EXTRA_ID, id))
        assertTrue(app.timers.ringing)
        val started = shadowOf(app).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(MainActivity.ACTION_TIMER, started.action)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [24])
class EmtPrefsTest {
    @Test
    fun stopsKeepOrderWithoutDuplicates() {
        val p = ApplicationProvider.getApplicationContext<PanelApp>().prefs
        p.emtStops = listOf(EmtStop("6_72", "Cibeles", lines = listOf("27")), EmtStop("8_07901", "Av. Fuenlabrada", alias = "Al trabajo"), EmtStop("6_72", "Otra"))
        assertEquals(listOf("6_72", "8_07901"), p.emtStops.map { it.id })
        assertEquals(listOf("27"), p.emtStops[0].lines)
        assertEquals("Al trabajo", p.emtStops[1].shown)
    }

    @Test
    fun stopsSavedByVersion3BecomeEmtCodes() {
        val ctx = ApplicationProvider.getApplicationContext<PanelApp>()
        ctx.getSharedPreferences("panel", android.content.Context.MODE_PRIVATE).edit()
            .putString("emt_stops", """[{"id":"72","name":"Cibeles","lat":40.42,"lon":-3.69,"lines":["27"],"meters":-1}]""").commit()
        val stop = ctx.prefs.emtStops.single()
        assertEquals("6_72", stop.id)
        assertEquals("72", stop.number)
        assertEquals("Cibeles", stop.shown)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [24])
class EmtStopsAssetTest {
    @Test
    fun bundledStopListLoadsAndFindsCibeles() {
        val ctx = ApplicationProvider.getApplicationContext<PanelApp>()
        val index = ctx.assets.open(MapPickerActivity.STOPS_ASSET).bufferedReader().use { com.n3k0chan.panelcasa.emt.StopIndex.read(it) }
        assertTrue(index.size > 4000)
        assertEquals("6_72", index.near(40.42031, -3.69214, 50).first().id)
    }
}
