package com.affonso.snesjunto.input

import android.view.KeyEvent
import kotlin.math.abs

/** Converte eventos de gamepad na máscara de [Buttons]. O padrão segue a posição física dos botões. */
class GamepadMapper(private val mapping: Map<Int, Int> = DEFAULT) {
    private val perDevice = HashMap<Int, Map<Int, Int>>()
    private val keys = HashMap<Int, HashMap<Int, Int>>() // aparelho -> tecla -> botão
    private val axes = HashMap<Int, Int>()
    private var touch = 0
    private var tapped = 0 // apertados desde a última leitura, mesmo que já soltos

    @Synchronized fun setMapping(deviceId: Int, mapping: Map<Int, Int>) { perDevice[deviceId] = mapping }

    /** Devolve se a tecla pertence ao jogo. */
    @Synchronized fun onKey(deviceId: Int, keyCode: Int, down: Boolean): Boolean {
        val held = keys.getOrPut(deviceId) { HashMap() }
        if (!down) held.remove(keyCode)?.let { return true }
        val button = (perDevice[deviceId] ?: mapping)[keyCode] ?: return false
        if (down) { held[keyCode] = button; tapped = tapped or button }
        return true
    }

    /** Devolve se há alguma direção apertada. */
    @Synchronized fun onAxis(deviceId: Int, x: Float, y: Float, hatX: Float, hatY: Float): Boolean {
        val directions = direction(x, Buttons.LEFT, Buttons.RIGHT) or direction(hatX, Buttons.LEFT, Buttons.RIGHT) or
            direction(y, Buttons.UP, Buttons.DOWN) or direction(hatY, Buttons.UP, Buttons.DOWN)
        axes[deviceId] = directions
        return directions != 0
    }

    @Synchronized fun onDeviceRemoved(deviceId: Int) { keys.remove(deviceId); axes.remove(deviceId) }

    /** Botões apertados na tela neste momento. */
    @Synchronized fun onTouch(mask: Int) { touch = mask; tapped = tapped or mask }

    @Synchronized fun releaseAll() { keys.clear(); axes.clear(); touch = 0; tapped = 0 }

    /** Leitura de um quadro do jogo: inclui toques mais curtos que o intervalo entre leituras. */
    @Synchronized fun sample(): Int = cancelOpposites(mask() or tapped).also { tapped = 0 }

    @Synchronized fun mask(): Int {
        var m = touch
        keys.values.forEach { held -> held.values.forEach { m = m or it } }
        axes.values.forEach { m = m or it }
        return cancelOpposites(m)
    }

    private fun direction(v: Float, negative: Int, positive: Int) =
        if (abs(v) < DEAD_ZONE) 0 else if (v < 0) negative else positive

    companion object {
        const val DEAD_ZONE = 0.35f

        val DEFAULT = mapOf(
            KeyEvent.KEYCODE_BUTTON_A to Buttons.B,
            KeyEvent.KEYCODE_BUTTON_B to Buttons.A,
            KeyEvent.KEYCODE_BUTTON_X to Buttons.Y,
            KeyEvent.KEYCODE_BUTTON_Y to Buttons.X,
            KeyEvent.KEYCODE_BUTTON_L1 to Buttons.L,
            KeyEvent.KEYCODE_BUTTON_R1 to Buttons.R,
            KeyEvent.KEYCODE_BUTTON_START to Buttons.START,
            KeyEvent.KEYCODE_BUTTON_SELECT to Buttons.SELECT,
            KeyEvent.KEYCODE_DPAD_UP to Buttons.UP,
            KeyEvent.KEYCODE_DPAD_DOWN to Buttons.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to Buttons.LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT to Buttons.RIGHT,
        )

        /** O direcional do SNES não permite lados opostos ao mesmo tempo. */
        fun cancelOpposites(mask: Int): Int {
            var m = mask
            for (pair in listOf(Buttons.UP or Buttons.DOWN, Buttons.LEFT or Buttons.RIGHT)) if (m and pair == pair) m = m and pair.inv()
            return m
        }
    }
}
