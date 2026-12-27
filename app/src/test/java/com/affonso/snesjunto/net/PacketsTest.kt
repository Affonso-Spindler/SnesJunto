package com.affonso.snesjunto.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PacketsTest {
    private val todas = listOf(
        Msg.Hello(2, "1.63 af870e0", "abc", "Bomberman é ótimo", 3), Msg.Hello(2, "a", "b", "c", 0),
        Msg.Reject(Msg.REJECT_GAME), Msg.Delay(5),
        Msg.StateBegin(2, 300, 4, 1000, 3, 0b1011), Msg.StateBegin(1, 0, 2, 1, 1, 0b0011),
        Msg.Ready(2), Msg.Start(2), Msg.Hash(1, 600, -5L),
        Msg.Pause(2, 90), Msg.Resume(3), Msg.Ping(123L), Msg.Pong(123L), Msg.Bye, Msg.Emoji(1, "😜"),
        Msg.Leave(3, 1200), Msg.Peers(0b1101), Msg.Peers(0),
    )

    @Test fun idaEVolta() {
        for (m in todas) assertEquals(m, Packets.decode(Packets.encode(m)))
        val c = Packets.decode(Packets.encode(Msg.StateChunk(1, 2, byteArrayOf(1, 2, 3)))) as Msg.StateChunk
        assertEquals(1 to 2, c.epoch to c.index)
        assertArrayEquals(byteArrayOf(1, 2, 3), c.data)
    }

    @Test fun naoColideComOPacoteDoLockstep() {
        for (m in todas) assertNotEquals(m.toString(), Lockstep.TYPE, Packets.encode(m)[0])
    }

    @Test fun lixoDevolveNull() {
        assertNull(Packets.decode(ByteArray(0)))
        assertNull(Packets.decode(byteArrayOf(99, 1, 2)))
        for (bom in todas.map { Packets.encode(it) })
            for (n in 1 until bom.size) assertNull(Packets.decode(bom.copyOf(n)))
    }

    @Test fun rejeitaBytesSobrando() {
        for (m in todas) assertNull(m.toString(), Packets.decode(Packets.encode(m) + byteArrayOf(0)))
        assertNull(Packets.decode(Packets.encode(Msg.StateChunk(1, 0, byteArrayOf(1))) + byteArrayOf(0)))
    }

    @Test fun rejeitaControleOuMascaraForaDaFaixa() {
        assertNull(Packets.decode(Packets.encode(Msg.Hello(2, "a", "b", "c", 4))))
        assertNull(Packets.decode(Packets.encode(Msg.StateBegin(1, 0, 2, 1, 1, 0b10000))))
        assertNull(Packets.decode(Packets.encode(Msg.Pause(4, 90))))
        assertNull(Packets.decode(Packets.encode(Msg.Resume(-1))))
        assertNull(Packets.decode(Packets.encode(Msg.Emoji(7, "😜"))))
        assertNull(Packets.decode(Packets.encode(Msg.Leave(4, 10))))
        assertNull(Packets.decode(Packets.encode(Msg.Peers(16))))
    }
}
