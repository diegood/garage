package com.github.diegood.mygaragedoor

// Remove unused import if HomeAssistantWS is now an object
// import com.github.diegood.mygaragedoor.HomeAssistantWS
import androidx.appcompat.app.AppCompatActivity
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import android.os.Build // Add this import
import android.util.Log
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.Manifest // <-- Añadir import
import android.content.pm.PackageManager // <-- Añadir import
import androidx.core.app.ActivityCompat // <-- Añadir import
import androidx.core.content.ContextCompat // <-- Añadir import

// Remove the implementation of HomeAssistantWS.WSListener
class MainActivity : AppCompatActivity() {
    private lateinit var ivPuerta: ImageView
    private lateinit var tvEstado: TextView
    private lateinit var tvDetalle: TextView
    private lateinit var progress: com.google.android.material.progressindicator.LinearProgressIndicator
    // Remove the instance variable: private var haWS: HomeAssistantWS? = null

    // Define the BroadcastReceiver
    private val stateUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == HomeAssistantWS.ACTION_GARAGE_STATE_CHANGED) {
                runOnUiThread { updateUI(HomeAssistantWS.getCurrentStatus()) }
            }
        }
    }

    // Define un código de solicitud para los permisos
    private val LOCATION_PERMISSION_REQUEST_CODE = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        ivPuerta = findViewById(R.id.ivPuerta)
        tvEstado = findViewById(R.id.tvEstado)
        
        tvDetalle = findViewById(R.id.tvDetalle)
        progress = findViewById(R.id.progressApertura)

        // Actualizar
        findViewById<android.view.View>(R.id.btnRefresh).setOnClickListener {
            Log.d("MainActivity", "Botón de actualizar presionado")
            tvEstado.setText(R.string.status_loading)
            HomeAssistantWS.forceStateUpdate()
        }

        // Abrir / Cerrar: lanzan el script verificado de Home Assistant
        findViewById<android.view.View>(R.id.btnAbrir).setOnClickListener { move(GarageStatus.Target.OPEN) }
        findViewById<android.view.View>(R.id.btnCerrar).setOnClickListener { move(GarageStatus.Target.CLOSE) }

        findViewById<android.view.View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        // Sin configuracion de Home Assistant: pedirla antes de nada
        if (!HaConfig.isConfigured()) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // Verificar y solicitar permisos antes de iniciar el servicio o conectar WS
        checkAndRequestLocationPermissions()

        // Conectar WS (se moverá a después de obtener permisos si es necesario)
        // HomeAssistantWS.connect() // <- Comentado/movido temporalmente
    }

    private fun checkAndRequestLocationPermissions() {
        val fineLocationGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val backgroundLocationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true // No se necesita en versiones anteriores a Q
        }

        val permissionsToRequest = mutableListOf<String>()
        // Para enterarse de que se conecta el Bluetooth del coche con la app cerrada
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ContextCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (!fineLocationGranted) {
            permissionsToRequest.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        // Solo pedir background si tenemos fine y estamos en Q+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !backgroundLocationGranted && fineLocationGranted) {
             // Es recomendable pedir background por separado después de fine,
             // pero por simplicidad inicial, los pedimos juntos si fine ya está concedido
             // o lo pediremos después en onRequestPermissionsResult
             permissionsToRequest.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !backgroundLocationGranted && !fineLocationGranted) {
             // Si no tenemos ni fine, pedimos fine primero. Background se pedirá después.
             // No añadir ACCESS_BACKGROUND_LOCATION aquí todavía.
        }


        if (permissionsToRequest.isNotEmpty()) {
            Log.d("MainActivity", "Solicitando permisos: ${permissionsToRequest.joinToString()}")
            ActivityCompat.requestPermissions(
                this,
                permissionsToRequest.toTypedArray(),
                LOCATION_PERMISSION_REQUEST_CODE
            )
        } else {
            Log.d("MainActivity", "Todos los permisos de ubicación necesarios ya están concedidos.")
            // Si todos los permisos están concedidos, iniciar lógica dependiente (ej: servicio)
            startHomeAssistantService()
            // Conectar WS aquí si depende de permisos o servicio
            HomeAssistantWS.connect()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_PERMISSION_REQUEST_CODE) {
            var fineLocationGranted = false
            var backgroundLocationGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q // Asumir true si no aplica

            permissions.forEachIndexed { index, permission ->
                if (permission == Manifest.permission.ACCESS_FINE_LOCATION && grantResults[index] == PackageManager.PERMISSION_GRANTED) {
                    fineLocationGranted = true
                    Log.d("MainActivity", "Permiso ACCESS_FINE_LOCATION concedido.")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && permission == Manifest.permission.ACCESS_BACKGROUND_LOCATION && grantResults[index] == PackageManager.PERMISSION_GRANTED) {
                    backgroundLocationGranted = true
                     Log.d("MainActivity", "Permiso ACCESS_BACKGROUND_LOCATION concedido.")
                }
            }

            if (fineLocationGranted) {
                // Si tenemos fine location, podemos iniciar el servicio
                startHomeAssistantService()
                HomeAssistantWS.connect() // Conectar WS

                // Si estamos en Q+ y aún no tenemos background, solicitarlo ahora (si es necesario)
                // Nota: La solicitud de background location a menudo requiere una justificación clara
                // y puede necesitar llevar al usuario a la configuración del sistema.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !backgroundLocationGranted) {
                     Log.w("MainActivity", "Permiso ACCESS_FINE_LOCATION concedido, pero ACCESS_BACKGROUND_LOCATION denegado o no solicitado aún.")
                     // Aquí podrías mostrar un diálogo explicando por qué necesitas el permiso en segundo plano
                     // y potencialmente guiar al usuario a la configuración.
                     // Por ahora, solo lo registramos. El geofencing podría no funcionar en segundo plano.
                     // Si decides pedirlo explícitamente:
                     // ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), LOCATION_PERMISSION_REQUEST_CODE)
                }

            } else {
                Log.e("MainActivity", "Permiso ACCESS_FINE_LOCATION denegado. Funcionalidad de ubicación limitada.")
                // Mostrar mensaje al usuario o deshabilitar funciones
                tvEstado.text = "Error: Permiso de ubicación necesario"
            }
        }
    }

    // Función para iniciar el servicio (reutilizable)
    private fun startHomeAssistantService() {
         Log.d("MainActivity", "Intentando iniciar HomeAssistantService...")
         val serviceIntent = Intent(this, HomeAssistantService::class.java)
         try {
             if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                 startForegroundService(serviceIntent)
                 Log.d("MainActivity", "Llamado a startForegroundService.")
             } else {
                 startService(serviceIntent)
                 Log.d("MainActivity", "Llamado a startService.")
             }
         } catch (e: Exception) {
             Log.e("MainActivity", "Error al iniciar el servicio: ${e.message}", e)
         }
    }


     override fun onResume() {
         super.onResume()
         // Register the BroadcastReceiver
         val filter = IntentFilter(HomeAssistantWS.ACTION_GARAGE_STATE_CHANGED)
         if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { // Build should now be resolved
             registerReceiver(stateUpdateReceiver, filter, RECEIVER_NOT_EXPORTED)
         } else {
             registerReceiver(stateUpdateReceiver, filter) // Older versions don't need the flag
         }
         Log.d("MainActivity", "BroadcastReceiver registered")

         updateUI(HomeAssistantWS.getCurrentStatus())
         HomeAssistantWS.connect()
         showParkingSpot()
     }

     /** Boton con la ultima posicion guardada al apagar el coche; abre la app de mapas. */
     private fun showParkingSpot() {
         val btn = findViewById<android.widget.Button>(R.id.btnParked)
         val p = HaConfig.parked ?: return
         btn.visibility = android.view.View.VISIBLE
         btn.text = getString(
             R.string.parked_button,
             android.text.format.DateUtils.getRelativeTimeSpanString(p.time).toString().lowercase()
         )
         btn.setOnClickListener {
             val geo = android.net.Uri.parse("geo:0,0?q=${p.latitude},${p.longitude}(${android.net.Uri.encode(getString(R.string.parked_label))})")
             startActivity(Intent(Intent.ACTION_VIEW, geo))
         }
     }

     override fun onPause() {
         super.onPause()
         // Unregister the BroadcastReceiver
         unregisterReceiver(stateUpdateReceiver)
         Log.d("MainActivity", "BroadcastReceiver unregistered")
     }

     private fun move(target: GarageStatus.Target) {
         if (!HaConfig.isConfigured()) {
             startActivity(Intent(this, SettingsActivity::class.java))
             return
         }
         Log.d("MainActivity", "Orden: ${target.objetivo}")
         HomeAssistantWS.sendMoveCommand(target)
         android.widget.Toast.makeText(
             this,
             if (target == GarageStatus.Target.OPEN) R.string.toast_opening else R.string.toast_closing,
             android.widget.Toast.LENGTH_SHORT
         ).show()
     }

     private fun updateUI(status: GarageStatus?) {
         Log.d("MainActivity", "Actualizando UI: ${status?.phase} ${status?.percent}%")
         if (!HaConfig.isConfigured()) {
             ivPuerta.setImageResource(R.drawable.ic_garage_unknown)
             tvEstado.setText(R.string.status_unknown)
             tvDetalle.setText(R.string.config_missing)
             progress.visibility = android.view.View.INVISIBLE
             return
         }
         ivPuerta.setImageResource(
             when (status?.phase) {
                 GarageStatus.Phase.CLOSED -> R.drawable.ic_garage_closed
                 GarageStatus.Phase.OPEN, GarageStatus.Phase.STOPPED -> R.drawable.ic_garage_open
                 GarageStatus.Phase.OPENING, GarageStatus.Phase.CLOSING -> R.drawable.ic_garage_loading
                 else -> R.drawable.ic_garage_unknown
             }
         )
         tvEstado.text = status?.label(this) ?: getString(R.string.not_connected)
         val pct = status?.percent
         if (pct != null) {
             progress.visibility = android.view.View.VISIBLE
             progress.setProgressCompat(pct.coerceIn(0, 100), true)
         } else {
             progress.visibility = android.view.View.INVISIBLE
         }
         tvDetalle.text = listOfNotNull(
             pct?.let { getString(R.string.status_percent, it) },
             status?.carInside?.let { getString(R.string.car_label) + ": " + getString(if (it) R.string.car_inside else R.string.car_outside) }
         ).joinToString("  ·  ")
     }


    override fun onDestroy() {
        // Optionally disconnect if MainActivity is the main controller,
        // but be careful if the widget should keep the connection alive.
        // If the widget needs the connection, don't disconnect here.
        // HomeAssistantWS.disconnect()
        super.onDestroy()
    }
}