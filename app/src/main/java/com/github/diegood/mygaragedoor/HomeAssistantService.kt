package com.github.diegood.mygaragedoor

import android.Manifest // Keep this if you added it
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager // Keep this if you added it
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ActivityCompat // <-- Add this import
import androidx.core.app.NotificationCompat
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.Observer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class HomeAssistantService : Service() {

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "HomeAssistantServiceChannel"
        private const val NOTIFICATION_ID = 1
    }
    
    override fun onBind(intent: Intent?): IBinder? {
        // Este servicio no permite binding, retornamos null
        return null
    }

    private lateinit var geofenceHelper: GeofenceHelper
    private val carConnection by lazy { CarConnection(this).type }

    /** La geovalla solo esta activa mientras el telefono proyecta en Android Auto. */
    private var lastCarConnection: Int? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val carConnectionObserver = Observer<Int> { type ->
        val justConnected = lastCarConnection != null && lastCarConnection != CarConnection.CONNECTION_TYPE_PROJECTION
        lastCarConnection = type
        if (type == CarConnection.CONNECTION_TYPE_PROJECTION) {
            Log.i("HAService", "Android Auto conectado: activando geovalla")
            geofenceHelper.addGeofences()
            // Solo al conectar de verdad (no al reiniciarse el servicio ya conectado)
            if (justConnected) offerOpenIfCarInside()
        } else {
            Log.i("HAService", "Android Auto desconectado ($type): desactivando geovalla")
            geofenceHelper.removeGeofences()
            GeofenceBroadcastReceiver.resetState(this)
        }
    }


    /** Coche en el garaje y porton cerrado al conectar Android Auto: va a salir, ofrecer abrir. */
    private fun offerOpenIfCarInside() {
        scope.launch {
            GarageApi.fetchStatus()
                .onSuccess { status ->
                    if (status.carInside == true && status.phase == GarageStatus.Phase.CLOSED) {
                        GeofenceBroadcastReceiver.showNotification(
                            this@HomeAssistantService, R.string.leaving_title, R.string.leaving_text,
                            R.string.geofence_action_open, R.drawable.ic_garage_open,
                            GeofenceBroadcastReceiver.ACTION_OPEN_FROM_NOTIFICATION
                        )
                    }
                }
                .onFailure { Log.e("HAService", "No se pudo consultar el portón al conectar Android Auto", it) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d("HAService", "Servicio onCreate")
        createNotificationChannel()
        HomeAssistantWS.init(this)
        geofenceHelper = GeofenceHelper(this)
        carConnection.observeForever(carConnectionObserver)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i("HAService", ">>> Servicio onStartCommand INICIO <<< Action: ${intent?.action}") // Loguear la acción



        // Crear y mostrar la notificación para el servicio en primer plano
        try {
             // Determinar el tipo de servicio en primer plano
             // Si la función principal es la ubicación, usar LOCATION. Si es sincronización de datos, DATA_SYNC.
             // Puedes combinar tipos si es necesario en APIs más recientes.
             // Dado que usamos Geofencing, LOCATION parece más apropiado.
             val foregroundServiceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                 if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                     // En Android 14+, puedes especificar múltiples tipos si es relevante
                     // android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                     android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                 } else {
                     // En Android 10-13, solo puedes especificar un tipo principal aquí
                     android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                 }
             } else {
                 0 // No se especifica tipo antes de Android Q
             }

             val notification = createNotification()
             if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                 startForeground(NOTIFICATION_ID, notification, foregroundServiceType)
             } else {
                 startForeground(NOTIFICATION_ID, notification)
             }
             Log.d("HAService", "Servicio iniciado en primer plano con tipo: $foregroundServiceType")
        } catch (e: Exception) {
             Log.e("HAService", "Error al iniciar en primer plano: ${e.message}", e)
             // Considerar iniciar como servicio normal si startForeground falla
             // return START_STICKY
        }


        // Conectar el WebSocket
        Log.d("HAService", "Intentando conectar WebSocket...")
        HomeAssistantWS.connect()
        Log.d("HAService", "Llamada a connect() realizada.")


        Log.d("HAService", "onStartCommand finalizando. Retornando START_STICKY.")
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d("HAService", "Servicio onDestroy")
        carConnection.removeObserver(carConnectionObserver)
        scope.cancel()
        // Opcional: Desconectar WebSocket y/o eliminar geovallas si es necesario al detener el servicio
        // HomeAssistantWS.disconnect(true) // Assuming disconnect takes a boolean for manual disconnect
        // geofenceHelper.removeGeofences()

        // Use the recommended way to stop foreground service and remove notification
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        Log.d("HAService", "Servicio detenido y notificación eliminada.")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Home Assistant Service Channel", // Nombre visible para el usuario
                NotificationManager.IMPORTANCE_LOW // Baja importancia para que no sea intrusiva
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(serviceChannel)
            Log.d("HAService", "Canal de notificación creado.")
        }
    }

    private fun createNotification(): Notification {
         // Aquí puedes añadir un PendingIntent para abrir la app si se toca la notificación
         // val notificationIntent = Intent(this, MainActivity::class.java)
         // val pendingIntent = PendingIntent.getActivity(this, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("Servicio Garaje Conectado")
            .setContentText("Manteniendo conexión y ubicación...")
            .setSmallIcon(R.drawable.ic_launcher_foreground) // Usa un icono apropiado
            // .setContentIntent(pendingIntent) // Descomenta si añades el PendingIntent
            .setOngoing(true) // Hace que la notificación no se pueda descartar fácilmente
            .setPriority(NotificationCompat.PRIORITY_LOW) // Prioridad baja
            .build()
    }


}