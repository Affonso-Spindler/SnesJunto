package com.affonso.snesjunto.input

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Separa toque rápido (ao soltar) de segurar (assim que completa [HOLD_MS]). Usar em uma só thread. */
class LongPress(
    private val scope: CoroutineScope,
    private val onShort: (Shortcut) -> Unit,
    private val onLong: (Shortcut) -> Unit,
) {
    private val waiting = HashMap<Shortcut, Job>()

    fun press(s: Shortcut) {
        waiting.remove(s)?.cancel()
        waiting[s] = scope.launch { delay(HOLD_MS); waiting.remove(s); onLong(s) }
    }

    fun release(s: Shortcut) { waiting.remove(s)?.let { it.cancel(); onShort(s) } }

    fun clear() { waiting.values.forEach { it.cancel() }; waiting.clear() }

    private companion object { const val HOLD_MS = 1500L }
}
