package com.affonso.snesjunto.input

import android.view.KeyEvent.*
import org.junit.Assert.assertEquals
import org.junit.Test

class TriggersTest {
    private val t = Triggers()
    private val nada = emptyList<Shortcut>()

    @Test fun l2SalvaER2Carrega() {
        assertEquals(listOf(Shortcut.SAVE), t.onKey(1, KEYCODE_BUTTON_L2, true))
        assertEquals(listOf(Shortcut.LOAD), t.onKey(1, KEYCODE_BUTTON_R2, true))
        assertEquals(nada, t.onKey(1, KEYCODE_BUTTON_L1, true))
    }

    @Test fun segurarDisparaUmaVezESoltarRearma() {
        t.onKey(1, KEYCODE_BUTTON_L2, true)
        assertEquals(nada, t.onKey(1, KEYCODE_BUTTON_L2, true))
        assertEquals(nada, t.onKey(1, KEYCODE_BUTTON_L2, false))
        assertEquals(listOf(Shortcut.SAVE), t.onKey(1, KEYCODE_BUTTON_L2, true))
    }

    @Test fun gatilhoAnalogicoIgnoraEncostarEOscilar() {
        assertEquals(nada, t.onAxes(1, 0.4f, 0f))
        assertEquals(listOf(Shortcut.SAVE), t.onAxes(1, 0.6f, 0f))
        assertEquals(nada, t.onAxes(1, 0.4f, 0f))
        assertEquals(nada, t.onAxes(1, 0.6f, 0f))
        assertEquals(nada, t.onAxes(1, 0f, 0f))
        assertEquals(listOf(Shortcut.SAVE, Shortcut.LOAD), t.onAxes(1, 1f, 1f))
    }

    @Test fun controleQueMandaTeclaEGatilhoDisparaUmaVez() {
        assertEquals(listOf(Shortcut.LOAD), t.onAxes(1, 0f, 0.8f))
        assertEquals(nada, t.onKey(1, KEYCODE_BUTTON_R2, true))
        assertEquals(nada, t.onKey(1, KEYCODE_BUTTON_R2, false))
        assertEquals(nada, t.onAxes(1, 0f, 0.6f))
        assertEquals(nada, t.onAxes(1, 0f, 0f))
        assertEquals(listOf(Shortcut.LOAD), t.onKey(1, KEYCODE_BUTTON_R2, true))
    }

    @Test fun limparEsqueceBotoesPresos() {
        t.onKey(1, KEYCODE_BUTTON_L2, true); t.onAxes(1, 0f, 1f)
        t.clear()
        assertEquals(listOf(Shortcut.SAVE), t.onKey(1, KEYCODE_BUTTON_L2, true))
        assertEquals(listOf(Shortcut.LOAD), t.onAxes(1, 0f, 1f))
    }
}
