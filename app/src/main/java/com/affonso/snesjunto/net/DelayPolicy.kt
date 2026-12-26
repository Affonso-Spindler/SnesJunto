package com.affonso.snesjunto.net

import kotlin.math.ceil

/** Ida e volta medida até um convidado: mediana e variação (p90 − mediana). */
data class Rtt(val ms: Double, val jitterMs: Double)

/** Quantos quadros cada comando espera para chegar ao outro lado a tempo. */
object DelayPolicy {
    const val MIN = 2
    const val MAX = 10

    fun initial(rttMs: Double, jitterMs: Double, fps: Double): Int =
        ceil((rttMs / 2 + 2 * jitterMs) * fps / 1000 - 1e-9).toInt().coerceIn(MIN, MAX)

    /**
     * Pelo pior par: o comando de um convidado chega a outro passando pelo host, em `ida_a + ida_b`. Usa os dois
     * convidados de maior ida e volta e a maior variação. Com um só convidado, o par é (host, convidado) e o resultado é
     * o mesmo de [initial] com aquele convidado.
     */
    fun initial(rtts: List<Rtt>, fps: Double): Int {
        val worst = rtts.map { it.ms }.sortedDescending()
        val a = worst.getOrElse(0) { 0.0 }
        val b = worst.getOrElse(1) { 0.0 }
        return initial(a + b, rtts.maxOfOrNull { it.jitterMs } ?: 0.0, fps)
    }
}
