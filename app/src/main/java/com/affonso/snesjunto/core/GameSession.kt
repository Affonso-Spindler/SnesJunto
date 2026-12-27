package com.affonso.snesjunto.core

import com.affonso.snesjunto.net.CorePort
import com.affonso.snesjunto.net.NetSession
import java.io.IOException

/** Um jogo aberto: laço, saves e, se houver, a partida online. */
class GameSession(private val store: SaveStore, private val readPad: () -> Int) : CorePort {
    private val solo = InputSource { FrameInputs(intArrayOf(readPad(), 0, 0, 0)) }

    /** Aviso de quadro pronto, para a tela redesenhar. */
    @Volatile var onImage: () -> Unit = {}
    private var id = ""
    private var saver: AutoSaver? = null
    private var net: NetSession? = null
    private val loop = EmulationLoop(solo) { frame ->
        saver?.tick(frame)
        net?.onFrame(frame)
        onImage()
    }

    init { loop.start() }

    /**
     * Com [keepSaves] falso (convidado), nenhum save do aparelho é lido nem alterado.
     * [multitap] só na sala de "até 4", igual em todos os aparelhos.
     */
    fun open(id: String, rom: ByteArray, keepSaves: Boolean = true, multitap: Boolean = false): Boolean = loop.onCoreThread {
        if (!SnesCore.load(rom)) return@onCoreThread false
        SnesCore.setMultitap(multitap)
        this.id = id
        if (keepSaves) {
            store.readSram(id)?.let(SnesCore::setSram)
            saver = AutoSaver(SnesCore::sram, { store.writeSram(id, it) }).also { it.start() }
        }
        true
    }

    fun fps(): Double = loop.onCoreThread { SnesCore.fps() }

    fun attach(session: NetSession) = loop.onCoreThread { net = session; loop.source = session }

    /** Encerra a parte online e segue com o controle 1 local. */
    fun detach() = loop.onCoreThread { net = null; loop.source = solo }

    fun resume() = loop.resume()

    fun pause() {
        loop.pause()
        flush()
    }

    /** Grava o save agora, sem parar o laço. */
    fun flush() = loop.post { saver?.flush() }

    fun hasQuickSave() = store.readQuick(id) != null
    fun quickSave(): Boolean = loop.onCoreThread {
        try { store.writeQuick(id, SnesCore.saveState()); true } catch (_: IOException) { false }
    }
    fun readQuick(): ByteArray? = store.readQuick(id)
    fun quickLoad(): Boolean = readQuick()?.let { s -> loop.onCoreThread { SnesCore.loadState(s) } } ?: false

    fun close() {
        loop.pause()
        loop.onCoreThread { saver?.flush(); SnesCore.unload() }
        loop.stop()
    }

    // CorePort: usado pela partida online, já na thread do núcleo.
    override var frame: Int by loop::frame
    override fun save() = SnesCore.saveState()
    override fun load(state: ByteArray) = SnesCore.loadState(state)
    override fun hash() = SnesCore.stateHash()
    override fun post(block: () -> Unit) = loop.post(block)
}
