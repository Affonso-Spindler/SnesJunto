package com.affonso.snesjunto.core

data class FrameInputs(val p1: Int, val p2: Int)

/** Fornece os botões de cada quadro. `null` significa que ainda não há dados: o jogo espera. */
fun interface InputSource {
    fun inputsFor(frame: Int): FrameInputs?
}
