package com.github.diegood.mygaragedoor

import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.os.SystemClock
import android.graphics.Bitmap

/**
 * Pantalla del porton en Android Auto.
 * Muestra el estado (Cerrado, Abriendo 45 %, ...) y dos botones explicitos que lanzan
 * el script verificado de Home Assistant. Mientras se mueve, se actualiza cada 2 s.
 */
class GarageCarScreen(carContext: CarContext) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null

    private var status: GarageStatus? = null
    private var camera: Bitmap? = null
    private var error: String? = null
    private var sending = false
    /** Hasta cuando seguir refrescando rapido tras una orden (el movimiento tarda en detectarse). */
    private var fastUntil = 0L

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = startPolling()
            override fun onStop(owner: LifecycleOwner) { pollJob?.cancel() }
            override fun onDestroy(owner: LifecycleOwner) = scope.cancel()
        })
    }

    override fun onGetTemplate(): PaneTemplate {
        val title = carContext.getString(R.string.app_name)
        if (!GarageApi.hasConfiguration()) {
            return PaneTemplate.Builder(
                Pane.Builder().addRow(
                    Row.Builder()
                        .setTitle(carContext.getString(R.string.garage_label))
                        .addText(carContext.getString(R.string.config_missing))
                        .build()
                ).build()
            ).setTitle(title).setHeaderAction(Action.APP_ICON).build()
        }

        val current = status
        if (current == null && error == null) {
            return PaneTemplate.Builder(Pane.Builder().setLoading(true).build())
                .setTitle(title).setHeaderAction(Action.APP_ICON).build()
        }

        val pane = Pane.Builder()
        // Pane.setImage existe desde la API de coche 4; en hosts mas viejos se omite la camara
        camera?.takeIf { carContext.carAppApiLevel >= 4 }?.let {
            pane.setImage(CarIcon.Builder(IconCompat.createWithBitmap(it)).build())
        }
        pane.addRow(
            Row.Builder()
                .setTitle(carContext.getString(R.string.garage_label))
                .addText(
                    when {
                        sending -> carContext.getString(R.string.status_sending)
                        error != null && current == null -> error!!
                        else -> current!!.label(carContext)
                    }
                )
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, iconFor(current))).build())
                .build()
        )
        current?.carInside?.let { inside ->
            pane.addRow(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.car_label))
                    .addText(carContext.getString(if (inside) R.string.car_inside else R.string.car_outside))
                    .build()
            )
        }

        // Dos botones explicitos; el sugerido (segun el estado) va como principal
        val suggested = current?.toggleTarget
        GarageStatus.Target.values().forEach { target ->
            val builder = Action.Builder()
                .setTitle(carContext.getString(if (target == GarageStatus.Target.OPEN) R.string.action_open else R.string.action_close))
                .setOnClickListener { move(target) }
            if (target == suggested) {
                builder.setFlags(Action.FLAG_PRIMARY)
                builder.setBackgroundColor(CarColor.BLUE)
            }
            pane.addAction(builder.build())
        }

        return PaneTemplate.Builder(pane.build())
            .setTitle(title)
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle(carContext.getString(R.string.action_refresh))
                            .setOnClickListener { refresh() }
                            .build()
                    )
                    .build()
            )
            .build()
    }

    private fun iconFor(s: GarageStatus?): Int = when (s?.phase) {
        GarageStatus.Phase.CLOSED -> R.drawable.ic_garage_closed
        GarageStatus.Phase.OPEN, GarageStatus.Phase.STOPPED -> R.drawable.ic_garage_open
        GarageStatus.Phase.OPENING, GarageStatus.Phase.CLOSING -> R.drawable.ic_garage_loading
        else -> R.drawable.ic_garage_unknown
    }

    /** Refresca cada 2 s mientras se mueve (o justo tras una orden) y cada 5 s en reposo (refresca tambien la camara). */
    private fun startPolling() {
        if (!GarageApi.hasConfiguration()) { invalidate(); return }
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                refreshNow()
                val fast = status?.moving == true || SystemClock.elapsedRealtime() < fastUntil
                delay(if (fast) 2_000 else 5_000)
            }
        }
    }

    private fun refresh() {
        scope.launch { refreshNow() }
    }

    private suspend fun refreshNow() {
        GarageApi.fetchCameraSnapshots()?.let { camera = it; invalidate() }
        GarageApi.fetchStatus()
            .onSuccess { newStatus ->
                error = null
                if (newStatus != status) { status = newStatus; invalidate() }
            }
            .onFailure { e ->
                Log.e("GarageCar", "Fallo Home Assistant", e)
                val msg = carContext.getString(R.string.status_error)
                if (error != msg) { error = msg; invalidate() }
            }
    }

    private fun move(target: GarageStatus.Target) {
        if (sending) return
        sending = true
        invalidate()
        scope.launch {
            GarageApi.moveGarage(target)
                .onSuccess {
                    fastUntil = SystemClock.elapsedRealtime() + 60_000
                    CarToast.makeText(
                        carContext,
                        carContext.getString(if (target == GarageStatus.Target.OPEN) R.string.toast_opening else R.string.toast_closing),
                        CarToast.LENGTH_SHORT
                    ).show()
                }
                .onFailure { e ->
                    Log.e("GarageCar", "Fallo al lanzar el script", e)
                    CarToast.makeText(carContext, R.string.status_error, CarToast.LENGTH_LONG).show()
                }
            sending = false
            invalidate()
            startPolling() // reinicia el ciclo para pasar a refresco rapido
        }
    }
}
