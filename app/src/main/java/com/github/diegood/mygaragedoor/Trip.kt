package com.github.diegood.mygaragedoor

import org.json.JSONObject
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Un viaje con Android Auto conectado: puntos GPS y distancia recorrida.
 * Sin clases de Android para poder probarlo en tests unitarios.
 */
class Trip(val startMs: Long) {
    data class Point(val lat: Double, val lon: Double, val timeMs: Long, val kmh: Int)

    val points = mutableListOf<Point>()
    var meters = 0.0
        private set

    // Ultimo punto desde el que se ha contado distancia: con el coche parado el GPS "baila" unos
    // metros; solo se suma al alejarse MIN_STEP_M de el, y asi tampoco se pierde el avance lento.
    private var anchor: Point? = null

    /** speedMs: la velocidad del GPS si la da; si no, se calcula con el punto anterior. */
    fun add(lat: Double, lon: Double, accuracyM: Float, timeMs: Long, speedMs: Float?) {
        if (accuracyM > MAX_ACCURACY_M) return // tuneles, garajes: posicion poco fiable
        val prev = points.lastOrNull()
        val a = anchor
        val fromAnchor = a?.let { distanceM(it.lat, it.lon, lat, lon) } ?: 0.0
        if (a != null) {
            val secs = (timeMs - a.timeMs) / 1000.0
            if (secs <= 0 || fromAnchor / secs * 3.6 > MAX_KMH) return // salto imposible
        }
        val kmh = when {
            speedMs != null -> speedMs * 3.6
            prev != null && timeMs > prev.timeMs ->
                distanceM(prev.lat, prev.lon, lat, lon) / ((timeMs - prev.timeMs) / 1000.0) * 3.6
            else -> 0.0
        }
        val p = Point(lat, lon, timeMs, kmh.roundToInt())
        points += p
        if (a == null) anchor = p
        else if (fromAnchor >= MIN_STEP_M) { meters += fromAnchor; anchor = p }
    }

    /**
     * Datos del evento coche_viaje para Home Assistant. Los puntos van como texto compacto
     * "lat,lon,segundos_desde_inicio,kmh;..." para no pasar del limite del recorder (~32 KB).
     */
    fun toEvent(endMs: Long, parkedLat: Double, parkedLon: Double, atHome: Boolean): JSONObject {
        val secs = max(1L, (endMs - startMs) / 1000)
        val step = max(1, (points.size + MAX_POINTS - 1) / MAX_POINTS)
        val kept = points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
        return JSONObject()
            .put("inicio", startMs / 1000)
            .put("fin", endMs / 1000)
            .put("duracion_min", ((secs + 30) / 60).toInt())
            .put("distancia_km", (meters / 10).roundToInt() / 100.0)
            .put("velocidad_media_kmh", (meters / secs * 3.6).roundToInt())
            .put("velocidad_max_kmh", points.maxOfOrNull { it.kmh } ?: 0)
            .put("aparcado_lat", parkedLat)
            .put("aparcado_lon", parkedLon)
            .put("en_casa", atHome)
            .put("puntos_formato", "lat,lon,segundos_desde_inicio,kmh")
            .put("puntos", kept.joinToString(";") {
                String.format(Locale.ROOT, "%.5f,%.5f,%d,%d", it.lat, it.lon, (it.timeMs - startMs) / 1000, it.kmh)
            })
    }

    companion object {
        const val INTERVAL_MS = 10_000L
        private const val MAX_ACCURACY_M = 30f
        private const val MAX_KMH = 250.0
        private const val MIN_STEP_M = 15.0
        // ~26 caracteres por punto: 1000 puntos son ~26 KB (2 h 45 min a uno cada 10 s)
        private const val MAX_POINTS = 1000

        /** Distancia en metros entre dos coordenadas (haversine). */
        fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val h = sin(dLat / 2).let { it * it } +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
            return 2 * 6_371_000.0 * asin(sqrt(h))
        }
    }
}
