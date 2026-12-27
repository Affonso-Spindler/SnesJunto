package com.affonso.snesjunto.net

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Conexão WebRTC com um único par. [signal] só leva as mensagens desse par; quem está na sala chega por [peerChanged].
 * O host sempre toma a iniciativa: oferece ao ver o amigo na sala e refaz a oferta quando a conexão cai.
 * Tudo roda em uma thread própria; as respostas do WebRTC são reenviadas a ela.
 */
class PeerLink(
    context: Context,
    private val signal: Signal,
    private val iceServers: List<PeerConnection.IceServer>,
    private val isHost: Boolean,
) : Link {
    @Volatile override var onMessage: (ByteArray) -> Unit = {}
    @Volatile override var onState: (LinkState) -> Unit = {}

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val factory by lazy { WebRtc.factory(context) }
    private var pc: PeerConnection? = null
    private var generation = 0          // descarta avisos de conexões já substituídas
    @Volatile private var fast: DataChannel? = null
    @Volatile private var reliable: DataChannel? = null
    private var remoteReady = false
    private val pendingIce = ArrayList<IceCandidate>()
    private var peerOnline = false
    private var connected = false
    private var everConnected = false
    private var attempts = 0
    private var closed = false

    fun start() {
        signal.onText = { text -> run { onSignal(text) } }
        // O convidado só entra com o host na sala; se nada acontecer, avisa.
        if (!isHost) schedule(FIRST_CONNECTION_S) { if (!everConnected) onState(LinkState.Failed) }
    }

    /** O par entrou ou saiu da sala. O host oferece quando ele entra. */
    fun peerChanged(online: Boolean) = run {
        if (closed) return@run
        peerOnline = online
        if (online && isHost && !connected) offer()
    }

    override fun sendFast(b: ByteArray) = send(fast, b)
    override fun sendReliable(b: ByteArray) = send(reliable, b)

    private fun send(channel: DataChannel?, b: ByteArray) = run {
        if (connected && channel?.state() == DataChannel.State.OPEN) channel.send(DataChannel.Buffer(ByteBuffer.wrap(b), true))
    }

    fun close() {
        run {
            if (closed) return@run
            closed = true
            signal.onText = {}
            signal.close()
            dropConnection()
            worker.shutdown()
        }
    }

    private fun run(block: () -> Unit) { try { worker.execute(block) } catch (_: RejectedExecutionException) { } }

    private fun schedule(seconds: Long, block: () -> Unit) {
        try { worker.schedule({ if (!closed) block() }, seconds, TimeUnit.SECONDS) } catch (_: RejectedExecutionException) { }
    }

    private fun onSignal(text: String) {
        if (closed) return
        try {
            val m = JSONObject(text)
            when (m.optString("type")) {
                "offer" -> if (!isHost) answer(m.getString("sdp"))
                "answer" -> if (isHost) pc?.setRemoteDescription(Sdp { remoteIsReady() }, SessionDescription(SessionDescription.Type.ANSWER, m.getString("sdp")))
                "ice" -> {
                    val c = IceCandidate(m.getString("mid"), m.getInt("line"), m.getString("sdp"))
                    if (remoteReady) pc?.addIceCandidate(c) else pendingIce.add(c)
                }
            }
        } catch (_: JSONException) { }
    }

    private fun offer() {
        val c = newConnection() ?: return
        val mine = generation
        attach(c.createDataChannel(FAST, DataChannel.Init().apply { ordered = false; maxRetransmits = 0 }))
        attach(c.createDataChannel(RELIABLE, DataChannel.Init()))
        c.createOffer(Sdp { publish(c, it!!) }, MediaConstraints())
        schedule(ATTEMPT_S) {
            if (mine != generation || connected || !peerOnline) return@schedule
            if (!everConnected && ++attempts >= MAX_ATTEMPTS) onState(LinkState.Failed) else offer()
        }
    }

    private fun answer(sdp: String) {
        val early = pendingIce.toList()
        val c = newConnection() ?: return
        pendingIce.addAll(early)
        c.setRemoteDescription(Sdp {
            remoteIsReady()
            c.createAnswer(Sdp { publish(c, it!!) }, MediaConstraints())
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun publish(c: PeerConnection, sdp: SessionDescription) {
        c.setLocalDescription(Sdp { signal.send(JSONObject().put("type", sdp.type.canonicalForm()).put("sdp", sdp.description).toString()) }, sdp)
    }

    private fun remoteIsReady() { remoteReady = true; pendingIce.forEach { pc?.addIceCandidate(it) }; pendingIce.clear() }

    private fun newConnection(): PeerConnection? {
        lost(reoffer = false)
        val mine = generation
        pc = factory.createPeerConnection(PeerConnection.RTCConfiguration(iceServers), object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) = run {
                if (mine == generation) signal.send(JSONObject().put("type", "ice").put("mid", c.sdpMid).put("line", c.sdpMLineIndex).put("sdp", c.sdp).toString())
            }
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState) = run {
                if (mine != generation) return@run
                if (s == PeerConnection.PeerConnectionState.FAILED) lost(reoffer = true)
                // Oscilações curtas se resolvem sozinhas; só depois disso vale refazer.
                if (s == PeerConnection.PeerConnectionState.DISCONNECTED) schedule(4) {
                    if (mine == generation && pc?.connectionState() == PeerConnection.PeerConnectionState.DISCONNECTED) lost(reoffer = true)
                }
            }
            override fun onDataChannel(channel: DataChannel) = run { if (mine == generation) attach(channel) }
            override fun onSignalingChange(s: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) = Unit
            override fun onIceConnectionReceivingChange(b: Boolean) = Unit
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) = Unit
            override fun onAddStream(s: MediaStream?) = Unit
            override fun onRemoveStream(s: MediaStream?) = Unit
            override fun onRenegotiationNeeded() = Unit
        })
        return pc
    }

    private fun attach(channel: DataChannel) {
        val mine = generation
        if (channel.label() == FAST) fast = channel else reliable = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) = Unit
            override fun onStateChange() = run { if (mine == generation) channelChanged() }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining()).also(buffer.data::get)
                run { if (mine == generation) { channelChanged(); onMessage.invoke(bytes) } }
            }
        })
        channelChanged() // o canal pode já ter aberto antes do registro
    }

    private fun channelChanged() {
        val states = listOf(fast?.state(), reliable?.state())
        if (!connected && states.all { it == DataChannel.State.OPEN }) {
            connected = true; everConnected = true; attempts = 0
            onState(LinkState.Connected)
        } else if (connected && states.any { it == DataChannel.State.CLOSED || it == DataChannel.State.CLOSING }) lost(reoffer = true)
    }

    private fun lost(reoffer: Boolean) {
        dropConnection()
        if (connected) { connected = false; onState(LinkState.Disconnected) }
        if (reoffer && isHost) schedule(1) { if (!connected && peerOnline && pc == null) offer() }
    }

    private fun dropConnection() {
        generation++
        val old = pc
        pc = null; fast = null; reliable = null; remoteReady = false; pendingIce.clear()
        old?.dispose()
    }

    /** Repassa o sucesso à thread de trabalho; falhas são tratadas pelo prazo da tentativa. */
    private inner class Sdp(private val done: (SessionDescription?) -> Unit) : SdpObserver {
        private val mine = generation
        private fun finish(sdp: SessionDescription?) = run { if (mine == generation) done(sdp) }
        override fun onCreateSuccess(sdp: SessionDescription) = finish(sdp)
        override fun onSetSuccess() = finish(null)
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    private companion object {
        const val FAST = "comandos"
        const val RELIABLE = "controle"
        const val ATTEMPT_S = 12L
        const val MAX_ATTEMPTS = 3
        // Folga para o host voltar do app de mensagens, onde o Android pode congelar o jogo.
        const val FIRST_CONNECTION_S = 180L
    }
}

/** Uma só fábrica para todas as conexões do app. */
internal object WebRtc {
    private var factory: PeerConnectionFactory? = null

    @Synchronized fun factory(context: Context): PeerConnectionFactory = factory ?: run {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        PeerConnectionFactory.builder().createPeerConnectionFactory().also { factory = it }
    }
}
