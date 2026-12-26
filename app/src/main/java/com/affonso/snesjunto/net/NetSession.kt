package com.affonso.snesjunto.net

import com.affonso.snesjunto.core.FrameInputs
import com.affonso.snesjunto.core.InputSource
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Uma partida online, em estrela com o host no centro. Fluxo: o host se apresenta a cada convidado, o convidado
 * carrega o mesmo jogo e responde, o host mede a rede dele e envia seu estado a todos, todos o carregam e jogam em
 * [Lockstep]. Entrada tardia, volta de quem caiu e divergência repetem o mesmo caminho a partir do quadro do host,
 * sempre para todos e com uma época nova.
 *
 * Sala de 2 ([players] = 2): começa sozinha no primeiro convidado e segue as regras de antes (queda de 60 s ou `Bye`
 * encerram; recusa encerra). Sala de "até 4": sala de espera até [start]; a queda de um convidado tira o controle dele
 * aos 10 s (`Leave`) e libera a vaga aos 60 s, sem parar os outros.
 *
 * Todo o estado interno é tocado apenas na thread do núcleo ([CorePort.post]).
 */
class NetSession(
    private val hub: Hub,
    private val core: CorePort,
    /** Minha vaga e meu controle: 0 = host; convidado, 1 a 3. */
    private val me: Int,
    /** Capacidade da sala: 2 ou 4. */
    private val players: Int,
    private val versions: Versions,
    @Volatile var fps: Double,
    private val readPad: () -> Int,
    private val clock: () -> Long,
    /** Só host: libera a vaga no servidor ([SignalHub.release]). */
    private val release: (Int) -> Unit = {},
) : InputSource {
    private val isHost = me == HOST
    private val room4 = players > 2

    @Volatile var state: NetState = if (isHost && room4) NetState.Lobby(setOf(HOST)) else NetState.Connecting; private set
    var onState: (NetState) -> Unit = {}
    var onEvent: (NetEvent) -> Unit = {}

    /** Convidado: carregar o jogo (id, nome) e responder se conseguiu, chamando antes [setGame]. */
    var prepareGame: (String, String, (Boolean) -> Unit) -> Unit = { _, _, done -> done(false) }

    @Volatile var delay = 0; private set
    private var gameId: String? = null
    private var gameName = ""
    private val lockstep = Lockstep(me, isHost, DelayPolicy.MIN)
    private var epoch = 0
    private var started = false        // host: [start] já foi; convidado: já recebeu um estado
    private var playing = false        // estado sincronizado; a partida pode andar
    private var inGame = setOf(HOST, me) // controles no lockstep atual, sem os que já saíram
    private var submitted = -1
    private var lastSend = 0L
    private var waitingSince = NEVER
    private var lastEmoji = NEVER
    private var iPaused = false
    private val pausers = HashSet<Int>() // quem está pausado, segundo o host
    private val stalls = ArrayDeque<Long>()
    private val myHashes = HashMap<Int, Long>()
    private val desyncs = ArrayDeque<Long>()
    /** Host: um por vaga de convidado. Convidado: um só, o host. */
    private val peers = HashMap<Int, Peer>()
    // Só no convidado.
    private var peersMask = ALL        // quem o host diz estar conectado
    private var peersKnown = false
    private var seenMask = 0
    private var incoming: Msg.StateBegin? = null
    private var parts = arrayOfNulls<ByteArray>(0)

    /** Estado de um par. */
    private class Peer(val slot: Int) {
        var linked = false             // conexão aberta
        var everLinked = false
        var accepted = false           // Hello aceito
        var measured = false           // rede medida (só host)
        var rtt: Rtt? = null           // null: poucas medidas
        var probing = false
        var probeStart = 0L
        var lastProbe = 0L
        val samples = ArrayList<Double>()
        var wasInGame = false          // já recebeu um estado como jogador
        var returning = false
        var readyEpoch = -1
        var syncSentAt = NEVER         // estado enviado e ainda sem Ready
        var disconnectedAt = NEVER
        var left = false               // Leave já anunciado
        val hashes = HashMap<Int, Long>()

        val inSync get() = linked && accepted && measured
    }

    init {
        require(me in 0 until Lockstep.PLAYERS && players in 2..Lockstep.PLAYERS && me < players)
        hub.onMessage = { slot, data -> core.post { receive(slot, data) } }
        hub.onState = { slot, s -> core.post { linkChanged(slot, s) } }
    }

    val finished get() = state is NetState.Failed || state is NetState.Ended

    fun setGame(id: String, name: String) { gameId = id; gameName = name }

    /** Host, sala de "até 4": começa a partida. Exige ao menos um convidado com a rede medida; senão, não faz nada. */
    fun start() = core.post {
        if (!isHost || finished || started || peers.values.none { it.inSync }) return@post
        started = true
        sendState(measuredDelay(0))
    }

    fun pause() = core.post {
        if (finished || iPaused) return@post
        iPaused = true
        if (isHost) { pausers.add(HOST); if (playing) announcePause(HOST) } else send(HOST, Msg.Pause(me, 0))
        refreshState()
    }

    fun resume() = core.post {
        if (finished || !iPaused) return@post
        iPaused = false
        if (isHost) unpause(HOST)
        else {
            send(HOST, Msg.Resume(me))
            if (pausers.remove(me) && pausers.isEmpty()) lockstep.clearPause()
        }
        waitingSince = NEVER
        refreshState()
    }

    /**
     * Host: volta a um save e leva todos juntos, pelo mesmo caminho de uma divergência. Só com a partida sincronizada
     * (pausada ou não) e ninguém caído; [done] diz se carregou.
     */
    fun loadState(saved: ByteArray, done: (Boolean) -> Unit) = core.post {
        if (finished || !isHost || !playing || halted().isNotEmpty()) return@post done(false)
        val ok = core.load(saved)
        sendState(delay) // mesmo se falhou: garante todos no mesmo ponto
        done(ok)
    }

    /** Não passa pelo jogo, então não afeta a sincronia. */
    fun sendEmoji(emoji: String) = core.post {
        val now = clock()
        val connected = if (isHost) peers.values.any { it.linked && it.accepted } else peer(HOST).linked
        if (!finished && connected && (lastEmoji == NEVER || now - lastEmoji >= EMOJI_MS)) {
            lastEmoji = now
            if (isHost) broadcast(Msg.Emoji(HOST, emoji)) else send(HOST, Msg.Emoji(me, emoji))
            onEvent(NetEvent.Emoji(me, emoji, mine = true))
        }
    }

    fun leave() = core.post {
        if (finished) return@post
        if (isHost) peers.values.filter { it.linked }.forEach { send(it.slot, Msg.Bye) } else send(HOST, Msg.Bye)
        change(NetState.Ended(""))
    }

    /** Chamar com frequência, na thread do núcleo; cuida dos prazos. */
    fun tick() {
        if (finished) return
        val now = clock()
        if (!isHost) {
            val host = peer(HOST)
            if (host.disconnectedAt != NEVER && now - host.disconnectedAt >= RELEASE_MS) finish(NetState.Ended("A conexão com seu amigo caiu."))
            return
        }
        for (p in peers.values.toList()) {
            if (finished) return
            if (peers[p.slot] !== p) continue
            if (p.probing) probe(p, now)
            deadlines(p, now)
        }
    }

    override fun inputsFor(frame: Int): FrameInputs? {
        if (finished || !playing) return null
        val now = clock()
        // Host: ninguém anda enquanto um jogador caído não sair (Leave) ou voltar.
        if (isHost && halted().isNotEmpty()) { refreshState(); return null }
        if (submitted < frame) {
            lockstep.submitLocal(frame, readPad())
            sendInputs()
            submitted = frame; lastSend = now
        }
        val inputs = lockstep.inputsFor(frame)
        if (inputs == null) {
            if (now - lastSend >= RESEND_MS) { sendInputs(); lastSend = now }
            if (iPaused || pausers.isNotEmpty()) return null
            if (waitingSince == NEVER) waitingSince = now
            val gone = if (isHost) emptySet<Int>() else inGame.filter { it != me && !connected(it) }.toSet()
            if (gone.isNotEmpty()) change(NetState.Reconnecting(gone))
            else if (now - waitingSince > WAITING_MS) change(NetState.Waiting(inGame.filter { it != me && lockstep.received(it) <= frame }.toSet()))
            return null
        }
        if (waitingSince != NEVER) {
            if (now - waitingSince >= STALL_MS) stalled(now)
            waitingSince = NEVER
            refreshState()
        } else if (state != NetState.Playing) refreshState()
        return inputs
    }

    /** Chamar após cada quadro, na thread do núcleo, com o total de quadros executados. */
    fun onFrame(frame: Int) {
        if (!playing || frame % HASH_EVERY != 0) return
        val hash = core.hash()
        myHashes[frame] = hash
        if (isHost) broadcastInGame(Msg.Hash(epoch, frame, hash)) else send(HOST, Msg.Hash(epoch, frame, hash))
        compare(frame)
        myHashes.keys.removeAll { it < frame - HASH_KEEP }
        peers.values.forEach { p -> p.hashes.keys.removeAll { it < frame - HASH_KEEP } }
    }

    // ---------- conexões ----------

    private fun linkChanged(slot: Int, s: LinkState) {
        if (finished) return
        if (isHost) hostLink(slot, s) else guestLink(slot, s)
    }

    private fun guestLink(slot: Int, s: LinkState) {
        if (slot != HOST) return
        val host = peer(HOST)
        when (s) {
            LinkState.Connected -> {
                host.linked = true; host.everLinked = true; host.disconnectedAt = NEVER
                stopPlaying(NetState.Syncing)
            }
            LinkState.Disconnected -> {
                host.linked = false
                if (host.everLinked && host.disconnectedAt == NEVER) {
                    host.disconnectedAt = clock()
                    stopPlaying(NetState.Reconnecting(setOf(me)))
                }
            }
            LinkState.Failed ->
                finish(if (host.everLinked) NetState.Ended("A conexão com seu amigo caiu.") else NetState.Failed("Não foi possível conectar. Tentem outra rede."))
        }
    }

    private fun hostLink(slot: Int, s: LinkState) {
        if (slot !in 1 until players) return
        val p = peer(slot)
        when (s) {
            LinkState.Connected -> {
                p.linked = true; p.everLinked = true
                gameId?.let { send(slot, Msg.Hello(versions.protocol, versions.core, it, gameName, HOST)) }
                if (!room4 && !started) change(NetState.Syncing) // sala de 2: como antes
                refreshState()
            }
            LinkState.Disconnected -> {
                if (!p.linked) return
                p.linked = false; p.probing = false
                if (p.disconnectedAt == NEVER && (p.accepted || !room4)) p.disconnectedAt = clock()
                if (!room4 && !started) change(NetState.Reconnecting(setOf(slot))) // sala de 2: como antes
                broadcastPeers()
                refreshLobby()
                refreshState()
            }
            LinkState.Failed -> {
                // Sala de 2: como antes. Sala de "até 4": o PeerHub cria outra conexão quando o convidado voltar.
                if (!room4) return finish(if (p.everLinked) NetState.Ended("A conexão com seu amigo caiu.") else NetState.Failed("Não foi possível conectar. Tentem outra rede."))
                hostLink(slot, LinkState.Disconnected)
            }
        }
    }

    /** Host: prazos de quem caiu ou não respondeu ao estado. */
    private fun deadlines(p: Peer, now: Long) {
        if (!room4) {
            if (p.disconnectedAt != NEVER && now - p.disconnectedAt >= RELEASE_MS) finish(NetState.Ended("A conexão com seu amigo caiu."))
            return
        }
        if (!p.accepted) return
        val since = when {
            p.disconnectedAt != NEVER -> p.disconnectedAt
            p.syncSentAt != NEVER && p.readyEpoch != epoch -> p.syncSentAt
            else -> return
        }
        val gone = now - since
        if (!started) {
            // Sala de espera: não há jogo a proteger.
            if (gone >= LEAVE_MS) { free(p); onEvent(NetEvent.Left(p.slot)) }
            return
        }
        if (gone >= LEAVE_MS && !p.left) {
            val wasPlaying = p.slot in inGame
            leaveGame(p)
            if (wasPlaying) onEvent(NetEvent.Absent(p.slot))
        }
        if (gone >= RELEASE_MS) {
            free(p)
            if (p.wasInGame) onEvent(NetEvent.Left(p.slot))
        }
    }

    // ---------- mensagens ----------

    private fun receive(slot: Int, data: ByteArray) {
        if (finished || data.isEmpty()) return
        if (isHost) hostReceive(slot, data) else guestReceive(slot, data)
    }

    private fun guestReceive(slot: Int, data: ByteArray) {
        if (slot != HOST) return
        if (data[0] == Lockstep.TYPE) return lockstep.onPacket(HOST, data)
        when (val m = Packets.decode(data) ?: return) {
            is Msg.Hello -> guestHello(m)
            is Msg.Reject -> finish(NetState.Failed(rejection(m.reason, mine = false)))
            is Msg.StateBegin -> begin(m)
            is Msg.StateChunk -> chunk(m)
            is Msg.Ready -> Unit
            is Msg.Start -> if (m.epoch == epoch && incoming == null) startPlaying()
            is Msg.Hash -> if (m.epoch == epoch && playing) { peer(HOST).hashes[m.frame] = m.hash; compare(m.frame) }
            is Msg.Pause -> {
                pausers.add(m.from); lockstep.schedulePause(m.frame); waitingSince = NEVER; refreshState()
            }
            is Msg.Resume -> {
                pausers.remove(m.from)
                if (pausers.isEmpty()) lockstep.clearPause()
                waitingSince = NEVER; refreshState()
            }
            is Msg.Ping -> hub.sendFast(HOST, Packets.encode(Msg.Pong(m.time)))
            is Msg.Pong -> Unit
            is Msg.Delay -> if (playing) raiseDelay(m.frames) // do host: o valor que passa a valer
            is Msg.Emoji -> if (m.from != me && Emojis.isKnown(m.text)) onEvent(NetEvent.Emoji(m.from, m.text, mine = false))
            Msg.Bye -> finish(NetState.Ended("Seu amigo saiu da partida."))
            is Msg.Leave -> guestLeave(m)
            is Msg.Peers -> guestPeers(m.mask)
        }
    }

    private fun hostReceive(slot: Int, data: ByteArray) {
        if (slot !in 1 until players) return
        val p = peer(slot)
        if (data[0] == Lockstep.TYPE) {
            if (playing && slot in inGame) { lockstep.onPacket(slot, data); relay(slot) }
            return
        }
        val m = Packets.decode(data) ?: return
        // Antes do Hello aceito, só o que faz parte da apresentação.
        if (!p.accepted && m !is Msg.Hello && m !is Msg.Reject && m !is Msg.Ping && m !is Msg.Bye) return
        when (m) {
            is Msg.Hello -> hostHello(p, m)
            is Msg.Reject -> refuse(p, m.reason, tell = false)
            is Msg.Ready -> if (m.epoch == epoch && !playing && slot in inGame) {
                p.readyEpoch = epoch; p.syncSentAt = NEVER
                allReady()
            }
            is Msg.Hash -> if (m.epoch == epoch && playing && slot in inGame) { p.hashes[m.frame] = m.hash; compare(m.frame) }
            is Msg.Pause -> if (m.from == slot && slot in inGame) {
                pausers.add(slot)
                if (playing) announcePause(slot)
                waitingSince = NEVER; refreshState()
            }
            is Msg.Resume -> if (m.from == slot) { unpause(slot); waitingSince = NEVER; refreshState() }
            is Msg.Ping -> hub.sendFast(slot, Packets.encode(Msg.Pong(m.time)))
            is Msg.Pong -> if (p.probing) (clock() - m.time).takeIf { it in 0..5000 }?.let { p.samples.add(it.toDouble()) }
            // Do convidado, é um pedido: só o host decide.
            is Msg.Delay -> if (playing && slot in inGame && m.frames in delay + 1..DelayPolicy.MAX) { raiseDelay(m.frames); broadcast(Msg.Delay(delay)) }
            is Msg.Emoji -> if (m.from == slot && Emojis.isKnown(m.text)) {
                onEvent(NetEvent.Emoji(slot, m.text, mine = false))
                broadcast(m, except = slot)
            }
            Msg.Bye -> {
                if (!room4) return finish(NetState.Ended("Seu amigo saiu da partida."))
                val was = p.accepted
                leaveGame(p)
                free(p)
                if (was) onEvent(NetEvent.Left(slot))
            }
            is Msg.StateBegin, is Msg.StateChunk, is Msg.Start, is Msg.Leave, is Msg.Peers -> Unit // só o host manda
        }
    }

    private fun guestHello(m: Msg.Hello) {
        if (m.slot != HOST) return
        if (m.protocol != versions.protocol || m.core != versions.core) return reject(Msg.REJECT_VERSION)
        val answer = { send(HOST, Msg.Hello(versions.protocol, versions.core, m.gameId, m.gameName, me)) }
        if (gameId == m.gameId) return answer()
        gameName = m.gameName
        prepareGame(m.gameId, m.gameName) { ok -> core.post { if (!finished) if (ok) answer() else reject(Msg.REJECT_GAME) } }
    }

    /**
     * Host: um convidado se apresentou. Uma vaga já conhecida (reconexão, app reaberto com o mesmo token) zera o par e
     * segue o caminho da entrada tardia, antes ou depois do Leave.
     */
    private fun hostHello(old: Peer, m: Msg.Hello) {
        if (m.slot != old.slot) return
        if (m.protocol != versions.protocol || m.core != versions.core) return refuse(old, Msg.REJECT_VERSION, tell = true)
        if (m.gameId != gameId) return refuse(old, Msg.REJECT_GAME, tell = true)
        val p = Peer(old.slot).apply {
            linked = old.linked; everLinked = old.everLinked
            accepted = true
            wasInGame = old.wasInGame; returning = old.wasInGame
            probing = true; probeStart = clock(); lastProbe = 0
        }
        peers[p.slot] = p
        if (p.slot in pausers) unpause(p.slot)
        refreshState()
    }

    private fun reject(reason: Int) { send(HOST, Msg.Reject(reason)); finish(NetState.Failed(rejection(reason, mine = true))) }

    /** Host: recusa um convidado ([tell]) ou foi recusado por ele. Na sala de "até 4", só ele sai. */
    private fun refuse(p: Peer, reason: Int, tell: Boolean) {
        if (tell) send(p.slot, Msg.Reject(reason))
        if (!room4) return finish(NetState.Failed(rejection(reason, mine = tell)))
        leaveGame(p)
        free(p)
        onEvent(NetEvent.Refused(p.slot, reason))
    }

    private fun rejection(reason: Int, mine: Boolean) = when (reason) {
        Msg.REJECT_VERSION -> "Atualizem os dois para a mesma versão."
        // Quem não tem o arquivo é sempre o convidado.
        Msg.REJECT_GAME -> if (isHost) "Seu amigo precisa do mesmo arquivo de: $gameName" else "Você precisa do mesmo arquivo de: $gameName"
        Msg.REJECT_DESYNC -> "O jogo saiu de sincronia e foi encerrado."
        else -> if (mine) "Não foi possível jogar." else "Seu amigo não pôde jogar."
    }

    private fun guestLeave(m: Msg.Leave) {
        if (m.player == me || m.player == HOST) return
        lockstep.scheduleLeave(m.player, m.frame)
        val was = m.player in inGame
        inGame = inGame - m.player
        if (pausers.remove(m.player) && pausers.isEmpty()) lockstep.clearPause()
        // O host anuncia o Leave de quem saiu antes de tirá-lo dos conectados; quem já tinha caído não estava mais lá.
        if (was) onEvent(if (connected(m.player)) NetEvent.Left(m.player) else NetEvent.Absent(m.player))
        refreshState()
    }

    private fun guestPeers(mask: Int) {
        if (peersKnown) for (p in 1 until Lockstep.PLAYERS) {
            val bit = 1 shl p
            if (p == me || (peersMask and bit) != 0 || (mask and bit) == 0) continue
            onEvent(if ((seenMask and bit) != 0) NetEvent.Returned(p) else NetEvent.Joined(p))
        }
        peersKnown = true
        peersMask = mask
        seenMask = seenMask or mask
        if (room4 && !started) change(NetState.Lobby(playersOf(mask)))
        refreshState()
    }

    // ---------- rede e estado (host) ----------

    private fun probe(p: Peer, now: Long) {
        if (now - p.lastProbe >= 50) { p.lastProbe = now; hub.sendFast(p.slot, Packets.encode(Msg.Ping(now))) }
        val elapsed = now - p.probeStart
        if (elapsed < 1000 || (p.samples.size < 5 && elapsed < 3000)) return
        p.probing = false
        p.measured = true
        val sorted = p.samples.sorted()
        p.rtt = if (sorted.size < 5) null else sorted[sorted.size / 2].let { median -> Rtt(median, sorted[sorted.size * 9 / 10] - median) }
        broadcastPeers()
        if (!started) {
            if (!room4) { started = true; return sendState(measuredDelay(delay)) }
            onEvent(NetEvent.Joined(p.slot))
            return refreshLobby()
        }
        onEvent(if (p.returning) NetEvent.Returned(p.slot) else NetEvent.Joined(p.slot))
        // Entrada tardia ou volta: estado para todos, com D pelo pior par e nunca abaixo do atual.
        sendState(measuredDelay(delay))
    }

    /** D pelo pior par entre os convidados que vão jogar, nunca abaixo de [floor]. */
    private fun measuredDelay(floor: Int): Int {
        val joining = peers.values.filter { it.accepted && it.measured && !it.left }
        val rtts = joining.mapNotNull { it.rtt }
        var d = if (rtts.isEmpty()) FALLBACK_DELAY else DelayPolicy.initial(rtts, fps)
        if (rtts.size < joining.size) d = maxOf(d, FALLBACK_DELAY)
        return maxOf(d, floor)
    }

    /** Host: manda o estado a todos os que vão jogar, numa época nova. Quem caiu e ainda não saiu continua ativo. */
    private fun sendState(newDelay: Int) {
        stopPlaying(NetState.Syncing)
        epoch = (epoch + 1) and 0xFF
        delay = newDelay
        val now = clock()
        val joining = peers.values.filter { it.accepted && it.measured && !it.left }
        inGame = setOf(HOST) + joining.map { it.slot }
        val state = core.save()
        val chunks = deflate(state).asList().chunked(CHUNK)
        val begin = Packets.encode(Msg.StateBegin(epoch, core.frame, delay, state.size, chunks.size, maskOf(inGame)))
        val parts = chunks.mapIndexed { i, c -> Packets.encode(Msg.StateChunk(epoch, i, c.toByteArray())) }
        for (p in joining) {
            p.wasInGame = true; p.readyEpoch = -1; p.hashes.clear()
            if (!p.linked) continue // recebe quando voltar
            p.syncSentAt = now
            hub.sendReliable(p.slot, begin)
            parts.forEach { hub.sendReliable(p.slot, it) }
        }
        // O host também carrega: todos partem exatamente dos mesmos bytes.
        core.load(state)
        lockstep.resetTo(core.frame, delay, epoch, inGame)
        allReady()
        refreshState()
    }

    /** Host: começa quando todos os jogadores da época mandaram Ready. */
    private fun allReady() {
        if (!isHost || finished || playing || !started) return
        if (inGame.any { it != HOST && peers[it]?.readyEpoch != epoch }) return
        broadcastInGame(Msg.Start(epoch))
        startPlaying()
    }

    /** Host: o controle de [p] passa a valer 0 a partir de um quadro que ninguém rodou ainda, igual em todos. */
    private fun leaveGame(p: Peer) {
        p.left = true
        val s = p.slot
        if (s !in inGame) return
        inGame = inGame - s
        val at = lockstep.received(s) // ninguém tem o comando dele para esse quadro, então ninguém o rodou
        lockstep.scheduleLeave(s, at)
        broadcast(Msg.Leave(s, at), except = s) // antes do Peers: os convidados distinguem saída de queda
        if (s in pausers) unpause(s)
        allReady()
        refreshState()
    }

    /** Host: libera a vaga no servidor e esquece o par. */
    private fun free(p: Peer) {
        release(p.slot)
        peers[p.slot] = Peer(p.slot).also { it.linked = p.linked; it.everLinked = p.everLinked }
        broadcastPeers()
        refreshLobby()
    }

    private fun relay(from: Int) {
        if (!room4) return
        for (j in inGame) if (j != HOST && j != from && peers[j]?.linked == true) hub.sendFast(j, lockstep.packetFor(j))
    }

    private fun sendInputs() {
        if (!isHost) return hub.sendFast(HOST, lockstep.packetFor(HOST))
        for (j in inGame) if (j != HOST && peers[j]?.linked == true) hub.sendFast(j, lockstep.packetFor(j))
    }

    // ---------- estado (convidado) ----------

    private fun begin(m: Msg.StateBegin) {
        if (m.size !in 1..MAX_STATE || m.chunks !in 1..MAX_STATE / CHUNK + 1 || m.delay !in 1..DelayPolicy.MAX || m.frame < 0) return
        if ((m.active and (1 shl me)) == 0 || (m.active and 1) == 0) return
        stopPlaying(NetState.Syncing)
        started = true
        pausers.clear()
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
        inGame = playersOf(head.active)
        lockstep.resetTo(head.frame, head.delay, head.epoch, inGame)
        send(HOST, Msg.Ready(epoch))
    }

    // ---------- partida ----------

    private fun startPlaying() {
        if (playing) return
        playing = true
        submitted = core.frame - 1; waitingSince = NEVER; stalls.clear()
        myHashes.clear(); peers.values.forEach { it.hashes.clear() }
        if (isHost) pausers.toList().forEach(::announcePause)
        else if (iPaused) send(HOST, Msg.Pause(me, 0))
        refreshState()
    }

    private fun stopPlaying(next: NetState) {
        playing = false; incoming = null
        change(next)
    }

    /** Host: escolhe o quadro da pausa de [from] e anuncia a todos. */
    private fun announcePause(from: Int) {
        val at = core.frame + delay
        lockstep.schedulePause(at)
        broadcast(Msg.Pause(from, at))
    }

    /** Host: tira [from] da lista; o jogo só volta quando ninguém estiver pausado. */
    private fun unpause(from: Int) {
        if (!pausers.remove(from)) return
        broadcast(Msg.Resume(from))
        if (pausers.isEmpty()) lockstep.clearPause()
    }

    private fun compare(frame: Int) {
        val mine = myHashes[frame] ?: return
        for (p in peers.values) {
            if (isHost && p.slot !in inGame) continue
            val theirs = p.hashes.remove(frame) ?: continue
            if (theirs != mine) return diverged()
        }
    }

    /** Qualquer diferença: o host reenvia a todos, não só a quem divergiu. */
    private fun diverged() {
        if (!isHost) return stopPlaying(NetState.Syncing) // o host percebe o mesmo e reenvia
        val now = clock()
        desyncs.addLast(now)
        while (now - desyncs.first() > DESYNC_WINDOW_MS) desyncs.removeFirst()
        if (desyncs.size < MAX_DESYNCS) return sendState(delay)
        broadcast(Msg.Reject(Msg.REJECT_DESYNC))
        finish(NetState.Failed(rejection(Msg.REJECT_DESYNC, mine = true)))
    }

    private fun stalled(now: Long) {
        stalls.addLast(now)
        while (now - stalls.first() > STALL_WINDOW_MS) stalls.removeFirst()
        if (stalls.size < MAX_STALLS || delay >= DelayPolicy.MAX) return
        if (isHost) { raiseDelay(delay + 1); broadcast(Msg.Delay(delay)) }
        else { stalls.clear(); send(HOST, Msg.Delay(delay + 1)) } // pedido; só vale quando o host anunciar
    }

    private fun raiseDelay(frames: Int) {
        if (frames !in delay + 1..DelayPolicy.MAX) return
        delay = frames
        stalls.clear()
        lockstep.scheduleDelay(frames, core.frame)
    }

    /** Host: jogadores do lockstep atual sem conexão. */
    private fun dropped(): Set<Int> =
        if (!isHost) emptySet() else inGame.filter { it != HOST && peers[it]?.linked != true }.toSet()

    /** Host: jogadores do lockstep atual que caíram ou voltaram e ainda não receberam o estado; ninguém anda. */
    private fun halted(): Set<Int> =
        if (!isHost) emptySet() else inGame.filter { it != HOST && peers[it]?.inSync != true }.toSet()

    private fun connected(player: Int) = (peersMask and (1 shl player)) != 0

    private fun refreshState() {
        if (finished) return
        if (!playing) {
            if (isHost && started) dropped().let { d -> change(if (d.isEmpty()) NetState.Syncing else NetState.Reconnecting(d)) }
            return
        }
        val pausedBy = if (iPaused) pausers + me else pausers.toSet()
        val gone = dropped()
        change(when {
            pausedBy.isNotEmpty() -> NetState.Paused(iPaused, pausedBy)
            gone.isNotEmpty() -> NetState.Reconnecting(gone)
            halted().isNotEmpty() -> NetState.Syncing // alguém voltou e o estado vai ser reenviado
            else -> NetState.Playing
        })
    }

    private fun refreshLobby() { if (isHost && room4 && !started && !finished) change(NetState.Lobby(playersOf(connectedMask()))) }

    /** Host: quem está conectado e com a rede medida. */
    private fun connectedMask() = peers.values.filter { it.inSync }.fold(1 shl HOST) { m, p -> m or (1 shl p.slot) }

    private fun broadcastPeers() { if (isHost && room4) broadcast(Msg.Peers(connectedMask())) }

    private fun finish(end: NetState) {
        playing = false
        peers.values.forEach { it.probing = false }
        change(end)
    }

    private fun change(next: NetState) { if (state != next) { state = next; onState(next) } }

    private fun peer(slot: Int) = peers.getOrPut(slot) { Peer(slot) }

    private fun send(slot: Int, m: Msg) = hub.sendReliable(slot, Packets.encode(m))

    /** Host: para todos os convidados conectados com o Hello aceito, menos [except]. */
    private fun broadcast(m: Msg, except: Int = -1) {
        val bytes = Packets.encode(m)
        for (p in peers.values) if (p.linked && p.accepted && p.slot != except) hub.sendReliable(p.slot, bytes)
    }

    /** Host: só para os jogadores da época atual. */
    private fun broadcastInGame(m: Msg) {
        val bytes = Packets.encode(m)
        for (s in inGame) if (s != HOST && peers[s]?.linked == true) hub.sendReliable(s, bytes)
    }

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
        const val HOST = 0
        const val ALL = (1 shl Lockstep.PLAYERS) - 1
        const val LEAVE_MS = 10_000L     // queda: os outros esperam até aqui; depois, Leave
        const val RELEASE_MS = 60_000L   // queda: vaga liberada (sala de 2 e convidado: encerra)
        const val RESEND_MS = 8L
        const val WAITING_MS = 500L
        const val EMOJI_MS = 600L        // segurar o dedo no botão não vira enxurrada
        const val STALL_MS = 8L          // espera que já se percebe como engasgo
        const val STALL_WINDOW_MS = 5_000L
        const val MAX_STALLS = 12
        const val HASH_EVERY = 300
        const val HASH_KEEP = HASH_EVERY * 4
        const val DESYNC_WINDOW_MS = 300_000L
        const val MAX_DESYNCS = 3
        const val FALLBACK_DELAY = 6
        const val CHUNK = 16 * 1024
        const val MAX_STATE = 4 * 1024 * 1024

        fun playersOf(mask: Int) = (0 until Lockstep.PLAYERS).filter { (mask and (1 shl it)) != 0 }.toSet()
        fun maskOf(players: Set<Int>) = players.fold(0) { m, p -> m or (1 shl p) }
    }
}
