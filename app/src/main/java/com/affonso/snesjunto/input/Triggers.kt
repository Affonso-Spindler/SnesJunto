package com.affonso.snesjunto.input

import android.view.KeyEvent

enum class Shortcut(val keyCode: Int) { SAVE(KeyEvent.KEYCODE_BUTTON_L2), LOAD(KeyEvent.KEYCODE_BUTTON_R2) }

data class TriggerEvent(val shortcut: Shortcut, val down: Boolean)

/**
 * Atalhos em L2 e R2. Há controles que os enviam como tecla, como gatilho analógico ou dos dois
 * jeitos; cada aperto e cada soltura contam uma única vez. Usar só na thread principal.
 */
class Triggers {
    private val keys = HashSet<Pair<Int, Shortcut>>()
    private val axes = HashSet<Pair<Int, Shortcut>>()

    fun onKey(deviceId: Int, keyCode: Int, down: Boolean): List<TriggerEvent> {
        val s = Shortcut.entries.firstOrNull { it.keyCode == keyCode } ?: return emptyList()
        return listOfNotNull(update(keys, deviceId to s, down))
    }

    fun onAxes(deviceId: Int, left: Float, right: Float): List<TriggerEvent> =
        listOf(Shortcut.SAVE to left, Shortcut.LOAD to right).mapNotNull { (s, v) ->
            val id = deviceId to s
            update(axes, id, v >= if (id in axes) RELEASE else PRESS)
        }

    fun clear() { keys.clear(); axes.clear() }

    /** Devolve a mudança, se o botão acabou de ser apertado ou solto. */
    private fun update(source: HashSet<Pair<Int, Shortcut>>, id: Pair<Int, Shortcut>, down: Boolean): TriggerEvent? {
        val before = id in keys || id in axes
        if (down) source.add(id) else source.remove(id)
        val now = id in keys || id in axes
        return if (now != before) TriggerEvent(id.second, now) else null
    }

    private companion object { const val PRESS = 0.5f; const val RELEASE = 0.25f }
}
