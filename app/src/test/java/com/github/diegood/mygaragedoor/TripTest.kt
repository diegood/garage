package com.github.diegood.mygaragedoor

import org.junit.Assert.assertEquals
import org.junit.Test

class TripTest {
    // 0.001 grados de latitud son ~111 m
    private val step = 0.001

    @Test
    fun sumaLaDistanciaRecorrida() {
        val t = Trip(0)
        for (i in 0..10) t.add(37.0 + i * step, -0.8, 5f, i * 10_000L, null)
        assertEquals(1112.0, t.meters, 5.0)
    }

    @Test
    fun ignoraElBaileDelGpsConElCocheParado() {
        val t = Trip(0)
        for (i in 0..30) t.add(37.0 + (if (i % 2 == 0) 0.0 else 0.00005), -0.8, 5f, i * 10_000L, 0f)
        assertEquals(0.0, t.meters, 0.1)
        assertEquals(31, t.points.size) // los puntos se guardan igual, con velocidad 0
    }

    @Test
    fun cuentaElAvanceLentoAunqueCadaPasoSeaCorto() {
        val t = Trip(0)
        // 10 m cada 10 s (atasco): cada paso no llega al minimo, pero el total si cuenta
        for (i in 0..20) t.add(37.0 + i * 0.00009, -0.8, 5f, i * 10_000L, null)
        assertEquals(200.0, t.meters, 25.0)
    }

    @Test
    fun descartaPuntosImprecisosYSaltosImposibles() {
        val t = Trip(0)
        t.add(37.0, -0.8, 5f, 0, null)
        t.add(37.5, -0.8, 5f, 10_000, null) // 55 km en 10 s
        t.add(37.001, -0.8, 80f, 20_000, null) // precision de 80 m
        t.add(37.001, -0.8, 5f, 30_000, null)
        assertEquals(111.0, t.meters, 2.0)
        assertEquals(2, t.points.size)
    }

    @Test
    fun eventoConResumenYPuntosLimitados() {
        val t = Trip(0)
        for (i in 0..2999) t.add(37.0 + i * step, -0.8, 5f, i * 10_000L, 11.1f)
        val e = t.toEvent(30_000_000, 37.1, -0.8, false)
        assertEquals(500, e.getInt("duracion_min"))
        assertEquals(40, e.getInt("velocidad_max_kmh"))
        val puntos = e.getString("puntos").split(";")
        assert(puntos.size <= 1001) { "${puntos.size} puntos" }
        assert(e.getString("puntos").length < 30_000)
        assertEquals("29990", puntos.last().split(",")[2]) // el ultimo punto siempre se conserva
    }
}
