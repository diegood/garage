package com.github.diegood.mygaragedoor

import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import org.junit.Test

/**
 * Comprueba que la estructura de la pantalla de Android Auto cumple las restricciones de la
 * libreria (las mismas que hicieron fallar la primera version: max. acciones con titulo, etc.).
 * Replica lo que construye GarageCarScreen.onGetTemplate, sin el icono (necesita Context).
 */
class CarTemplateConstraintsTest {

    private fun buildTemplate(primary: Int) {
        val pane = Pane.Builder()
            .addRow(Row.Builder().setTitle("Portón").addText("Abriendo… 45 %").build())
            .addRow(Row.Builder().setTitle("Coche").addText("En el garaje").build())
        listOf("Abrir", "Cerrar").forEachIndexed { i, title ->
            val b = Action.Builder().setTitle(title).setOnClickListener { }
            if (i == primary) {
                b.setFlags(Action.FLAG_PRIMARY)
                b.setBackgroundColor(CarColor.BLUE)
            }
            pane.addAction(b.build())
        }
        PaneTemplate.Builder(pane.build())
            .setTitle("Garage almeria")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(Action.Builder().setTitle("Actualizar").setOnClickListener { }.build())
                    // Cambiar de camara: solo icono (solo cabe una accion con titulo)
                    .addAction(Action.Builder().setIcon(CarIcon.ALERT).setOnClickListener { }.build())
                    .build()
            )
            .build()
    }

    @Test fun panelConAbrirPrincipal() = buildTemplate(primary = 0)

    @Test fun panelConCerrarPrincipal() = buildTemplate(primary = 1)

    @Test fun panelCargando() {
        PaneTemplate.Builder(Pane.Builder().setLoading(true).build())
            .setTitle("Garage almeria").setHeaderAction(Action.APP_ICON).build()
    }
}
