package com.github.diegood.mygaragedoor

import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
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
            field(e.label, HaConfig.entity(e), e.default)
        }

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

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
