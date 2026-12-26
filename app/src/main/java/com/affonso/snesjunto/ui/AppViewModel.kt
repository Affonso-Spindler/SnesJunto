package com.affonso.snesjunto.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.affonso.snesjunto.BuildConfig
import com.affonso.snesjunto.core.GameSession
import com.affonso.snesjunto.core.SaveStore
import com.affonso.snesjunto.core.SnesCore
import com.affonso.snesjunto.input.Gamepads
import com.affonso.snesjunto.input.LongPress
import com.affonso.snesjunto.input.Shortcut
import com.affonso.snesjunto.input.TriggerEvent
import com.affonso.snesjunto.library.Game
import com.affonso.snesjunto.library.GameLibrary
import com.affonso.snesjunto.net.Emojis
import com.affonso.snesjunto.net.GuestHub
import com.affonso.snesjunto.net.Hub
import com.affonso.snesjunto.net.InviteException
import com.affonso.snesjunto.net.Msg
import com.affonso.snesjunto.net.NetEvent
import com.affonso.snesjunto.net.NetSession
import com.affonso.snesjunto.net.NetState
import com.affonso.snesjunto.net.PeerHub
import com.affonso.snesjunto.net.SavedTickets
import com.affonso.snesjunto.net.SignalingClient
import com.affonso.snesjunto.net.Ticket
import com.affonso.snesjunto.net.Versions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Mudar quando o formato das mensagens da partida mudar. */
private const val PROTOCOL = 2

sealed interface Screen {
    data object Library : Screen
    data object Settings : Screen
    data object Licenses : Screen
    data object Playing : Screen
    /** Host: mostra o código e espera o amigo. */
    data class Invite(val code: String, val gameName: String) : Screen
    /** Convidado: digita o código; [connecting] enquanto entra. */
    data class Join(val connecting: Boolean) : Screen
}

/** Fim da partida online; o host pode seguir sozinho. */
data class EndNotice(val text: String, val canContinue: Boolean)

class AppViewModel(private val app: Application) : AndroidViewModel(app) {
    private val library = GameLibrary(app)
    private val store = SaveStore(File(app.filesDir, "saves"))
    /** Ticket do convidado, para voltar à mesma vaga ao entrar de novo com o mesmo código. */
    private val saved = SavedTickets.of(app)
    private val signaling = BuildConfig.SERVER_URL.takeIf { it.isNotEmpty() }?.let { SignalingClient(it, saved) }
    val gamepads = Gamepads(app)

    var screen by mutableStateOf<Screen>(Screen.Library); private set
    /** `null` enquanto não há pasta utilizável. */
    var games by mutableStateOf<List<Game>?>(null); private set
    var loading by mutableStateOf(true); private set
    var message by mutableStateOf<String?>(null)
    var menuOpen by mutableStateOf(false); private set
    /** Aviso curto sobre o jogo, sem interromper. */
    var notice by mutableStateOf<String?>(null); private set
    /** Emojis da partida online na tela agora: o meu e o do último amigo que mandou ([friendEmojiFrom], índice do controle). */
    var myEmoji by mutableStateOf<String?>(null); private set
    var friendEmoji by mutableStateOf<String?>(null); private set
    var friendEmojiFrom by mutableStateOf(0); private set
    /** Pergunta antes de carregar o save rápido. */
    var confirmLoad by mutableStateOf(false); private set
    /** Situação da partida online, ou `null` no modo solo. */
    var netState by mutableStateOf<NetState?>(null); private set
    /** Quem convidou manda nos saves da partida online. */
    var isHost by mutableStateOf(false); private set
    /** Capacidade da sala online (2 ou 4); 0 no modo solo. */
    var onlinePlayers by mutableStateOf(0); private set
    /** Meu controle na partida online, como índice: 0 = host (controle 1); convidado, a vaga (controle vaga + 1). */
    var myPlayer by mutableStateOf(0); private set
    /** Sala de espera da sala de "até 4": quem já entrou, pelo último [NetState.Lobby] (índices, inclui o host). */
    var lobbyPlayers by mutableStateOf(emptySet<Int>()); private set
    var endNotice by mutableStateOf<EndNotice?>(null); private set
    var session: GameSession? = null; private set
    /** Código de um link tocado, à espera de o app poder entrar na partida. */
    var pendingInvite by mutableStateOf<String?>(null); private set
    /** Código da partida ou do convite atual. */
    private var onlineCode: String? = null
    /** Nome do jogo da partida online, para os avisos do host. */
    private var onlineGame = ""

    private var net: NetSession? = null
    private var hub: Hub? = null
    private var onlineJobs: Job? = null
    private var scanJob: Job? = null
    private var noticeJob: Job? = null
    private var myEmojiJob: Job? = null
    private var friendEmojiJob: Job? = null
    private var lastPicked: String? = null
    private val holds = LongPress(viewModelScope, ::sendEmoji, ::onlineSave)
    private var visible = true

    init {
        gamepads.onShortcut = ::onShortcut
        gamepads.onDisconnected = { holds.clear(); if (screen == Screen.Playing && net == null) openMenu() }
        refresh()
    }

    fun refresh() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            loading = true
            games = if (library.hasFolder()) library.scan() else null
            loading = false
            enterPending()
        }
    }

    fun chooseFolder(uri: Uri) { library.setFolder(uri); refresh() }

    private fun readPad() = gamepads.mapper.sample()

    /** Abre a ROM em uma sessão nova; mostra o aviso e devolve `null` se não der. */
    private suspend fun openGame(game: Game, multitap: Boolean = false): Pair<GameSession, String>? {
        val (rom, id) = library.load(game) ?: run { message = "Este arquivo não abriu."; return null }
        val s = GameSession(store, ::readPad)
        if (withContext(Dispatchers.Default) { s.open(id, rom, multitap = multitap) }) return s to id
        s.close()
        message = "Este arquivo não abriu."
        return null
    }

    fun playAlone(game: Game) = whenIdle {
        val (opened, _) = openGame(game) ?: return@whenIdle
        session = opened
        showGame()
        if (visible) opened.resume()
    }

    /** [players]: 2 (sem multitap, como sempre) ou 4 (multitap na porta 2, ligado antes do primeiro quadro). */
    fun invite(game: Game, players: Int = 2) = whenIdle {
        require(players == 2 || players == 4)
        val server = signaling ?: run { message = OFFLINE_BUILD; return@whenIdle }
        val (opened, id) = openGame(game, multitap = players == 4) ?: return@whenIdle
        try {
            val ticket = server.create(players)
            session = opened
            onlineGame = game.name
            startOnline(server, ticket, opened, isHost = true) { it.setGame(id, game.name) }
            screen = Screen.Invite(ticket.code, game.name)
        } catch (e: InviteException) {
            session = null; onlineCode = null
            opened.close()
            message = e.message
        }
    }

    fun openJoin() {
        if (signaling == null) message = OFFLINE_BUILD
        else if (games == null) message = "Primeiro escolha a pasta dos seus jogos."
        else screen = Screen.Join(connecting = false)
    }

    /** Chamado ao tocar no link do convite. */
    fun openInvite(code: String) {
        if (code == onlineCode) return // o próprio convite, ou a partida em que já estou
        if (signaling == null) { message = OFFLINE_BUILD; return }
        message = null
        pendingInvite = code
        val finished = endNotice?.canContinue == false
        when {
            screen == Screen.Playing && !finished -> toast("Convite recebido. Saia deste jogo para entrar.")
            session != null || screen is Screen.Join -> leaveGame()
            else -> { screen = Screen.Library; enterPending() }
        }
    }

    /** Entra no convite pendente assim que o app estiver livre e com os jogos à mão. */
    private fun enterPending() {
        val code = pendingInvite ?: return
        if (loading || session != null || games == null || screen != Screen.Library) return
        pendingInvite = null
        join(code)
    }

    fun join(typed: String) = whenIdle {
        val server = signaling ?: return@whenIdle
        val code = SignalingClient.normalize(typed) ?: run { message = "Código inválido ou expirado. Peça um novo."; return@whenIdle }
        screen = Screen.Join(connecting = true)
        onlineCode = code // tocar no link de novo não entra duas vezes
        try {
            val ticket = server.join(code) // manda o token guardado deste código e guarda o ticket recebido
            if (screen !is Screen.Join) return@whenIdle // cancelou enquanto conectava
            val s = GameSession(store, ::readPad).also { session = it }
            startOnline(server, ticket, s, isHost = false) { n ->
                n.prepareGame = { id, name, done -> viewModelScope.launch { done(prepareGuest(s, n, id, name, ticket.players == 4)) } }
            }
        } catch (e: InviteException) {
            session?.close(); session = null; onlineCode = null
            if (screen is Screen.Join) { screen = Screen.Join(connecting = false); message = e.message }
        }
    }

    /** O multitap segue a capacidade da sala, igual ao host, e é ligado antes do primeiro quadro. */
    private suspend fun prepareGuest(s: GameSession, n: NetSession, id: String, name: String, multitap: Boolean): Boolean {
        val (rom, found) = library.findById(id, name)?.let { library.load(it) } ?: return false
        if (found != id || session !== s) return false
        val ok = withContext(Dispatchers.Default) { s.open(id, rom, keepSaves = false, multitap = multitap) }
        if (ok) { n.fps = s.fps(); n.setGame(id, name) }
        return ok
    }

    private suspend fun startOnline(server: SignalingClient, ticket: Ticket, s: GameSession, isHost: Boolean, setup: (NetSession) -> Unit) {
        onlineCode = ticket.code
        val ice = server.iceServers(ticket)
        if (session !== s) return // cancelou enquanto conectava
        val signals = server.open(ticket)
        val h: Hub = if (isHost) PeerHub(app, signals, ice) else GuestHub(app, signals, ice)
        val n = NetSession(
            h, s, ticket.slot, ticket.players, Versions(PROTOCOL, SnesCore.coreVersion()), if (isHost) s.fps() else 60.0,
            ::readPad, SystemClock::elapsedRealtime, release = signals::release,
        )
        setup(n)
        n.onState = { state -> viewModelScope.launch { onNetState(n, s, state, isHost) } }
        n.onEvent = { e -> viewModelScope.launch { if (net === n) onNetEvent(e) } }
        s.attach(n)
        net = n; hub = h; netState = n.state; this.isHost = isHost; onlinePlayers = ticket.players; myPlayer = ticket.slot
        lobbyPlayers = (n.state as? NetState.Lobby)?.players ?: emptySet()
        onlineJobs = viewModelScope.launch(Dispatchers.Default) {
            // Convidado: o ticket guardado continua em uso enquanto a partida dura.
            if (!isHost) launch { while (isActive) { saved.touch(ticket.code); delay(TOUCH_EVERY_MS) } }
            while (isActive) { s.post(n::tick); delay(50) }
        }
        h.start()
    }

    private fun onNetState(n: NetSession, s: GameSession, state: NetState, isHost: Boolean) {
        if (net !== n) return // aviso atrasado de uma partida já encerrada
        // Fim normal: entrar de novo é como convidado novo. Fim pela queda da minha conexão guarda o ticket para a volta.
        val dropped = !isHost && state is NetState.Ended && (netState as? NetState.Reconnecting)?.players?.contains(myPlayer) == true
        if (!isHost && state is NetState.Ended && !dropped) saved.forget()
        val code = onlineCode
        netState = state
        if (state is NetState.Lobby) lobbyPlayers = state.players
        Log.i("SnesJunto", "partida: $state, atraso ${n.delay}, quadro ${s.frame}")
        when (state) {
            NetState.Playing, is NetState.Paused -> if (screen != Screen.Playing) {
                showGame()
                s.resume()
                if (!visible) n.pause()
            }
            is NetState.Failed -> { val end = screen == Screen.Playing; stopOnline(); if (end) endNotice = EndNotice(state.message, isHost) else { closeSession(); message = state.message } }
            is NetState.Ended -> {
                val text = if (dropped && code != null) "A conexão caiu. Para voltar, entre de novo com o código ${code.chunked(3).joinToString(" ")}." else state.message
                stopOnline()
                if (screen == Screen.Playing) endNotice = EndNotice(text, isHost) else { closeSession(); message = text }
            }
            else -> Unit
        }
    }

    /** O host segue sozinho com o multitap como estava; ele só volta ao normal quando o jogo for aberto de novo. */
    private fun stopOnline() {
        onlineJobs?.cancel()
        hub?.close()
        net = null; hub = null; netState = null; onlineCode = null; onlinePlayers = 0; myPlayer = 0; lobbyPlayers = emptySet()
        menuOpen = false; confirmLoad = false
        holds.clear()
        session?.run { pause(); detach() }
    }

    /**
     * Avisos da partida. Na sala de 2, só os emojis, como antes. Entradas, voltas e saídas só aparecem com o jogo na
     * tela; na sala de espera, as vagas já mostram quem está.
     */
    private fun onNetEvent(e: NetEvent) {
        if (e is NetEvent.Emoji) return showEmoji(e.text, e.from, e.mine)
        if (onlinePlayers <= 2) return
        val playing = screen == Screen.Playing
        when (e) {
            is NetEvent.Joined -> if (playing) announce("O controle ${e.player + 1} entrou.")
            is NetEvent.Returned -> if (playing) announce("O controle ${e.player + 1} voltou.")
            is NetEvent.Absent -> announce("O controle ${e.player + 1} não voltou. O jogo segue sem ele até ele entrar de novo.")
            is NetEvent.Left -> if (playing) announce("O controle ${e.player + 1} saiu. O jogo segue sem ele.")
            is NetEvent.Refused -> announce(when (e.reason) {
                Msg.REJECT_VERSION -> "Atualizem todos para a mesma versão."
                Msg.REJECT_GAME -> "O controle ${e.player + 1} precisa do mesmo arquivo de: $onlineGame"
                else -> "O controle ${e.player + 1} não pôde jogar."
            })
            is NetEvent.Emoji -> Unit
        }
    }

    /** Host, sala de "até 4": começa a partida com quem já entrou. */
    fun startMatch() { net?.start() }

    fun continueAlone() { endNotice = null; gamepads.mapper.releaseAll(); if (visible) session?.resume() }

    private fun showGame() { gamepads.mapper.releaseAll(); menuOpen = false; screen = Screen.Playing }

    private fun whenIdle(block: suspend () -> Unit) {
        if (loading) return
        viewModelScope.launch { loading = true; try { block() } finally { loading = false }; enterPending() }
    }

    /** Se os botões do controle vão para o jogo, e não para um menu ou aviso. */
    val inGame get() = screen == Screen.Playing && !menuOpen && !confirmLoad && message == null && endNotice == null

    /** Sozinho, L2 salva e R2 carrega ao apertar. Online, um toque manda emoji e segurar salva ou carrega. */
    private fun onShortcut(event: TriggerEvent) {
        if (net != null) return if (!event.down) holds.release(event.shortcut) else if (inGame) holds.press(event.shortcut) else Unit
        if (event.down && inGame) saveOrLoad(event.shortcut)
    }

    private fun sendEmoji(shortcut: Shortcut) {
        if (!inGame) return
        val emoji = Emojis.pick(if (shortcut == Shortcut.SAVE) Emojis.FRIENDLY else Emojis.TEASE, lastPicked)
        lastPicked = emoji
        net?.sendEmoji(emoji)
    }

    private fun onlineSave(shortcut: Shortcut) {
        if (inGame) if (isHost) saveOrLoad(shortcut) else toast("Só quem convidou pode salvar e carregar.")
    }

    private fun saveOrLoad(shortcut: Shortcut) {
        when (shortcut) {
            Shortcut.SAVE -> toastSave()
            Shortcut.LOAD -> if (session?.hasQuickSave() == true) askLoad() else toast("Este jogo ainda não tem save rápido.")
        }
    }

    /** Também usado pelo menu na partida online, onde carregar muda o jogo dos dois. */
    fun askLoad() {
        menuOpen = false
        confirmLoad = true
        net?.pause() ?: session?.pause()
    }

    private fun showEmoji(emoji: String, from: Int, mine: Boolean) {
        if (mine) {
            myEmojiJob?.cancel()
            myEmojiJob = viewModelScope.launch { myEmoji = emoji; delay(EMOJI_ON_SCREEN_MS); myEmoji = null }
        } else {
            friendEmojiJob?.cancel()
            friendEmojiJob = viewModelScope.launch { friendEmoji = emoji; friendEmojiFrom = from; delay(EMOJI_ON_SCREEN_MS); friendEmoji = null }
        }
    }

    fun answerLoad(load: Boolean) {
        if (!confirmLoad) return
        confirmLoad = false
        if (load) quickLoad() else closeMenu()
    }

    fun openMenu() {
        if (endNotice != null) return
        confirmLoad = false
        menuOpen = true
        net?.pause() ?: session?.pause()
        session?.flush()
    }

    fun closeMenu() {
        gamepads.mapper.releaseAll()
        menuOpen = false
        if (visible) net?.resume() ?: session?.resume()
    }

    fun quickSave() { toastSave(); closeMenu() }
    private fun toastSave() = toast(if (session?.quickSave() == true) "Jogo salvo." else "Não foi possível salvar.")
    fun quickLoad() {
        val n = net
        if (n == null) { if (session?.quickLoad() != true) toast("Não foi possível carregar.") }
        else session?.readQuick()?.let { saved ->
            n.loadState(saved) { ok -> if (!ok) viewModelScope.launch { toast("Não foi possível carregar.") } }
        }
        closeMenu()
    }
    private fun toast(text: String, ms: Long = 1800) {
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch { notice = text; delay(ms); notice = null }
    }
    /** Aviso da partida com vários jogadores: mais tempo na tela, para dar de ler. */
    private fun announce(text: String) = toast(text, ANNOUNCE_MS)

    /** Sai do jogo, do convite ou da tela de código. */
    fun leaveGame() {
        holds.clear()
        val n = net; val h = hub
        if (n != null && !isHost) saved.forget() // saída voluntária do convidado
        net = null; hub = null; netState = null; onlineCode = null; onlinePlayers = 0; myPlayer = 0; lobbyPlayers = emptySet()
        onlineJobs?.cancel()
        endNotice = null
        n?.leave()
        // Dá tempo de o "saí" chegar ao amigo antes de derrubar a conexão.
        if (h != null) viewModelScope.launch(Dispatchers.Default + kotlinx.coroutines.NonCancellable) { delay(400); h.close() }
        closeSession()
    }

    private fun closeSession() {
        val s = session
        session = null
        gamepads.mapper.releaseAll()
        menuOpen = false
        confirmLoad = false
        screen = Screen.Library
        s?.close()
        enterPending()
    }

    fun openSettings() { screen = Screen.Settings }
    fun openLicenses() { screen = Screen.Licenses }
    fun closeSettings() { screen = Screen.Library; enterPending() }

    fun onVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) {
            gamepads.reset(); holds.clear()
            if (screen == Screen.Playing) { net?.pause() ?: session?.pause(); session?.flush() }
        } else if (screen == Screen.Playing) {
            if (inGame) net?.resume() ?: session?.resume()
        } else if (screen == Screen.Library && session == null) refresh()
    }

    override fun onCleared() { hub?.close(); session?.close(); gamepads.close() }

    private companion object {
        const val OFFLINE_BUILD = "Esta versão do app ainda não tem o modo online."
        const val EMOJI_ON_SCREEN_MS = 2500L
        const val ANNOUNCE_MS = 4000L
        const val TOUCH_EVERY_MS = 60_000L
    }
}
