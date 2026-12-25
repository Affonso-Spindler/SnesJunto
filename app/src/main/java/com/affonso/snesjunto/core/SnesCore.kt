package com.affonso.snesjunto.core

import java.nio.ByteBuffer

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

    /** Copia o último quadro (RGB565) e devolve `largura shl 16 or altura`, ou 0 se não há quadro novo. Qualquer thread. */
    external fun copyFrame(target: ByteBuffer): Int

    external fun audioStart()
    external fun audioStop()

    /** Ocupação do buffer de áudio em relação ao alvo; 1.0 é o ideal. */
    external fun audioFill(): Double

    /** Maior quadro possível: 604 x 478 pixels de 2 bytes, com folga. */
    const val FRAME_BYTES = 1024 * 512 * 2
}
