package com.github.diegood.mygaragedoor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarNotificationManager
import androidx.car.app.notification.CarPendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Transiciones de la geovalla (solo registrada con Android Auto conectado, ver HomeAssistantService):
 * - Entrada: pregunta si abrir.
 * - Salida: si el porton ha quedado abierto, pregunta si cerrar.
 * Tambien recibe los botones de esas notificaciones.
 */
class GeofenceBroadcastReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "GeofenceReceiver"
        const val PREFS_NAME = "GeofencePrefs"
        const val KEY_IS_INSIDE_GEOFENCE = "isInsideGeofence"
        // Acción para notificar al widget provider directamente
        const val ACTION_GEOFENCE_STATE_CHANGED = "com.github.diegood.mygaragedoor.ACTION_GEOFENCE_STATE_CHANGED"
        // Botones de las notificaciones
        const val ACTION_OPEN_FROM_NOTIFICATION = "com.github.diegood.mygaragedoor.ACTION_OPEN_FROM_NOTIFICATION"
        const val ACTION_CLOSE_FROM_NOTIFICATION = "com.github.diegood.mygaragedoor.ACTION_CLOSE_FROM_NOTIFICATION"
        const val ACTION_DISMISS_NOTIFICATION = "com.github.diegood.mygaragedoor.ACTION_DISMISS_NOTIFICATION"
        // ID para la notificación de geovalla (entrada y salida comparten: solo una a la vez)
        internal const val GEOFENCE_NOTIFICATION_ID = 2
        // Canal de alta importancia (teléfono y Android Auto)
        private const val GEOFENCE_CHANNEL_ID = "GeofenceArrivalChannel"

        /** Geovalla desactivada: el widget vuelve a "dentro" para no quedarse bloqueado y se quita el aviso. */
        fun resetState(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove(KEY_IS_INSIDE_GEOFENCE).apply()
            notifyWidget(context)
            cancelNotification(context)
        }

        private fun notifyWidget(context: Context) {
            context.sendBroadcast(Intent(context, GarageWidgetProvider::class.java).setAction(ACTION_GEOFENCE_STATE_CHANGED))
        }

        private fun cancelNotification(context: Context) {
            ContextCompat.getSystemService(context, NotificationManager::class.java)?.cancel(GEOFENCE_NOTIFICATION_ID)
        }

        fun showNotification(context: Context, titleRes: Int, textRes: Int, actionRes: Int, actionIcon: Int, action: String) {
            val notificationManager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
            // Canal propio de alta importancia: el del servicio es LOW y Android Auto no lo mostraria
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                notificationManager.createNotificationChannel(
                    NotificationChannel(GEOFENCE_CHANNEL_ID, context.getString(R.string.geofence_channel_name), NotificationManager.IMPORTANCE_HIGH)
                )
            }

            fun broadcast(action: String, requestCode: Int) = PendingIntent.getBroadcast(
                context, requestCode,
                Intent(context, GeofenceBroadcastReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val actionIntent = broadcast(action, 1)
            val dismissIntent = broadcast(ACTION_DISMISS_NOTIFICATION, 2)
            val title = context.getString(titleRes)
            val text = context.getString(textRes)
            val actionLabel = context.getString(actionRes)
            val dismissLabel = context.getString(R.string.geofence_action_dismiss)

            // Tocar la notificacion en el coche abre la pantalla del porton (camaras incluidas)
            val carScreenIntent = CarPendingIntent.getCarApp(
                context, 3,
                Intent(Intent.ACTION_VIEW).setComponent(ComponentName(context, GarageCarAppService::class.java)),
                0
            )

            // Sin categoria de navegacion: Android Auto solo muestra esas de la app que guia la ruta
            val builder = NotificationCompat.Builder(context, GEOFENCE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_garage_closed)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .addAction(actionIcon, actionLabel, actionIntent)
                .addAction(R.drawable.ic_garage_unknown, dismissLabel, dismissIntent)
                // Android Auto solo muestra notificaciones de apps de plantilla que llevan CarAppExtender
                .extend(
                    CarAppExtender.Builder()
                        .setContentTitle(title)
                        .setContentText(text)
                        .setSmallIcon(R.drawable.ic_garage_closed)
                        .setImportance(NotificationManagerCompat.IMPORTANCE_HIGH)
                        .setContentIntent(carScreenIntent)
                        .addAction(actionIcon, actionLabel, actionIntent)
                        .addAction(R.drawable.ic_garage_unknown, dismissLabel, dismissIntent)
                        .build()
                )
            // La documentacion de CarAppExtender pide publicar con CarNotificationManager
            CarNotificationManager.from(context).notify(GEOFENCE_NOTIFICATION_ID, builder)
            Log.d(TAG, "Notificación mostrada: $title")
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_DISMISS_NOTIFICATION -> { cancelNotification(context); return }
            ACTION_OPEN_FROM_NOTIFICATION -> { move(context, GarageStatus.Target.OPEN); return }
            ACTION_CLOSE_FROM_NOTIFICATION -> { move(context, GarageStatus.Target.CLOSE); return }
        }

        val event = GeofencingEvent.fromIntent(intent)
        if (event == null) {
            Log.e(TAG, "GeofencingEvent nulo")
            return
        }
        if (event.hasError()) {
            Log.e(TAG, "Error de Geofencing: ${GeofenceStatusCodes.getStatusCodeString(event.errorCode)}")
            return
        }

        when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> {
                Log.d(TAG, "Transición: ENTRADA")
                saveGeofenceState(context, true)
                showNotification(
                    context, R.string.geofence_title, R.string.geofence_text,
                    R.string.geofence_action_open, R.drawable.ic_garage_open, ACTION_OPEN_FROM_NOTIFICATION
                )
            }
            Geofence.GEOFENCE_TRANSITION_EXIT -> {
                Log.d(TAG, "Transición: SALIDA")
                saveGeofenceState(context, false)
                cancelNotification(context)
                warnIfLeftOpen(context)
            }
            else -> Log.e(TAG, "Transición desconocida: ${event.geofenceTransition}")
        }
    }

    private fun saveGeofenceState(context: Context, isInside: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_IS_INSIDE_GEOFENCE, isInside).apply()
        notifyWidget(context)
    }

    /** Al salir: consulta Home Assistant y avisa solo si el porton no esta cerrado ni cerrandose. */
    private fun warnIfLeftOpen(context: Context) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            GarageApi.fetchStatus()
                .onSuccess { status ->
                    if (status.phase in setOf(GarageStatus.Phase.OPEN, GarageStatus.Phase.STOPPED, GarageStatus.Phase.OPENING)) {
                        showNotification(
                            context, R.string.geofence_left_open_title, R.string.geofence_left_open_text,
                            R.string.geofence_action_close, R.drawable.ic_garage_closed, ACTION_CLOSE_FROM_NOTIFICATION
                        )
                    }
                }
                .onFailure { Log.e(TAG, "No se pudo consultar el portón al salir", it) }
            pending.finish()
        }
    }

    /** Lanza el script verificado con objetivo explicito (nunca alterna: no puede hacer lo contrario por error). */
    private fun move(context: Context, target: GarageStatus.Target) {
        cancelNotification(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            GarageApi.moveGarage(target)
                .onFailure { Log.e(TAG, "No se pudo mover el portón ($target) desde la notificación", it) }
            pending.finish()
        }
    }

}
