package com.affonso.snesjunto.input

import org.junit.Assert.assertEquals
import org.junit.Test

class TouchLayoutTest {
    private val t = TouchLayout(2160f, 1000f)
    private fun mask(vararg p: Pair<Float, Float>) = t.maskFor(p.toList())
    private fun centro(b: Int) = t.buttons.first { it.button == b }.let { it.x to it.y }

    @Test fun cadaBotaoNoSeuCentro() {
        for (b in t.buttons) assertEquals(b.button, mask(b.x to b.y))
        assertEquals(8, t.buttons.size)
    }

    @Test fun direcionalEmOitoDirecoes() {
        val (x, y, r) = t.dpad
        assertEquals(Buttons.UP, mask(x to y - r * .7f))
        assertEquals(Buttons.RIGHT, mask(x + r * .7f to y))
        assertEquals(Buttons.DOWN or Buttons.LEFT, mask(x - r * .5f to y + r * .5f))
        assertEquals(0, mask(x to y)) // miolo neutro
    }

    @Test fun variosDedos() = assertEquals(
        Buttons.LEFT or Buttons.A or Buttons.B,
        mask(t.dpad.x - t.dpad.r * .7f to t.dpad.y, centro(Buttons.A), centro(Buttons.B)),
    )

    @Test fun foraDosBotoesNaoAperta() = assertEquals(0, mask(1080f to 500f))
}
