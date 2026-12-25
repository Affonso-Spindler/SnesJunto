package com.affonso.snesjunto.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PacketsTest {
    @Test fun idaEVolta() {
        for (m in listOf(
            Msg.Hello(1, "1.63 af870e0", "abc", "Bomberman é ótimo"), Msg.Reject(Msg.REJECT_GAME), Msg.Delay(5),
            Msg.StateBegin(2, 300, 4, 1000, 3), Msg.Ready(2), Msg.Start(2), Msg.Hash(1, 600, -5L),
            Msg.Pause(90), Msg.Resume, Msg.Ping(123L), Msg.Pong(123L), Msg.Bye, Msg.Emoji("😜"),
        )) assertEquals(m, Packets.decode(Packets.encode(m)))
        val c = Packets.decode(Packets.encode(Msg.StateChunk(1, 2, byteArrayOf(1, 2, 3)))) as Msg.StateChunk
        assertEquals(1 to 2, c.epoch to c.index)
        assertArrayEquals(byteArrayOf(1, 2, 3), c.data)
    }

    @Test fun lixoDevolveNull() {
        assertNull(Packets.decode(ByteArray(0)))
        assertNull(Packets.decode(byteArrayOf(99, 1, 2)))
        val bom = Packets.encode(Msg.Hello(1, "a", "b", "c"))
        for (n in 1 until bom.size) assertNull(Packets.decode(bom.copyOf(n)))
    }
}
