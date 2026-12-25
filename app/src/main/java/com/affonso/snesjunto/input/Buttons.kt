package com.affonso.snesjunto.input

/** Bits dos botões, na ordem da API libretro. */
object Buttons {
    const val B = 1 shl 0
    const val Y = 1 shl 1
    const val SELECT = 1 shl 2
    const val START = 1 shl 3
    const val UP = 1 shl 4
    const val DOWN = 1 shl 5
    const val LEFT = 1 shl 6
    const val RIGHT = 1 shl 7
    const val A = 1 shl 8
    const val X = 1 shl 9
    const val L = 1 shl 10
    const val R = 1 shl 11

    val NAMES = linkedMapOf(
        UP to "Cima", DOWN to "Baixo", LEFT to "Esquerda", RIGHT to "Direita",
        A to "A", B to "B", X to "X", Y to "Y", L to "L", R to "R", START to "Start", SELECT to "Select",
    )
}
