package com.github.diegood.mygaragedoor

import android.content.Context

/**
 * Estado combinado del porton a partir de las entidades de Home Assistant:
 * contacto (abierto/cerrado), movimiento, ultima direccion y % de apertura.
 */
data class GarageStatus(
    val contactOpen: Boolean?,   // binary_sensor contacto: on = abierto
    val moving: Boolean,         // binary_sensor en movimiento
    val direction: String?,      // input_select: "subiendo" / "bajando"
    val percent: Int?,           // sensor de apertura en %
    val carInside: Boolean? = null
) {
    enum class Phase { CLOSED, OPENING, CLOSING, OPEN, STOPPED, UNKNOWN }

    val phase: Phase
        get() = when {
            moving && direction == DIR_UP -> Phase.OPENING
            moving && direction == DIR_DOWN -> Phase.CLOSING
            contactOpen == false -> Phase.CLOSED
            contactOpen == null -> Phase.UNKNOWN
            (percent ?: 100) >= OPEN_THRESHOLD -> Phase.OPEN
            else -> Phase.STOPPED
        }

    /** Compatibilidad con el codigo antiguo (widget, notificacion): true = abierto. */
    val isOpen: Boolean? get() = contactOpen

    /** Que deberia hacer una pulsacion unica (widget/notificacion): abrir si esta cerrado o cerrandose. */
    val toggleTarget: Target
        get() = if (phase == Phase.CLOSED || phase == Phase.CLOSING) Target.OPEN else Target.CLOSE

    fun label(context: Context): String {
        val pct = percent?.let { " $it %" } ?: ""
        return when (phase) {
            Phase.CLOSED -> context.getString(R.string.status_closed)
            Phase.OPENING -> context.getString(R.string.status_opening) + pct
            Phase.CLOSING -> context.getString(R.string.status_closing) + pct
            Phase.OPEN -> context.getString(R.string.status_open)
            Phase.STOPPED -> context.getString(R.string.status_stopped, percent ?: 0)
            Phase.UNKNOWN -> context.getString(R.string.status_unknown)
        }
    }

    enum class Target(val objetivo: String) { OPEN("abrir"), CLOSE("cerrar") }

    companion object {
        const val DIR_UP = "subiendo"
        const val DIR_DOWN = "bajando"
        /** Igual que el script: a partir del 90 % se considera abierto. */
        const val OPEN_THRESHOLD = 90

        /** Construye el estado a partir de los "state" de cada entidad (null si no se conoce). */
        fun from(states: Map<String, String?>): GarageStatus = GarageStatus(
            contactOpen = when (states[HaConfig.stateEntityId]) {
                "on", "open" -> true
                "off", "closed" -> false
                else -> null
            },
            moving = states[HaConfig.movingEntityId] == "on",
            direction = states[HaConfig.directionEntityId],
            percent = states[HaConfig.percentEntityId]?.toDoubleOrNull()?.toInt(),
            carInside = when (states[HaConfig.carEntityId]) {
                "on" -> true
                "off" -> false
                else -> null
            }
        )
    }
}
