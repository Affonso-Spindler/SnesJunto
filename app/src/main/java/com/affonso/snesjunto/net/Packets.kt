package com.affonso.snesjunto.net

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** Mensagens de controle da partida. Os comandos de jogo usam o formato próprio de [Lockstep]. */
sealed interface Msg {
    data class Hello(val protocol: Int, val core: String, val gameId: String, val gameName: String) : Msg
    data class Reject(val reason: Int) : Msg
    data class StateBegin(val epoch: Int, val frame: Int, val delay: Int, val size: Int, val chunks: Int) : Msg
    class StateChunk(val epoch: Int, val index: Int, val data: ByteArray) : Msg
    data class Ready(val epoch: Int) : Msg
    data class Start(val epoch: Int) : Msg
    data class Hash(val epoch: Int, val frame: Int, val hash: Long) : Msg
    data class Pause(val frame: Int) : Msg
    data object Resume : Msg
    data class Ping(val time: Long) : Msg
    data class Pong(val time: Long) : Msg
    data object Bye : Msg
    data class Delay(val frames: Int) : Msg
    /** Versões até a 1.1 não conhecem e ignoram. */
    data class Emoji(val text: String) : Msg

    companion object { const val REJECT_VERSION = 1; const val REJECT_GAME = 2; const val REJECT_DESYNC = 3 }
}

object Packets {
    fun encode(m: Msg): ByteArray = ByteArrayOutputStream().also { bytes ->
        with(DataOutputStream(bytes)) {
            when (m) {
                is Msg.Hello -> { writeByte(10); writeInt(m.protocol); writeUTF(m.core); writeUTF(m.gameId); writeUTF(m.gameName) }
                is Msg.Reject -> { writeByte(11); writeInt(m.reason) }
                is Msg.StateBegin -> { writeByte(12); writeInt(m.epoch); writeInt(m.frame); writeInt(m.delay); writeInt(m.size); writeInt(m.chunks) }
                is Msg.StateChunk -> { writeByte(13); writeInt(m.epoch); writeInt(m.index); writeInt(m.data.size); write(m.data) }
                is Msg.Ready -> { writeByte(14); writeInt(m.epoch) }
                is Msg.Start -> { writeByte(15); writeInt(m.epoch) }
                is Msg.Hash -> { writeByte(16); writeInt(m.epoch); writeInt(m.frame); writeLong(m.hash) }
                is Msg.Pause -> { writeByte(17); writeInt(m.frame) }
                Msg.Resume -> writeByte(18)
                is Msg.Ping -> { writeByte(19); writeLong(m.time) }
                is Msg.Pong -> { writeByte(20); writeLong(m.time) }
                Msg.Bye -> writeByte(21)
                is Msg.Delay -> { writeByte(22); writeInt(m.frames) }
                is Msg.Emoji -> { writeByte(23); writeUTF(m.text) }
            }
        }
    }.toByteArray()

    fun decode(data: ByteArray): Msg? = try {
        with(DataInputStream(data.inputStream())) {
            val m: Msg? = when (readByte().toInt()) {
                10 -> Msg.Hello(readInt(), readUTF(), readUTF(), readUTF())
                11 -> Msg.Reject(readInt())
                12 -> Msg.StateBegin(readInt(), readInt(), readInt(), readInt(), readInt())
                13 -> {
                    val epoch = readInt(); val index = readInt(); val size = readInt()
                    if (size != available()) null else Msg.StateChunk(epoch, index, ByteArray(size).also { readFully(it) })
                }
                14 -> Msg.Ready(readInt())
                15 -> Msg.Start(readInt())
                16 -> Msg.Hash(readInt(), readInt(), readLong())
                17 -> Msg.Pause(readInt())
                18 -> Msg.Resume
                19 -> Msg.Ping(readLong())
                20 -> Msg.Pong(readLong())
                21 -> Msg.Bye
                22 -> Msg.Delay(readInt())
                23 -> Msg.Emoji(readUTF())
                else -> null
            }
            m.takeIf { available() == 0 }
        }
    } catch (_: IOException) {
        null
    }
}
