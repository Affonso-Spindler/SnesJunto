package com.affonso.snesjunto.net

enum class LinkState { Connected, Disconnected, Failed }

/** Conexão com um par. [sendFast] pode perder ou reordenar; [sendReliable], não. */
interface Link {
    var onMessage: (ByteArray) -> Unit
    var onState: (LinkState) -> Unit
    fun sendFast(b: ByteArray)
    fun sendReliable(b: ByteArray)
}

/**
 * Conexões da partida, uma por par. Host: uma por convidado (vagas 1 a 3). Convidado: uma única, com o host (vaga 0).
 * Os envios seguem as regras de [Link]; para uma vaga sem conexão, não fazem nada.
 */
interface Hub {
    var onMessage: (slot: Int, ByteArray) -> Unit
    var onState: (slot: Int, LinkState) -> Unit
    fun sendFast(slot: Int, b: ByteArray)
    fun sendReliable(slot: Int, b: ByteArray)
    /** Começa a ouvir a sinalização. Chamar depois de definir os callbacks. */
    fun start() {}
    fun close()
}

/** O que a partida precisa do emulador. [post] executa na thread do núcleo. */
interface CorePort {
    var frame: Int
    fun save(): ByteArray
    fun load(state: ByteArray): Boolean
    fun hash(): Long
    fun post(block: () -> Unit)
}

data class Versions(val protocol: Int, val core: String)

/** Controles (jogadores) são numerados de 0 a 3: 0 = host; o convidado da vaga N é o controle N. */
sealed interface NetState {
    data object Connecting : NetState
    /** Sala de "até 4" antes do início. [players]: quem está conectado e com a rede medida (inclui o host). */
    data class Lobby(val players: Set<Int>) : NetState
    data object Syncing : NetState
    data object Playing : NetState
    /** Faltam os comandos de [players] há mais de meio segundo. */
    data class Waiting(val players: Set<Int>) : NetState
    /** [players]: quem pausou (inclui eu, se [byMe]). */
    data class Paused(val byMe: Boolean, val players: Set<Int>) : NetState
    /** [players]: quem caiu e está sendo esperado. No convidado, a própria conexão caída aparece como o próprio controle. */
    data class Reconnecting(val players: Set<Int>) : NetState
    /** Não dá para jogar; exige outra ação do usuário. */
    data class Failed(val message: String) : NetState
    /** A partida acabou; o host ainda pode continuar sozinho. */
    data class Ended(val message: String) : NetState
}

/** Avisos da partida para a tela. [player] segue a numeração de [NetState] (0 = host). */
sealed interface NetEvent {
    /** [from] mandou um emoji; [mine] diz se fui eu. */
    data class Emoji(val from: Int, val text: String, val mine: Boolean) : NetEvent
    /** Um convidado novo entrou (na sala de espera ou com o jogo em andamento). */
    data class Joined(val player: Int) : NetEvent
    /** Quem tinha caído ou fechado o app voltou para o mesmo controle. */
    data class Returned(val player: Int) : NetEvent
    /** Não voltou em 10 s: o jogo segue com o controle dele em 0, e a vaga continua reservada até 60 s. */
    data class Absent(val player: Int) : NetEvent
    /** Saiu (`Bye`) ou teve a vaga liberada. */
    data class Left(val player: Int) : NetEvent
    /** Só host: o convidado foi recusado ([Msg.REJECT_VERSION] ou [Msg.REJECT_GAME]) e a vaga, liberada. */
    data class Refused(val player: Int, val reason: Int) : NetEvent
}
