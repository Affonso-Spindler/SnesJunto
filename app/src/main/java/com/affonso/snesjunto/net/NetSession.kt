package com.affonso.snesjunto.net

import com.affonso.snesjunto.core.FrameInputs
import com.affonso.snesjunto.core.InputSource
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Uma partida online. Fluxo: o host se apresenta, o convidado carrega o mesmo jogo e responde, o
 * host mede a rede e envia seu estado, os dois o carregam e jogam em [Lockstep]. Reconexão e
 * divergência repetem o mesmo caminho a partir do quadro do host.
 *
 * Todo o estado interno é tocado apenas na thread do núcleo ([CorePort.post]).
 */
class NetSession(
    private val link: Link,
    private val core: CorePort,
    private val isHost: Boolean,
    private val versions: Versions,
    @Volatile var fps: Double,
    private val readPad: () -> Int,
    private val clock: () -> Long,
) : InputSource {
    @Volatile var state: NetState = NetState.Connecting; private set
    var onState: (NetState) -> Unit = {}
    /** Emoji para mostrar, e se fui eu que mandei. */
    var onEmoji: (String, Boolean) -> Unit = { _, _ -> }

    /** Convidado: carregar o jogo (id, nome) e responder se conseguiu, chamando antes [setGame]. */
    var prepareGame: (String, String, (Boolean) -> Unit) -> Unit = { _, _, done -> done(false) }

    @Volatile var delay = 0; private set
    private var gameId: String? = null
    private var gameName = ""
    // Por ora, 2 jogadores: host no controle 0, convidado no 1; cada um tem só o outro como par.
    private val me = if (isHost) 0 else 1
    private val peer = if (isHost) 1 else 0
    private val lockstep = Lockstep(me, isHost, DelayPolicy.MIN)
    private var epoch = 0
    private var playing = false        // estado sincronizado; a partida pode andar
    private var everConnected = false
    private var submitted = -1
    private var lastSend = 0L
    private var waitingSince = NEVER
    private var disconnectedAt = NEVER
    private var lastEmoji = NEVER
    private var iPaused = false
    private var peerPaused = false
    private val stalls = ArrayDeque<Long>()
    private val myHashes = HashMap<Int, Long>()
    private val peerHashes = HashMap<Int, Long>()
    private val desyncs = ArrayDeque<Long>()
    // Medição da rede, só no host.
    private var probing = false
    private var probeStart = 0L
    private var lastProbe = 0L
    private val rtts = ArrayList<Double>()
    // Estado em recebimento, só no convidado.
    private var incoming: Msg.StateBegin? = null
    private var parts = arrayOfNulls<ByteArray>(0)

    init {
        link.onMessage = { data -> core.post { receive(data) } }
        link.onState = { s -> core.post { linkChanged(s) } }
    }

    val finished get() = state is NetState.Failed || state is NetState.Ended

    fun setGame(id: String, name: String) { gameId = id; gameName = name }

    fun pause() = core.post {
        if (!finished && !iPaused) { iPaused = true; if (playing) announcePause(); refreshState() }
    }

    fun resume() = core.post {
        if (!finished && iPaused) {
            iPaused = false
            send(Msg.Resume(me))
            if (!peerPaused) lockstep.clearPause()
            waitingSince = NEVER
            refreshState()
        }
    }

    /**
     * Host: volta a um save e leva o amigo junto, pelo mesmo caminho de uma divergência. Só com a
     * partida sincronizada (pausada ou não); [done] diz se carregou.
     */
    fun loadState(saved: ByteArray, done: (Boolean) -> Unit) = core.post {
        if (finished || !isHost || !playing) return@post done(false)
        val ok = core.load(saved)
        sendState(delay) // mesmo se falhou: garante os dois no mesmo ponto
        done(ok)
    }

    /** Não passa pelo jogo, então não afeta a sincronia. */
    fun sendEmoji(emoji: String) = core.post {
        val now = clock()
        val connected = everConnected && disconnectedAt == NEVER
        if (!finished && connected && (lastEmoji == NEVER || now - lastEmoji >= EMOJI_MS)) {
            lastEmoji = now
            send(Msg.Emoji(me, emoji))
            onEmoji(emoji, true)
        }
    }

    fun leave() = core.post { if (!finished) { send(Msg.Bye); change(NetState.Ended("")) } }

    /** Chamar com frequência, na thread do núcleo; cuida dos prazos. */
    fun tick() {
        if (finished) return
        val now = clock()
        if (disconnectedAt != NEVER && now - disconnectedAt >= RECONNECT_MS) return finish(NetState.Ended("A conexão com seu amigo caiu."))
        if (probing) probe(now)
    }

    override fun inputsFor(frame: Int): FrameInputs? {
        if (finished || !playing) return null
        val now = clock()
        if (submitted < frame) {
            lockstep.submitLocal(frame, readPad())
            link.sendFast(lockstep.packetFor(peer))
            submitted = frame; lastSend = now
        }
        val inputs = lockstep.inputsFor(frame)
        if (inputs == null) {
            if (now - lastSend >= RESEND_MS) { link.sendFast(lockstep.packetFor(peer)); lastSend = now }
            if (iPaused || peerPaused) return null
            if (waitingSince == NEVER) waitingSince = now
            if (now - waitingSince > WAITING_MS) change(NetState.Waiting)
            return null
        }
        if (waitingSince != NEVER) {
            if (now - waitingSince >= STALL_MS) stalled(now)
            waitingSince = NEVER
            refreshState()
        }
        return inputs
    }

    /** Chamar após cada quadro, na thread do núcleo, com o total de quadros executados. */
    fun onFrame(frame: Int) {
        if (!playing || frame % HASH_EVERY != 0) return
        val hash = core.hash()
        send(Msg.Hash(epoch, frame, hash))
        myHashes[frame] = hash
        compare(frame)
    }

    private fun linkChanged(s: LinkState) {
        if (finished) return
        when (s) {
            LinkState.Connected -> {
                everConnected = true; disconnectedAt = NEVER
                stopPlaying(NetState.Syncing)
                if (isHost) gameId?.let { send(Msg.Hello(versions.protocol, versions.core, it, gameName, me)) }
            }
            LinkState.Disconnected -> if (everConnected && disconnectedAt == NEVER) {
                disconnectedAt = clock()
                stopPlaying(NetState.Reconnecting)
            }
            LinkState.Failed ->
                finish(if (everConnected) NetState.Ended("A conexão com seu amigo caiu.") else NetState.Failed("Não foi possível conectar. Tentem outra rede."))
        }
    }

    private fun receive(data: ByteArray) {
        if (finished) return
        if (data.isNotEmpty() && data[0] == Lockstep.TYPE) { if (playing || !isHost) lockstep.onPacket(peer, data); return }
        when (val m = Packets.decode(data) ?: return) {
            is Msg.Hello -> hello(m)
            is Msg.Reject -> finish(NetState.Failed(rejection(m.reason, mine = false)))
            is Msg.StateBegin -> if (!isHost) begin(m)
            is Msg.StateChunk -> if (!isHost) chunk(m)
            is Msg.Ready -> if (isHost && m.epoch == epoch && !playing) { send(Msg.Start(epoch)); startPlaying() }
            is Msg.Start -> if (!isHost && m.epoch == epoch && incoming == null) startPlaying()
            is Msg.Hash -> if (m.epoch == epoch && playing) { peerHashes[m.frame] = m.hash; compare(m.frame) }
            is Msg.Pause -> if (playing) { peerPaused = true; lockstep.schedulePause(m.frame); waitingSince = NEVER; refreshState() }
            is Msg.Resume -> { peerPaused = false; if (!iPaused) lockstep.clearPause(); waitingSince = NEVER; refreshState() }
            is Msg.Ping -> link.sendFast(Packets.encode(Msg.Pong(m.time)))
            is Msg.Pong -> if (probing) (clock() - m.time).takeIf { it in 0..5000 }?.let { rtts.add(it.toDouble()) }
            is Msg.Delay -> if (playing) raiseDelay(m.frames)
            is Msg.Emoji -> if (Emojis.isKnown(m.text)) onEmoji(m.text, false)
            Msg.Bye -> finish(NetState.Ended("Seu amigo saiu da partida."))
            is Msg.Leave, is Msg.Peers -> Unit // só com mais de 2 jogadores
        }
    }

    private fun hello(m: Msg.Hello) {
        if (m.protocol != versions.protocol || m.core != versions.core) return reject(Msg.REJECT_VERSION)
        if (isHost) {
            if (m.gameId != gameId) return reject(Msg.REJECT_GAME)
            probing = true; probeStart = clock(); lastProbe = 0; rtts.clear()
            return
        }
        val answer = { send(Msg.Hello(versions.protocol, versions.core, m.gameId, m.gameName, me)) }
        if (gameId == m.gameId) return answer()
        gameName = m.gameName
        prepareGame(m.gameId, m.gameName) { ok -> core.post { if (!finished) if (ok) answer() else reject(Msg.REJECT_GAME) } }
    }

    private fun reject(reason: Int) { send(Msg.Reject(reason)); finish(NetState.Failed(rejection(reason, mine = true))) }

    private fun rejection(reason: Int, mine: Boolean) = when (reason) {
        Msg.REJECT_VERSION -> "Atualizem os dois para a mesma versão."
        // Quem não tem o arquivo é sempre o convidado.
        Msg.REJECT_GAME -> if (isHost) "Seu amigo precisa do mesmo arquivo de: $gameName" else "Você precisa do mesmo arquivo de: $gameName"
        Msg.REJECT_DESYNC -> "O jogo saiu de sincronia e foi encerrado."
        else -> if (mine) "Não foi possível jogar." else "Seu amigo não pôde jogar."
    }

    private fun probe(now: Long) {
        if (now - lastProbe >= 50) { lastProbe = now; link.sendFast(Packets.encode(Msg.Ping(now))) }
        val elapsed = now - probeStart
        if (elapsed < 1000 || (rtts.size < 5 && elapsed < 3000)) return
        probing = false
        val sorted = rtts.sorted()
        val measured = if (sorted.size < 5) FALLBACK_DELAY else {
            val median = sorted[sorted.size / 2]
            DelayPolicy.initial(median, sorted[sorted.size * 9 / 10] - median, fps)
        }
        sendState(maxOf(measured, delay))
    }

    private fun sendState(newDelay: Int) {
        stopPlaying(NetState.Syncing)
        epoch = (epoch + 1) and 0xFF
        delay = newDelay
        val state = core.save()
        val chunks = deflate(state).asList().chunked(CHUNK)
        send(Msg.StateBegin(epoch, core.frame, delay, state.size, chunks.size, ACTIVE))
        chunks.forEachIndexed { i, c -> send(Msg.StateChunk(epoch, i, c.toByteArray())) }
        // O host também carrega: os dois partem exatamente dos mesmos bytes.
        core.load(state)
        lockstep.resetTo(core.frame, delay, epoch, PLAYERS)
    }

    private fun begin(m: Msg.StateBegin) {
        if (m.size !in 1..MAX_STATE || m.chunks !in 1..MAX_STATE / CHUNK + 1 || m.delay !in 1..DelayPolicy.MAX || m.frame < 0) return
        stopPlaying(NetState.Syncing)
        incoming = m; parts = arrayOfNulls(m.chunks)
    }

    private fun chunk(m: Msg.StateChunk) {
        val head = incoming ?: return
        if (m.epoch != head.epoch || m.index !in parts.indices || m.data.size > CHUNK) return
        parts[m.index] = m.data
        if (parts.any { it == null }) return
        val packed = ByteArrayOutputStream().also { out -> parts.forEach { out.write(it!!) } }.toByteArray()
        incoming = null; parts = arrayOfNulls(0)
        val state = inflate(packed, head.size)
        if (state == null || !core.load(state)) return reject(0)
        epoch = head.epoch; delay = head.delay; core.frame = head.frame
        lockstep.resetTo(head.frame, head.delay, head.epoch, PLAYERS)
        send(Msg.Ready(epoch))
    }

    private fun startPlaying() {
        if (playing) return
        playing = true
        submitted = core.frame - 1; waitingSince = NEVER; stalls.clear()
        myHashes.clear(); peerHashes.clear()
        if (iPaused) announcePause()
        refreshState()
    }

    private fun stopPlaying(next: NetState) {
        playing = false; probing = false; peerPaused = false; incoming = null
        change(next)
    }

    private fun announcePause() {
        val at = core.frame + delay
        lockstep.schedulePause(at)
        send(Msg.Pause(me, at))
    }

    private fun compare(frame: Int) {
        val mine = myHashes[frame] ?: return
        val theirs = peerHashes[frame] ?: return
        myHashes.keys.removeAll { it <= frame }; peerHashes.keys.removeAll { it <= frame }
        if (mine == theirs) return
        if (!isHost) return stopPlaying(NetState.Syncing) // o host percebe o mesmo e reenvia
        val now = clock()
        desyncs.addLast(now)
        while (now - desyncs.first() > DESYNC_WINDOW_MS) desyncs.removeFirst()
        if (desyncs.size >= MAX_DESYNCS) reject(Msg.REJECT_DESYNC) else sendState(delay)
    }

    private fun stalled(now: Long) {
        stalls.addLast(now)
        while (now - stalls.first() > STALL_WINDOW_MS) stalls.removeFirst()
        if (stalls.size < MAX_STALLS || delay >= DelayPolicy.MAX) return
        raiseDelay(delay + 1)
        send(Msg.Delay(delay))
    }

    private fun raiseDelay(frames: Int) {
        if (frames !in delay + 1..DelayPolicy.MAX) return
        delay = frames
        stalls.clear()
        lockstep.scheduleDelay(frames, core.frame)
    }

    private fun refreshState() {
        if (playing) change(if (iPaused) NetState.Paused(true) else if (peerPaused) NetState.Paused(false) else NetState.Playing)
    }

    private fun finish(end: NetState) { playing = false; probing = false; change(end) }

    private fun change(next: NetState) { if (state != next) { state = next; onState(next) } }

    private fun send(m: Msg) = link.sendReliable(Packets.encode(m))

    private fun deflate(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_SPEED)
        try {
            d.setInput(data); d.finish()
            val out = ByteArrayOutputStream(); val buffer = ByteArray(CHUNK)
            while (!d.finished()) out.write(buffer, 0, d.deflate(buffer))
            return out.toByteArray()
        } finally { d.end() }
    }

    private fun inflate(data: ByteArray, size: Int): ByteArray? {
        val i = Inflater()
        try {
            i.setInput(data)
            val out = ByteArray(size)
            var n = 0
            while (n < size) { val r = i.inflate(out, n, size - n); if (r == 0) return null; n += r }
            return out
        } catch (_: DataFormatException) { return null } finally { i.end() }
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
        val PLAYERS = setOf(0, 1)
        val ACTIVE = PLAYERS.fold(0) { m, p -> m or (1 shl p) }
        const val RECONNECT_MS = 60_000L
        const val RESEND_MS = 8L
        const val WAITING_MS = 500L
        const val EMOJI_MS = 600L        // segurar o dedo no botão não vira enxurrada
        const val STALL_MS = 8L          // espera que já se percebe como engasgo
        const val STALL_WINDOW_MS = 5_000L
        const val MAX_STALLS = 12
        const val HASH_EVERY = 300
        const val DESYNC_WINDOW_MS = 300_000L
        const val MAX_DESYNCS = 3
        const val FALLBACK_DELAY = 6
        const val CHUNK = 16 * 1024
        const val MAX_STATE = 4 * 1024 * 1024
    }
}
