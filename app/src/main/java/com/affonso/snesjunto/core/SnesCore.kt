package com.affonso.snesjunto.core

/** Fachada do núcleo Snes9x. O núcleo é global e deve ser usado por uma única thread. */
object SnesCore {
    init { System.loadLibrary("snesjunto") }

    external fun load(rom: ByteArray): Boolean
    external fun unload()
    external fun runFrame(p1: Int, p2: Int)
    external fun saveState(): ByteArray
    external fun loadState(data: ByteArray): Boolean
    external fun stateHash(): Long
    external fun sram(): ByteArray
    external fun setSram(data: ByteArray)
    external fun fps(): Double
    external fun coreVersion(): String
}
