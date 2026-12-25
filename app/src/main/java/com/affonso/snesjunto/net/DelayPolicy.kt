package com.affonso.snesjunto.net

import kotlin.math.ceil

/** Quantos quadros cada comando espera para chegar ao outro lado a tempo. */
object DelayPolicy {
    const val MIN = 2
    const val MAX = 10

    fun initial(rttMs: Double, jitterMs: Double, fps: Double): Int =
        ceil((rttMs / 2 + 2 * jitterMs) * fps / 1000 - 1e-9).toInt().coerceIn(MIN, MAX)
}
