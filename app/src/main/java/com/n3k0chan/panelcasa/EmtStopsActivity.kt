package com.n3k0chan.panelcasa

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.n3k0chan.panelcasa.emt.EmtStop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Paradas de autobús de la columna EMT: añadir por número o en el mapa, ordenar y quitar. */
class EmtStopsActivity : Activity() {
    private val scope = MainScope()
    private lateinit var app: PanelApp
    private lateinit var list: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as PanelApp
        val root = Ui.column(this)
        root.addView(Ui.title(this, "Paradas de autobús"))
        root.addView(Ui.text(this, "Se ven en la columna «Autobuses EMT», en este orden. El número de parada está en la marquesina."))
        status = Ui.text(this, "")
        root.addView(status)

        val number = EditText(this).apply {
            hint = "Número de parada"
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 20f
            isSingleLine = true
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(number, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.button(this@EmtStopsActivity, "Añadir") { addById(number.text.toString().trim()) { number.setText("") } })
        })
        root.addView(Ui.button(this, "Buscar en el mapa") { openMap() })
        root.addView(Ui.title(this, "Registradas"))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        // El mapa puede haber añadido paradas.
        render()
        status.text = ""
    }

    private fun render() {
        list.removeAllViews()
        val stops = app.prefs.emtStops
        if (stops.isEmpty()) list.addView(Ui.text(this, "Ninguna todavía."))
        stops.forEachIndexed { idx, s ->
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = Ui.dp(this@EmtStopsActivity, 56)
                addView(LinearLayout(this@EmtStopsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(Ui.text(this@EmtStopsActivity, "${s.name} (${s.id})", 19f, Ui.TEXT))
                    if (s.lines.isNotEmpty()) addView(Ui.text(this@EmtStopsActivity, "Líneas " + s.lines.joinToString(", "), 15f))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Ui.button(this@EmtStopsActivity, "▲") { move(stops, idx, -1) }.apply { isEnabled = idx > 0 })
                addView(Ui.button(this@EmtStopsActivity, "▼") { move(stops, idx, 1) }.apply { isEnabled = idx < stops.size - 1 })
                addView(Ui.button(this@EmtStopsActivity, "Quitar") { save(stops.filterNot { it.id == s.id }) })
            })
        }
    }

    private fun addById(id: String, onAdded: () -> Unit) {
        if (id.isEmpty() || !id.all { it.isDigit() }) {
            Toast.makeText(this, "Escribe el número de la parada", Toast.LENGTH_SHORT).show()
            return
        }
        if (app.prefs.emtStops.any { it.id == id }) {
            Toast.makeText(this, "La parada $id ya está", Toast.LENGTH_SHORT).show()
            return
        }
        status.text = "Buscando la parada $id…"
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { app.emt.stop(id) } }
            result.onSuccess { stop ->
                save(app.prefs.emtStops + stop)
                status.text = "Añadida: ${stop.name} ($id)"
                onAdded()
            }.onFailure { e ->
                status.text = e.message ?: "No se pudo consultar la EMT"
            }
        }
    }

    private fun move(stops: List<EmtStop>, idx: Int, delta: Int) {
        val m = stops.toMutableList()
        val j = idx + delta
        if (j !in m.indices) return
        m[idx] = m[j].also { m[j] = m[idx] }
        save(m)
    }

    private fun save(stops: List<EmtStop>) {
        app.prefs.emtStops = stops
        app.engine.emtChanged()
        render()
    }

    /** El mapa empieza donde está la casa: coordenadas manuales de la meteo, la estación de Renfe o Sol. */
    private fun openMap() {
        val (lat, lon) = app.prefs.manualCoords
            ?: app.engine.currentStation?.let { it.lat to it.lon }
            ?: (40.4168 to -3.7038)
        startActivity(Intent(this, MapPickerActivity::class.java).putExtra(MapPickerActivity.EXTRA_LAT, lat).putExtra(MapPickerActivity.EXTRA_LON, lon))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
