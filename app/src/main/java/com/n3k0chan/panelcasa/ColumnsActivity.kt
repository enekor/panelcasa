package com.n3k0chan.panelcasa

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView

/** Qué columnas tiene el panel y en qué orden. En el panel se ven de dos en dos y se avanza deslizando. */
class ColumnsActivity : Activity() {
    private lateinit var app: PanelApp
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as PanelApp
        val root = Ui.column(this)
        root.addView(Ui.title(this, "Columnas del panel"))
        root.addView(Ui.text(this, "Se ven de dos en dos: desliza el dedo a izquierda o derecha en el panel para pasar a las siguientes. Marca las que quieras y ordénalas."))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(ScrollView(this).apply { addView(root) })
        render()
    }

    private fun render() {
        list.removeAllViews()
        val enabled = app.prefs.columns
        val ordered = enabled + Columns.ALL.filter { it !in enabled }
        for (id in ordered) {
            val on = id in enabled
            val idx = enabled.indexOf(id)
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = Ui.dp(this@ColumnsActivity, 56)
                addView(CheckBox(this@ColumnsActivity).apply {
                    text = Columns.label(id)
                    textSize = 18f
                    isChecked = on
                    // Al menos una columna.
                    isEnabled = !(on && enabled.size == 1)
                    setOnCheckedChangeListener { _, checked -> save(if (checked) enabled + id else enabled - id) }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (on) {
                    addView(Ui.button(this@ColumnsActivity, "▲") { move(enabled, idx, -1) }.apply { isEnabled = idx > 0 })
                    addView(Ui.button(this@ColumnsActivity, "▼") { move(enabled, idx, 1) }.apply { isEnabled = idx < enabled.size - 1 })
                }
            })
        }
    }

    private fun move(enabled: List<String>, idx: Int, delta: Int) {
        val m = enabled.toMutableList()
        val j = idx + delta
        if (j !in m.indices) return
        m[idx] = m[j].also { m[j] = m[idx] }
        save(m)
    }

    private fun save(columns: List<String>) {
        app.prefs.columns = columns
        // Al cambiar las columnas, el panel vuelve al principio.
        app.prefs.columnStart = 0
        app.engine.republish()
        render()
    }
}
