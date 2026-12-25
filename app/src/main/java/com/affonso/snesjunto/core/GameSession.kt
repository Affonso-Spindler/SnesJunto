package com.affonso.snesjunto.core

/** Um jogo aberto: laço, saves e imagem. */
class GameSession(private val id: String, private val store: SaveStore, private val readPad: () -> Int) {
    private val solo = InputSource { FrameInputs(readPad(), 0) }

    /** Avisos de quadro pronto, para a tela redesenhar. */
    @Volatile var onImage: () -> Unit = {}
    private var saver: AutoSaver? = null
    val loop = EmulationLoop(solo) { frame ->
        saver?.tick(frame)
        onImage()
    }

    fun open(rom: ByteArray): Boolean {
        loop.start()
        val ok = loop.onCoreThread {
            SnesCore.load(rom).also { loaded ->
                if (loaded) {
                    store.readSram(id)?.let(SnesCore::setSram)
                    saver = AutoSaver(SnesCore::sram, { store.writeSram(id, it) }).also { it.start() }
                }
            }
        }
        if (!ok) loop.stop()
        return ok
    }

    fun resume() = loop.resume()

    fun pause() {
        loop.pause()
        loop.post { saver?.flush() }
    }

    fun hasQuickSave() = store.readQuick(id) != null
    fun quickSave(): Boolean = loop.onCoreThread {
        try { store.writeQuick(id, SnesCore.saveState()); true } catch (_: java.io.IOException) { false }
    }
    fun quickLoad(): Boolean = store.readQuick(id)?.let { s -> loop.onCoreThread { SnesCore.loadState(s) } } ?: false

    fun close() {
        loop.pause()
        loop.onCoreThread { saver?.flush(); SnesCore.unload() }
        loop.stop()
    }
}
