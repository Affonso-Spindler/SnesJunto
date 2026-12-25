package com.affonso.snesjunto.input

import android.view.KeyEvent.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamepadMapperTest {
    private val m = GamepadMapper()

    private fun tecla(code: Int): Int {
        assertTrue(m.onKey(1, code, true))
        return m.mask().also { m.onKey(1, code, false); assertEquals(0, m.mask()) }
    }

    @Test fun posicaoFisica() {
        assertEquals(Buttons.B, tecla(KEYCODE_BUTTON_A))
        assertEquals(Buttons.A, tecla(KEYCODE_BUTTON_B))
        assertEquals(Buttons.Y, tecla(KEYCODE_BUTTON_X))
        assertEquals(Buttons.X, tecla(KEYCODE_BUTTON_Y))
        assertEquals(Buttons.L, tecla(KEYCODE_BUTTON_L1))
        assertEquals(Buttons.R, tecla(KEYCODE_BUTTON_R1))
        assertEquals(Buttons.START, tecla(KEYCODE_BUTTON_START))
        assertEquals(Buttons.SELECT, tecla(KEYCODE_BUTTON_SELECT))
        assertEquals(Buttons.UP, tecla(KEYCODE_DPAD_UP))
    }

    @Test fun bitsNaOrdemLibretro() = assertEquals(
        (0..11).map { 1 shl it },
        with(Buttons) { listOf(B, Y, SELECT, START, UP, DOWN, LEFT, RIGHT, A, X, L, R) },
    )

    @Test fun zonaMortaDe035() {
        m.onAxis(1, 0.34f, -0.34f, 0f, 0f)
        assertEquals(0, m.mask())
        m.onAxis(1, 0.36f, -0.36f, 0f, 0f)
        assertEquals(Buttons.RIGHT or Buttons.UP, m.mask())
    }

    @Test fun hatEAnalogicoCombinam() {
        m.onAxis(1, 0f, 1f, -1f, 0f)
        assertEquals(Buttons.LEFT or Buttons.DOWN, m.mask())
        m.onAxis(1, 0f, 0f, 0f, 0f)
        assertEquals(0, m.mask())
    }

    @Test fun desconexaoSoltaTudo() {
        m.onKey(1, KEYCODE_BUTTON_A, true)
        m.onAxis(1, 1f, 0f, 0f, 0f)
        m.onKey(2, KEYCODE_BUTTON_START, true)
        m.onDeviceRemoved(1)
        assertEquals(Buttons.START, m.mask())
    }

    @Test fun opostosSeAnulam() {
        m.onKey(1, KEYCODE_DPAD_LEFT, true)
        m.onKey(1, KEYCODE_DPAD_UP, true)
        m.onAxis(1, 1f, 0f, 0f, 0f)
        assertEquals(Buttons.UP, m.mask())
    }

    @Test fun remapeamento() {
        val r = GamepadMapper(mapOf(KEYCODE_BUTTON_A to Buttons.START))
        assertTrue(r.onKey(1, KEYCODE_BUTTON_A, true))
        assertEquals(Buttons.START, r.mask())
        assertFalse(r.onKey(1, KEYCODE_BUTTON_B, true))
    }

    @Test fun toqueMaisCurtoQueUmQuadroNaoSePerde() {
        m.onKey(1, KEYCODE_BUTTON_A, true); m.onKey(1, KEYCODE_BUTTON_A, false)
        assertEquals(Buttons.B, m.sample())
        assertEquals(0, m.sample())
        m.onKey(1, KEYCODE_BUTTON_A, true)
        assertEquals(Buttons.B, m.sample()); assertEquals(Buttons.B, m.sample())
        m.onKey(1, KEYCODE_BUTTON_A, false)
        assertEquals(0, m.sample())
    }

    @Test fun controleNaTelaSomaAoGamepad() {
        m.onTouch(Buttons.UP); m.onKey(1, KEYCODE_BUTTON_A, true)
        assertEquals(Buttons.UP or Buttons.B, m.sample())
        m.onTouch(Buttons.START); m.onTouch(0)
        assertEquals(Buttons.START or Buttons.B, m.sample())
        assertEquals(Buttons.B, m.sample())
    }

    @Test fun soltarTudoEsqueceToquesPendentes() {
        m.onKey(1, KEYCODE_BUTTON_A, true); m.onTouch(Buttons.UP)
        m.releaseAll()
        assertEquals(0, m.sample())
    }

    @Test fun cadaAparelhoTemSeuMapeamento() {
        m.setMapping(2, mapOf(KEYCODE_BUTTON_A to Buttons.X))
        m.onKey(2, KEYCODE_BUTTON_A, true)
        assertEquals(Buttons.X, m.mask())
        m.onKey(1, KEYCODE_BUTTON_A, true)
        assertEquals(Buttons.X or Buttons.B, m.mask())
    }

    @Test fun mapeamentoVaiEVoltaComoTexto() {
        assertEquals(GamepadMapper.DEFAULT, PadMapping.parse(PadMapping.format(GamepadMapper.DEFAULT)))
        assertEquals(null, PadMapping.parse("lixo"))
    }

    @Test fun trocarBotaoRemoveATeclaAntiga() {
        val novo = PadMapping.assign(GamepadMapper.DEFAULT, KEYCODE_BUTTON_R2, Buttons.B)
        assertEquals(Buttons.B, novo[KEYCODE_BUTTON_R2])
        assertEquals(null, novo[KEYCODE_BUTTON_A])
    }

    @Test fun teclaDesconhecidaNaoEConsumida() = assertFalse(m.onKey(1, KEYCODE_VOLUME_UP, true))
}
