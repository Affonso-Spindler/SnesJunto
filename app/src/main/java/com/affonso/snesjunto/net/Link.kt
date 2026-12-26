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

sealed interface NetState {
    data object Connecting : NetState
    data object Syncing : NetState
    data object Playing : NetState
    data object Waiting : NetState
    data class Paused(val byMe: Boolean) : NetState
    data object Reconnecting : NetState
    /** Não dá para jogar; exige outra ação do usuário. */
    data class Failed(val message: String) : NetState
    /** A partida acabou; o host ainda pode continuar sozinho. */
    data class Ended(val message: String) : NetState
}
