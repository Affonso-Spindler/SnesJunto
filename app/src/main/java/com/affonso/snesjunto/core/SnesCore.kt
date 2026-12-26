package com.affonso.snesjunto.core

import java.nio.ByteBuffer

/** Fachada do núcleo Snes9x. O núcleo é global e deve ser usado por uma única thread. */
object SnesCore {
    init { System.loadLibrary("snesjunto") }

    external fun load(rom: ByteArray): Boolean
    external fun unload()

    /** Um quadro com os controles 1 a 4. Parâmetros soltos para não alocar por quadro. */
    external fun runFrame(p1: Int, p2: Int, p3: Int, p4: Int)

    /** Liga ou desliga o multitap na porta 2. Chamar logo após [load], antes do primeiro quadro. */
    external fun setMultitap(on: Boolean)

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
