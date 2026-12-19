package com.github.diegood.mygaragedoor

import android.content.Context
import android.content.pm.PackageManager
import androidx.car.app.Session
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.CarSensors
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostico: mientras la app esta abierta en Android Auto, lee todo lo que la libreria deja
 * pedir al coche y lo guarda en el telefono para verlo en Ajustes ("Datos del coche").
 * Cada dato va con su estado (SUCCESS, UNAVAILABLE, UNIMPLEMENTED...): asi se ve que envia el coche.
 */
class CarDataReporter(private val session: Session) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val data = linkedMapOf<String, String>()
    private val removers = mutableListOf<() -> Unit>()

    override fun onCreate(owner: LifecycleOwner) {
        val carContext = session.carContext
        data["nivel_api_coche"] = carContext.carAppApiLevel.toString()
        // CarHardwareManager existe desde la API de coche 3
        // Los permisos se conceden en el movil (Ajustes > Datos del coche): pedirlos desde el coche
        // abre una actividad en la pantalla del coche y Android 17 lo bloquea cerrando la app.
        val (granted, denied) = PERMISSIONS.partition {
            ContextCompat.checkSelfPermission(carContext, it) == PackageManager.PERMISSION_GRANTED
        }
        data["permisos_concedidos"] = granted.joinToString { it.substringAfterLast('.') }
        data["permisos_sin_conceder"] = denied.joinToString { it.substringAfterLast('.') }
        if (carContext.carAppApiLevel >= 3) {
            // Diagnostico: un fallo aqui nunca debe cerrar la app del coche
            runCatching { listen(carContext.getCarService(CarHardwareManager::class.java)) }
                .onFailure { data["error"] = it.toString() }
        } else {
            data["aviso"] = "El coche no da acceso a sus datos (API < 3)"
        }
        scope.launch {
            // Los sensores cambian continuamente: guardar como mucho cada 5 s
            while (isActive) {
                save()
                delay(SAVE_EVERY_MS)
            }
        }
    }

    private fun listen(hardware: CarHardwareManager) {
        val executor = ContextCompat.getMainExecutor(session.carContext)
        fun <T> put(key: String) = OnCarDataAvailableListener<T> { data[key] = it.toString() }
        val info = hardware.carInfo
        val sensors = hardware.carSensors
        // Cada dato por separado: si el coche no implementa uno, los demas siguen
        fun guard(key: String, block: () -> Unit) = runCatching(block).onFailure { data[key] = "error: ${it.message}" }

        guard("modelo") { info.fetchModel(executor, put("modelo")) }
        guard("perfil_energia") { info.fetchEnergyProfile(executor, put("perfil_energia")) }
        put<androidx.car.app.hardware.info.TollCard>("peaje").let { l -> guard("peaje") { info.addTollListener(executor, l); removers += { info.removeTollListener(l) } } }
        put<androidx.car.app.hardware.info.EnergyLevel>("nivel_energia").let { l -> guard("nivel_energia") { info.addEnergyLevelListener(executor, l); removers += { info.removeEnergyLevelListener(l) } } }
        put<androidx.car.app.hardware.info.Speed>("velocidad").let { l -> guard("velocidad") { info.addSpeedListener(executor, l); removers += { info.removeSpeedListener(l) } } }
        put<androidx.car.app.hardware.info.Mileage>("kilometraje").let { l -> guard("kilometraje") { info.addMileageListener(executor, l); removers += { info.removeMileageListener(l) } } }
        put<androidx.car.app.hardware.info.EvStatus>("estado_ev").let { l -> guard("estado_ev") { info.addEvStatusListener(executor, l); removers += { info.removeEvStatusListener(l) } } }
        val rate = CarSensors.UPDATE_RATE_NORMAL
        put<androidx.car.app.hardware.info.Compass>("brujula").let { l -> guard("brujula") { sensors.addCompassListener(rate, executor, l); removers += { sensors.removeCompassListener(l) } } }
        put<androidx.car.app.hardware.info.Accelerometer>("acelerometro").let { l -> guard("acelerometro") { sensors.addAccelerometerListener(rate, executor, l); removers += { sensors.removeAccelerometerListener(l) } } }
        put<androidx.car.app.hardware.info.Gyroscope>("giroscopio").let { l -> guard("giroscopio") { sensors.addGyroscopeListener(rate, executor, l); removers += { sensors.removeGyroscopeListener(l) } } }
        put<androidx.car.app.hardware.info.CarHardwareLocation>("ubicacion_coche").let { l -> guard("ubicacion_coche") { sensors.addCarHardwareLocationListener(rate, executor, l); removers += { sensors.removeCarHardwareLocationListener(l) } } }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        removers.forEach { runCatching(it) }
        scope.cancel()
        save()
    }

    private fun save() {
        if (data.isEmpty()) return
        session.carContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TEXT, data.entries.joinToString("\n") { (k, v) -> "$k: $v" })
            .putString(KEY_TIME, timestamp())
            .apply()
    }

    private fun timestamp() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).format(Date())

    companion object {
        private const val SAVE_EVERY_MS = 5_000L
        private const val PREFS = "car_data"
        private const val KEY_TEXT = "text"
        private const val KEY_TIME = "time"

        /** Lo ultimo recogido en el coche (texto, fecha), o null si nunca se abrio en Android Auto. */
        fun lastReport(context: Context): Pair<String, String>? {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val text = prefs.getString(KEY_TEXT, null) ?: return null
            return text to prefs.getString(KEY_TIME, "").orEmpty()
        }
        /** Permisos para leer datos del coche; se piden desde Ajustes en el movil. */
        val PERMISSIONS = listOf(
            "com.google.android.gms.permission.CAR_FUEL",
            "com.google.android.gms.permission.CAR_SPEED",
            "com.google.android.gms.permission.CAR_MILEAGE",
            "android.permission.ACCESS_FINE_LOCATION",
        )
    }
}
