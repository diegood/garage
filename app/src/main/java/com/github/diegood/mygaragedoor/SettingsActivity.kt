package com.github.diegood.mygaragedoor

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Pantalla para introducir la conexion con Home Assistant (se guarda solo en el telefono). */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.settings_title)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        fun field(label: Int, value: String, hint: String, secret: Boolean = false): TextInputEditText {
            val layout = TextInputLayout(this, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply {
                this.hint = getString(label)
                placeholderText = hint
                if (secret) endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            }
            val edit = TextInputEditText(layout.context).apply {
                setText(value)
                isSingleLine = true
                inputType = if (secret) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                }
                typeface = android.graphics.Typeface.DEFAULT // la variante password usa monoespaciada
            }
            layout.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            form.addView(layout, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad / 2 })
            return edit
        }

        // Seccion: conexion
        form.addView(TextView(this).apply {
            setText(R.string.settings_section_connection)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        })
        val etUrl = field(R.string.settings_url, HaConfig.url, "https://…ui.nabu.casa")
        val etToken = field(R.string.settings_token, HaConfig.token, "eyJ…", secret = true)
        // Seccion: entidades
        form.addView(TextView(this).apply {
            setText(R.string.settings_section_entities)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setPadding(0, pad * 3 / 2, 0, 0)
        })
        val entityFields = HaConfig.Entity.values().associateWith { e ->
            field(e.label, HaConfig.entity(e), e.default.ifEmpty { if (e.isCamera) getString(R.string.settings_camera_none) else "" })
        }
        // Las camaras se eligen de la lista de Home Assistant (con la URL y token escritos arriba)
        entityFields.filterKeys { it.isCamera }.forEach { (e, edit) ->
            edit.isFocusable = false
            edit.setOnClickListener { pickCamera(e, edit, etUrl.text.toString(), etToken.text.toString()) }
        }

        // Seccion: geovalla (zona elegida en el mapa; se guarda al pulsar Guardar en el mapa)
        form.addView(TextView(this).apply {
            setText(R.string.settings_section_geofence)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setPadding(0, pad * 3 / 2, 0, 0)
        })
        geofenceSummary = TextView(this).apply { setPadding(0, pad / 2, 0, 0) }
        form.addView(geofenceSummary)
        form.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.settings_geofence_edit)
            setOnClickListener { startActivity(Intent(this@SettingsActivity, GeofenceMapActivity::class.java)) }
        })

        // Seccion: lo que envia el coche por Android Auto (diagnostico, solo lectura)
        form.addView(TextView(this).apply {
            setText(R.string.settings_section_car_data)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setPadding(0, pad * 3 / 2, 0, 0)
        })
        carDataText = TextView(this).apply {
            setPadding(0, pad / 2, 0, 0)
            setTextIsSelectable(true)
        }
        form.addView(carDataText)
        form.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.settings_car_data_permissions)
            setOnClickListener {
                ActivityCompat.requestPermissions(this@SettingsActivity, CarDataReporter.PERMISSIONS.toTypedArray(), 0)
            }
        })

        form.addView(MaterialButton(this).apply {
            text = getString(R.string.settings_save)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, (56 * resources.displayMetrics.density).toInt()).apply { topMargin = pad * 3 / 2 }
            setOnClickListener {
                HaConfig.save(
                    etUrl.text.toString(), etToken.text.toString(),
                    entityFields.mapValues { it.value.text.toString() }
                )
                if (HaConfig.isConfigured()) {
                    // Reconectar el WebSocket con la nueva configuracion
                    HomeAssistantWS.disconnect()
                    HomeAssistantWS.connect()
                    Toast.makeText(this@SettingsActivity, R.string.settings_saved, Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    Toast.makeText(this@SettingsActivity, R.string.config_missing, Toast.LENGTH_LONG).show()
                }
            }
        })

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(form)
        })
    }

    private val scope = MainScope()
    private lateinit var geofenceSummary: TextView
    private lateinit var carDataText: TextView

    override fun onResume() {
        super.onResume()
        geofenceSummary.text = HaConfig.geofenceZone
            ?.let { getString(R.string.settings_geofence_set, it.radiusMeters.toInt()) }
            ?: getString(R.string.settings_geofence_unset)
        carDataText.text = CarDataReporter.lastReport(this)
            ?.let { (text, time) -> getString(R.string.settings_car_data_time, time) + "\n\n" + text }
            ?: getString(R.string.settings_car_data_none)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun pickCamera(e: HaConfig.Entity, edit: TextInputEditText, url: String, token: String) {
        scope.launch {
            GarageApi.listCameras(url, token)
                .onSuccess { cameras ->
                    val labels = listOf(getString(R.string.settings_camera_none)) +
                        cameras.map { (id, name) -> if (name.isEmpty()) id else "$name\n$id" }
                    MaterialAlertDialogBuilder(this@SettingsActivity)
                        .setTitle(e.label)
                        .setItems(labels.toTypedArray()) { _, i ->
                            edit.setText(if (i == 0) "" else cameras[i - 1].first)
                        }
                        .show()
                }
                .onFailure {
                    Toast.makeText(this@SettingsActivity, R.string.settings_camera_list_error, Toast.LENGTH_LONG).show()
                }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
