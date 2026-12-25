package com.affonso.snesjunto.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** WebRTC real entre duas pontas no mesmo aparelho, com a sinalização em memória. */
@RunWith(AndroidJUnit4::class)
class PeerLinkTest {
    private class Sinal : Signal {
        var outro: Sinal? = null
        override var onText: (String) -> Unit = {}
        override fun send(text: String) { outro?.onText?.invoke(text) }
        override fun close() { outro?.onText?.invoke("""{"type":"peer","online":false}""") }
    }
    private class Ponta(isHost: Boolean, val sinal: Sinal) {
        val estados = LinkedBlockingQueue<LinkState>(); val msgs = LinkedBlockingQueue<ByteArray>()
        val link = PeerLink(InstrumentationRegistry.getInstrumentation().targetContext, sinal, emptyList(), isHost).also {
            it.onState = estados::add; it.onMessage = msgs::add; it.start()
        }
        fun estado() = estados.poll(20, TimeUnit.SECONDS)
        fun msg() = msgs.poll(5, TimeUnit.SECONDS)
    }
    private val abertas = ArrayList<Ponta>()
    private fun ponta(isHost: Boolean, s: Sinal) = Ponta(isHost, s).also { abertas.add(it) }
    private fun online(vararg s: Sinal) = s.forEach { it.onText("""{"type":"peer","online":true}""") }

    @After fun fecha() = abertas.forEach { it.link.close() }

    @Test fun conectaTrocaMensagensEReconecta() {
        val sh = Sinal(); val sg = Sinal(); sh.outro = sg; sg.outro = sh
        val h = ponta(true, sh); var g = ponta(false, sg)
        online(sh, sg)
        assertEquals(LinkState.Connected, h.estado()); assertEquals(LinkState.Connected, g.estado())
        h.link.sendReliable(byteArrayOf(1, 2)); assertArrayEquals(byteArrayOf(1, 2), g.msg())
        g.link.sendFast(byteArrayOf(3)); assertArrayEquals(byteArrayOf(3), h.msg())
        val grande = ByteArray(16_400) { it.toByte() }
        repeat(60) { h.link.sendReliable(grande) }
        repeat(60) { assertArrayEquals(grande, g.msg()) }

        g.link.close()
        assertEquals(LinkState.Disconnected, h.estado())
        val novo = Sinal(); novo.outro = sh; sh.outro = novo
        g = ponta(false, novo)
        online(sh, novo)
        assertEquals(LinkState.Connected, h.estado()); assertEquals(LinkState.Connected, g.estado())
        h.link.sendReliable(byteArrayOf(9)); assertTrue(g.msg().contentEquals(byteArrayOf(9)))
    }
}
