package com.n3k0chan.panelcasa

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Temporizador. [endsAt] en milisegundos Unix; [duration] es lo que se pidió, para la etiqueta «de 5 min». */
@Serializable
data class TimerItem(val id: Int, val duration: Long, val endsAt: Long, val ringing: Boolean = false)

/**
 * Temporizadores de cocina. Cada uno programa una alarma del sistema (AlarmManager), así que suena aunque
 * el panel no se vea, haya otra app delante o la tablet esté bloqueada. Al terminar, [TimerReceiver] trae el
 * panel al frente y [MainActivity] suena hasta que se toca la pantalla o pasan [RING_MAX_MS].
 * Se guardan en las preferencias para sobrevivir a un reinicio de la app.
 */
class Timers(
    private val context: Context,
    private val prefs: Prefs,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<List<TimerItem>> = _state

    val ringing: Boolean get() = _state.value.any { it.ringing }

    /** Al arrancar la app: reprograma las alarmas y descarta lo que terminó hace demasiado. */
    fun restore() {
        val now = clock()
        val kept = _state.value.mapNotNull { t ->
            when {
                t.ringing && now - t.endsAt > RING_MAX_MS -> null
                t.ringing -> t
                t.endsAt > now -> t.also { schedule(it) }
                now - t.endsAt <= RING_MAX_MS -> t.copy(ringing = true)
                else -> null
            }
        }
        save(kept)
    }

    /** Empieza un temporizador de [seconds]; devuelve false si ya hay [MAX_TIMERS]. */
    fun start(seconds: Int): Boolean {
        if (seconds !in 1..MAX_SECONDS) return false
        if (_state.value.size >= MAX_TIMERS) return false
        val t = TimerItem(prefs.nextTimerId(), seconds * 1000L, clock() + seconds * 1000L)
        schedule(t)
        save(_state.value + t)
        return true
    }

    /** Suma tiempo. Si estaba sonando, vuelve a empezar desde ahora con ese tiempo («otro minuto»). */
    fun add(id: Int, seconds: Int) {
        if (seconds !in 1..MAX_SECONDS) return
        val now = clock()
        save(_state.value.map { t ->
            if (t.id != id) return@map t
            val updated = if (t.ringing) {
                t.copy(endsAt = now + seconds * 1000L, ringing = false)
            } else {
                t.copy(endsAt = minOf(t.endsAt + seconds * 1000L, now + MAX_SECONDS * 1000L))
            }
            updated.also { schedule(it) }
        })
    }

    fun cancel(id: Int) {
        unschedule(id)
        save(_state.value.filterNot { it.id == id })
    }

    /** La alarma del sistema avisa de que [id] ha terminado. */
    fun fired(id: Int) {
        save(_state.value.map { if (it.id == id && !it.ringing) it.copy(ringing = true, endsAt = minOf(it.endsAt, clock())) else it })
    }

    /** Para el sonido: los temporizadores que sonaban se quitan. */
    fun stopRinging() {
        save(_state.value.filterNot { it.ringing })
    }

    // Lint no ve la comprobación de canScheduleExactAlarms: la alarma exacta solo se pide cuando está permitida.
    @SuppressLint("MissingPermission")
    private fun schedule(t: TimerItem) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(t.id)
        // En Android 7 no hace falta ningún permiso para una alarma exacta. A partir de Android 12 sí;
        // sin él se usa una alarma inexacta (puede retrasarse unos minutos), sin añadir permisos.
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.endsAt, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.endsAt, pi)
        }
    }

    private fun unschedule(id: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(id))
    }

    private fun pending(id: Int): PendingIntent = PendingIntent.getBroadcast(
        context, id,
        Intent(context, TimerReceiver::class.java).putExtra(TimerReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun load(): List<TimerItem> =
        runCatching { json.decodeFromString(serializer, prefs.timersJson) }.getOrDefault(emptyList())

    private fun save(list: List<TimerItem>) {
        val sorted = list.sortedWith(compareBy({ !it.ringing }, { it.endsAt }))
        prefs.timersJson = json.encodeToString(serializer, sorted)
        _state.value = sorted
    }

    companion object {
        const val MAX_TIMERS = 6
        const val MAX_SECONDS = 24 * 3600
        /** Suena como mucho 2 minutos; después se calla solo. */
        const val RING_MAX_MS = 2 * 60_000L
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val serializer = ListSerializer(TimerItem.serializer())
    }
}

/** Alarma de fin de temporizador: marca el temporizador y trae el panel al frente para que suene. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_ID, -1)
        if (id < 0) return
        val app = context.applicationContext as PanelApp
        app.timers.fired(id)
        val start = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_TIMER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // En Android 10+ el sistema no deja abrir actividades desde aquí; en la tablet (Android 7) sí.
        runCatching { context.startActivity(start) }
    }

    companion object {
        const val EXTRA_ID = "timer_id"
    }
}
