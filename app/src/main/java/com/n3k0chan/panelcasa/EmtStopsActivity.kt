package com.n3k0chan.panelcasa

import android.app.Activity
import android.app.AlertDialog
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
import com.n3k0chan.panelcasa.emt.EmtClient
import com.n3k0chan.panelcasa.emt.EmtStop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Paradas de la columna de autobuses (EMT e interurbanos): añadir por número o en el mapa, poner nombre, ordenar y quitar. */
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
        root.addView(Ui.text(this, "Se ven en la columna «Autobuses», en este orden. El número de parada está en la marquesina o en el poste. «Nombre» le pone uno tuyo (por ejemplo, «Al trabajo»)."))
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
            addView(Ui.button(this@EmtStopsActivity, "EMT Madrid") { addByNumber(EmtClient.EMT, number.text.toString()) { number.setText("") } })
            addView(Ui.button(this@EmtStopsActivity, "Interurbano") { addByNumber(EmtClient.INTERURBAN, number.text.toString()) { number.setText("") } })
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
                    addView(Ui.text(this@EmtStopsActivity, "${s.shown} (${s.number})", 19f, Ui.TEXT))
                    val sub = ArrayList<String>()
                    sub.add(if (s.interurban) "Interurbano" else "EMT")
                    if (s.alias.isNotBlank()) sub.add(s.name)
                    if (s.lines.isNotEmpty()) sub.add("Líneas " + s.lines.joinToString(", "))
                    addView(Ui.text(this@EmtStopsActivity, sub.joinToString(" · "), 15f))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Ui.button(this@EmtStopsActivity, "Nombre") { rename(s) })
                addView(Ui.button(this@EmtStopsActivity, "▲") { move(stops, idx, -1) }.apply { isEnabled = idx > 0 })
                addView(Ui.button(this@EmtStopsActivity, "▼") { move(stops, idx, 1) }.apply { isEnabled = idx < stops.size - 1 })
                addView(Ui.button(this@EmtStopsActivity, "Quitar") { save(stops.filterNot { it.id == s.id }) })
            })
        }
    }

    private fun addByNumber(mode: String, text: String, onAdded: () -> Unit) {
        val code = runCatching { EmtClient.code(mode, text) }.getOrNull()
        if (code == null) {
            Toast.makeText(this, "Escribe el número de la parada", Toast.LENGTH_SHORT).show()
            return
        }
        val number = code.substringAfter('_')
        if (app.prefs.emtStops.any { it.id == code }) {
            Toast.makeText(this, "La parada $number ya está", Toast.LENGTH_SHORT).show()
            return
        }
        status.text = "Buscando la parada $number…"
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { app.emt.stop(code) } }
            result.onSuccess { stop ->
                save(app.prefs.emtStops + stop)
                status.text = "Añadida: ${stop.name} ($number)"
                onAdded()
            }.onFailure { e ->
                status.text = e.message ?: "No se pudo consultar el Consorcio de Transportes"
            }
        }
    }

    /** Nombre propio para la parada; vacío vuelve al oficial. */
    private fun rename(stop: EmtStop) {
        val field = EditText(this).apply {
            hint = stop.name
            setText(stop.alias)
            isSingleLine = true
            textSize = 20f
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Nombre de la parada ${stop.number}")
            .setMessage("Oficial: ${stop.name}. Déjalo vacío para usar ese.")
            .setView(field)
            .setPositiveButton("Guardar") { _, _ ->
                val alias = field.text.toString().trim().take(MAX_ALIAS)
                save(app.prefs.emtStops.map { if (it.id == stop.id) it.copy(alias = alias) else it })
            }
            .setNegativeButton("Cancelar", null)
            .show()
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

    companion object {
        const val MAX_ALIAS = 40
    }
}
