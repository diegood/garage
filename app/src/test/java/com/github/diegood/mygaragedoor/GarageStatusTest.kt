package com.github.diegood.mygaragedoor

import com.github.diegood.mygaragedoor.GarageStatus.Phase
import com.github.diegood.mygaragedoor.GarageStatus.Target
import org.junit.Assert.assertEquals
import org.junit.Test

class GarageStatusTest {

    private fun s(contact: Boolean?, moving: Boolean = false, dir: String? = null, pct: Int? = null) =
        GarageStatus(contactOpen = contact, moving = moving, direction = dir, percent = pct)

    @Test fun cerrado() = assertEquals(Phase.CLOSED, s(false, pct = 1).phase)

    @Test fun abierto() = assertEquals(Phase.OPEN, s(true, pct = 100).phase)

    @Test fun abiertoDesde90() = assertEquals(Phase.OPEN, s(true, pct = 90).phase)

    @Test fun paradoEntreMedias() = assertEquals(Phase.STOPPED, s(true, pct = 45).phase)

    @Test fun abriendo() = assertEquals(Phase.OPENING, s(true, moving = true, dir = "subiendo", pct = 30).phase)

    /** Al empezar a abrir el contacto aun puede marcar cerrado: manda el movimiento. */
    @Test fun abriendoConContactoAunCerrado() =
        assertEquals(Phase.OPENING, s(false, moving = true, dir = "subiendo", pct = 2).phase)

    @Test fun cerrando() = assertEquals(Phase.CLOSING, s(true, moving = true, dir = "bajando", pct = 60).phase)

    @Test fun desconocido() = assertEquals(Phase.UNKNOWN, s(null).phase)

    @Test fun abiertoSinPorcentaje() = assertEquals(Phase.OPEN, s(true).phase)

    @Test fun pulsacionUnicaCerradoAbre() = assertEquals(Target.OPEN, s(false).toggleTarget)

    @Test fun pulsacionUnicaCerrandoAbre() =
        assertEquals(Target.OPEN, s(true, moving = true, dir = "bajando", pct = 50).toggleTarget)

    @Test fun pulsacionUnicaAbiertoCierra() = assertEquals(Target.CLOSE, s(true, pct = 100).toggleTarget)

    @Test fun pulsacionUnicaAbriendoCierra() =
        assertEquals(Target.CLOSE, s(true, moving = true, dir = "subiendo", pct = 40).toggleTarget)

    @Test fun pulsacionUnicaParadoCierra() = assertEquals(Target.CLOSE, s(true, pct = 45).toggleTarget)

    @Test fun objetivosDelScript() {
        assertEquals("abrir", Target.OPEN.objetivo)
        assertEquals("cerrar", Target.CLOSE.objetivo)
    }
}
