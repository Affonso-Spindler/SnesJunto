package com.affonso.snesjunto.input

import android.view.KeyEvent

enum class Shortcut(val keyCode: Int) { SAVE(KeyEvent.KEYCODE_BUTTON_L2), LOAD(KeyEvent.KEYCODE_BUTTON_R2) }

/**
 * Atalhos em L2 e R2. Há controles que os enviam como tecla, como gatilho analógico ou dos dois
 * jeitos; cada aperto dispara uma única vez. Usar só na thread principal.
 */
class Triggers {
    private val keys = HashSet<Pair<Int, Shortcut>>()
    private val axes = HashSet<Pair<Int, Shortcut>>()

    fun onKey(deviceId: Int, keyCode: Int, down: Boolean): List<Shortcut> {
        val s = Shortcut.entries.firstOrNull { it.keyCode == keyCode } ?: return emptyList()
        return if (update(keys, deviceId to s, down)) listOf(s) else emptyList()
    }

    fun onAxes(deviceId: Int, left: Float, right: Float): List<Shortcut> =
        listOf(Shortcut.SAVE to left, Shortcut.LOAD to right).filter { (s, v) ->
            val id = deviceId to s
            update(axes, id, v >= if (id in axes) RELEASE else PRESS)
        }.map { it.first }

    fun clear() { keys.clear(); axes.clear() }

    /** Devolve se o botão acabou de ser apertado. */
    private fun update(source: HashSet<Pair<Int, Shortcut>>, id: Pair<Int, Shortcut>, down: Boolean): Boolean {
        val before = id in keys || id in axes
        if (down) source.add(id) else source.remove(id)
        return down && !before
    }

    private companion object { const val PRESS = 0.5f; const val RELEASE = 0.25f }
}
