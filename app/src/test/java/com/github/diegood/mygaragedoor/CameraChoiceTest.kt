package com.github.diegood.mygaragedoor

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraChoiceTest {
    private fun pick(outside: Boolean, garage: String = "camera.garaje", out: String = "camera.fuera") =
        GarageCarScreen.pickCamera(outside, garage, out)

    @Test fun cocheDentroVeFuera() = assertEquals("camera.fuera", pick(outside = true))
    @Test fun cocheFueraVeGaraje() = assertEquals("camera.garaje", pick(outside = false))
    @Test fun sinCamaraDeFueraUsaGaraje() = assertEquals("camera.garaje", pick(outside = true, out = ""))
    @Test fun sinCamaraDeGarajeUsaFuera() = assertEquals("camera.fuera", pick(outside = false, garage = ""))
    @Test fun sinCamaras() = assertEquals("", pick(outside = true, garage = "", out = ""))
}
