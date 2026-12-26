package com.affonso.snesjunto.core

/** Botões dos controles 1 a 4 num quadro; índice 0 = controle 1. Controle sem ninguém = 0. */
data class FrameInputs(val pads: IntArray) {
    init { require(pads.size == PADS) }

    override fun equals(other: Any?) = other is FrameInputs && pads.contentEquals(other.pads)
    override fun hashCode() = pads.contentHashCode()
    override fun toString() = "FrameInputs(${pads.joinToString()})"

    companion object { const val PADS = 4 }
}

/** Fornece os botões de cada quadro. `null` significa que ainda não há dados: o jogo espera. */
fun interface InputSource {
    fun inputsFor(frame: Int): FrameInputs?
}
