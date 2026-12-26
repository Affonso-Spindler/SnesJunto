package com.affonso.snesjunto.net

import android.content.Context
import org.webrtc.PeerConnection

/**
 * Host: uma [PeerLink] por convidado. A de uma vaga nasce no primeiro aviso de que o convidado está na sala e fica até
 * [close]; se ela morrer (falhou sem conseguir conectar), o próximo aviso cria outra no lugar. Fecha [signals] ao fechar.
 */
class PeerHub(
    private val context: Context,
    private val signals: SignalHub,
    private val iceServers: List<PeerConnection.IceServer>,
) : Hub {
    @Volatile override var onMessage: (slot: Int, ByteArray) -> Unit = { _, _ -> }
    @Volatile override var onState: (slot: Int, LinkState) -> Unit = { _, _ -> }

    private class Entry(val link: PeerLink, val signal: Signal) { @Volatile var dead = false }

    private val links = HashMap<Int, Entry>()
    private var closed = false

    override fun start() { signals.onPeer = ::peerChanged }

    override fun sendFast(slot: Int, b: ByteArray) { current(slot)?.link?.sendFast(b) }
    override fun sendReliable(slot: Int, b: ByteArray) { current(slot)?.link?.sendReliable(b) }

    override fun close() {
        val old = synchronized(links) {
            if (closed) return
            closed = true
            signals.onPeer = { _, _ -> }
            links.values.toList().also { links.clear() }
        }
        old.forEach(::retire)
        signals.close()
    }

    private fun current(slot: Int): Entry? = synchronized(links) { links[slot] }

    private fun peerChanged(slot: Int, online: Boolean) {
        var replaced: Entry? = null
        val entry = synchronized(links) {
            if (closed) return
            val e = links[slot]
            if (online && (e == null || e.dead)) { replaced = e; open(slot).also { links[slot] = it } } else e
        }
        replaced?.let(::retire)
        entry?.link?.peerChanged(online)
    }

    /** Chamado com [links] travado. */
    private fun open(slot: Int): Entry {
        // Cada PeerLink tem o próprio Signal: o fechamento atrasado de uma antiga não desliga a nova.
        val signal = object : Signal {
            @Volatile override var onText: (String) -> Unit = {}
            override fun send(text: String) { if (current(slot)?.signal === this) signals.peer(slot).send(text) }
            override fun close() { onText = {} }
        }
        val entry = Entry(PeerLink(context, signal, iceServers, isHost = true), signal)
        signals.peer(slot).onText = { text -> current(slot)?.signal?.onText?.invoke(text) }
        entry.link.onMessage = { b -> if (current(slot) === entry) onMessage(slot, b) }
        entry.link.onState = { s ->
            if (s == LinkState.Failed) entry.dead = true
            if (current(slot) === entry) onState(slot, s)
        }
        entry.link.start()
        return entry
    }

    private fun retire(e: Entry) {
        e.link.onMessage = {}
        e.link.onState = {}
        e.link.close()
    }
}

/** Convidado: um [Hub] de um par só, o host (vaga 0), sobre uma [PeerLink]. Fecha [signals] ao fechar. */
class GuestHub(context: Context, private val signals: SignalHub, iceServers: List<PeerConnection.IceServer>) : Hub {
    @Volatile override var onMessage: (slot: Int, ByteArray) -> Unit = { _, _ -> }
    @Volatile override var onState: (slot: Int, LinkState) -> Unit = { _, _ -> }

    private val link = PeerLink(context, signals.peer(HOST), iceServers, isHost = false).also {
        it.onMessage = { b -> onMessage(HOST, b) }
        it.onState = { s -> onState(HOST, s) }
    }

    override fun start() = link.start()
    override fun sendFast(slot: Int, b: ByteArray) { if (slot == HOST) link.sendFast(b) }
    override fun sendReliable(slot: Int, b: ByteArray) { if (slot == HOST) link.sendReliable(b) }
    override fun close() { link.close(); signals.close() }

    private companion object { const val HOST = 0 }
}
