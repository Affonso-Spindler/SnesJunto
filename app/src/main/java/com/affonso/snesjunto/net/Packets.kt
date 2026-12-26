package com.affonso.snesjunto.net

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Mensagens de controle da partida. Os comandos de jogo usam o formato próprio de [Lockstep]
 * (primeiro byte [Lockstep.TYPE]); os tipos daqui começam em 10 para não colidir.
 *
 * Controles são numerados de 0 a 3 (0 = host). A vaga de um convidado é o número do seu controle.
 * Máscaras de controles usam um bit por controle (bit 0 = host).
 */
sealed interface Msg {
    /** [slot]: vaga de quem manda (host = 0). A capacidade da sala vem do `join`, não daqui. */
    data class Hello(val protocol: Int, val core: String, val gameId: String, val gameName: String, val slot: Int) : Msg
    data class Reject(val reason: Int) : Msg
    /** [active]: máscara dos controles ativos a partir deste estado. */
    data class StateBegin(val epoch: Int, val frame: Int, val delay: Int, val size: Int, val chunks: Int, val active: Int) : Msg
    class StateChunk(val epoch: Int, val index: Int, val data: ByteArray) : Msg
    data class Ready(val epoch: Int) : Msg
    data class Start(val epoch: Int) : Msg
    data class Hash(val epoch: Int, val frame: Int, val hash: Long) : Msg
    /** O host repassa a todos. Vindo de um convidado, [frame] é ignorado: o host escolhe o quadro. */
    data class Pause(val from: Int, val frame: Int) : Msg
    /** O host repassa a todos. */
    data class Resume(val from: Int) : Msg
    data class Ping(val time: Long) : Msg
    data class Pong(val time: Long) : Msg
    data object Bye : Msg
    /** Do convidado para o host, é um pedido. Do host para os convidados, é o valor que passa a valer. */
    data class Delay(val frames: Int) : Msg
    /** O host repassa a todos. */
    data class Emoji(val from: Int, val text: String) : Msg
    /** O host anuncia: a partir de [frame], o controle [player] vale 0 e não é esperado. */
    data class Leave(val player: Int, val frame: Int) : Msg
    /** O host anuncia quem está conectado ([mask]), para a tela. */
    data class Peers(val mask: Int) : Msg

    companion object { const val REJECT_VERSION = 1; const val REJECT_GAME = 2; const val REJECT_DESYNC = 3 }
}

object Packets {
    private const val PLAYERS = 4

    fun encode(m: Msg): ByteArray = ByteArrayOutputStream().also { bytes ->
        with(DataOutputStream(bytes)) {
            when (m) {
                is Msg.Hello -> { writeByte(10); writeInt(m.protocol); writeUTF(m.core); writeUTF(m.gameId); writeUTF(m.gameName); writeByte(m.slot) }
                is Msg.Reject -> { writeByte(11); writeInt(m.reason) }
                is Msg.StateBegin -> { writeByte(12); writeInt(m.epoch); writeInt(m.frame); writeInt(m.delay); writeInt(m.size); writeInt(m.chunks); writeByte(m.active) }
                is Msg.StateChunk -> { writeByte(13); writeInt(m.epoch); writeInt(m.index); writeInt(m.data.size); write(m.data) }
                is Msg.Ready -> { writeByte(14); writeInt(m.epoch) }
                is Msg.Start -> { writeByte(15); writeInt(m.epoch) }
                is Msg.Hash -> { writeByte(16); writeInt(m.epoch); writeInt(m.frame); writeLong(m.hash) }
                is Msg.Pause -> { writeByte(17); writeByte(m.from); writeInt(m.frame) }
                is Msg.Resume -> { writeByte(18); writeByte(m.from) }
                is Msg.Ping -> { writeByte(19); writeLong(m.time) }
                is Msg.Pong -> { writeByte(20); writeLong(m.time) }
                Msg.Bye -> writeByte(21)
                is Msg.Delay -> { writeByte(22); writeInt(m.frames) }
                is Msg.Emoji -> { writeByte(23); writeByte(m.from); writeUTF(m.text) }
                is Msg.Leave -> { writeByte(24); writeByte(m.player); writeInt(m.frame) }
                is Msg.Peers -> { writeByte(25); writeByte(m.mask) }
            }
        }
    }.toByteArray()

    /** Devolve null para lixo: tipo desconhecido, bytes faltando ou sobrando, controle ou máscara fora da faixa. */
    fun decode(data: ByteArray): Msg? = try {
        with(DataInputStream(data.inputStream())) {
            fun player() = readUnsignedByte().takeIf { it < PLAYERS }
            fun mask() = readUnsignedByte().takeIf { it < 1 shl PLAYERS }
            val m: Msg? = when (readByte().toInt()) {
                10 -> {
                    val protocol = readInt(); val core = readUTF(); val gameId = readUTF(); val gameName = readUTF()
                    player()?.let { Msg.Hello(protocol, core, gameId, gameName, it) }
                }
                11 -> Msg.Reject(readInt())
                12 -> {
                    val epoch = readInt(); val frame = readInt(); val delay = readInt(); val size = readInt(); val chunks = readInt()
                    mask()?.let { Msg.StateBegin(epoch, frame, delay, size, chunks, it) }
                }
                13 -> {
                    val epoch = readInt(); val index = readInt(); val size = readInt()
                    if (size != available()) null else Msg.StateChunk(epoch, index, ByteArray(size).also { readFully(it) })
                }
                14 -> Msg.Ready(readInt())
                15 -> Msg.Start(readInt())
                16 -> Msg.Hash(readInt(), readInt(), readLong())
                17 -> { val from = player(); val frame = readInt(); from?.let { Msg.Pause(it, frame) } }
                18 -> player()?.let { Msg.Resume(it) }
                19 -> Msg.Ping(readLong())
                20 -> Msg.Pong(readLong())
                21 -> Msg.Bye
                22 -> Msg.Delay(readInt())
                23 -> { val from = player(); val text = readUTF(); from?.let { Msg.Emoji(it, text) } }
                24 -> { val player = player(); val frame = readInt(); player?.let { Msg.Leave(it, frame) } }
                25 -> mask()?.let { Msg.Peers(it) }
                else -> null
            }
            m.takeIf { available() == 0 }
        }
    } catch (_: IOException) {
        null
    }
}
