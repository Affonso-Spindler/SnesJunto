package com.affonso.snesjunto.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PadUseTest {
    private val uso = PadUse()

    @Test fun soValeDepoisDeSerUsado() {
        assertFalse(uso.inUse)
        uso.onInput(7)
        assertTrue(uso.inUse)
    }

    @Test fun tocarNaTelaTrazOsBotoesDeVoltaAteOProximoComando() {
        uso.onInput(7)
        uso.onTouch()
        assertFalse(uso.inUse)
        uso.onInput(7)
        assertTrue(uso.inUse)
    }

    @Test fun soPerderOControleEmUsoConta() {
        uso.onInput(7)
        assertFalse(uso.onGone(3))
        assertTrue(uso.inUse)
        assertTrue(uso.onGone(7))
        assertFalse(uso.inUse)
        assertFalse(uso.onGone(7))
    }

    @Test fun reconheceLeitorDeDigitalPeloNome() {
        for (n in listOf("uinput-elan", "uinput-fpc", "uinput-goodix", "uinput_goodix", "fpc1020", "goodix_fp", "Fingerprint Sensor", "xiaomi-fp")) assertTrue(n, isFingerprintReader(n))
        for (n in listOf("Xbox Wireless Controller", "8BitDo SN30 Pro", "Xiaomi Bluetooth Gamepad", "Wireless Controller", "FPS Gamepad", "")) assertFalse(n, isFingerprintReader(n))
    }

    @Test fun direcionalParadoNaoContaComoUso() {
        val m = GamepadMapper()
        assertEquals(false, m.onAxis(1, 0.1f, -0.2f, 0f, 0f))
        assertEquals(true, m.onAxis(1, 1f, 0f, 0f, 0f))
        assertEquals(false, m.onAxis(1, 0f, 0f, 0f, 0f))
    }
}
