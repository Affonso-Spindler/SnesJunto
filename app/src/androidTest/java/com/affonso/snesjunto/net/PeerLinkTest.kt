package com.affonso.snesjunto.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** WebRTC real entre pontas no mesmo aparelho, com a sinalização em memória. */
@RunWith(AndroidJUnit4::class)
class PeerLinkTest {
    private val contexto get() = InstrumentationRegistry.getInstrumentation().targetContext

    private class Sinal : Signal {
        var outro: Sinal? = null
        override var onText: (String) -> Unit = {}
        override fun send(text: String) { outro?.onText?.invoke(text) }
        override fun close() { onText = {} }
    }
    private inner class Ponta(isHost: Boolean, val sinal: Sinal) {
        val estados = LinkedBlockingQueue<LinkState>(); val msgs = LinkedBlockingQueue<ByteArray>()
        val link = PeerLink(contexto, sinal, emptyList(), isHost).also {
            it.onState = estados::add; it.onMessage = msgs::add; it.start()
        }
        fun estado() = estados.poll(20, TimeUnit.SECONDS)
        fun msg() = msgs.poll(5, TimeUnit.SECONDS)
    }
    private val abertas = ArrayList<() -> Unit>()
    private fun ponta(isHost: Boolean, s: Sinal) = Ponta(isHost, s).also { abertas.add(it.link::close) }

    /** O canal com o servidor, em memória: cada vaga tem o seu [Sinal]. */
    private class CanalMem : SignalHub {
        override var onPeer: (slot: Int, online: Boolean) -> Unit = { _, _ -> }
        private val sinais = ConcurrentHashMap<Int, Sinal>()
        override fun peer(slot: Int): Sinal = sinais.getOrPut(slot) { Sinal() }
        override fun release(slot: Int) = Unit
        override fun close() = Unit
    }

    private class Host(val hub: PeerHub) {
        val estados = LinkedBlockingQueue<Pair<Int, LinkState>>(); val msgs = LinkedBlockingQueue<Pair<Int, ByteArray>>()
        fun estado() = estados.poll(20, TimeUnit.SECONDS)
        fun msg() = msgs.poll(5, TimeUnit.SECONDS)
    }
    private class Convidado(val hub: GuestHub) {
        val estados = LinkedBlockingQueue<LinkState>(); val msgs = LinkedBlockingQueue<ByteArray>()
        fun estado() = estados.poll(20, TimeUnit.SECONDS)
        fun msg() = msgs.poll(5, TimeUnit.SECONDS)
    }

    private fun host(canal: CanalMem) = Host(PeerHub(contexto, canal, emptyList())).also { h ->
        h.hub.onState = { slot, s -> h.estados.add(slot to s) }
        h.hub.onMessage = { slot, b -> h.msgs.add(slot to b) }
        h.hub.start()
        abertas.add(h.hub::close)
    }

    /** Põe um convidado na vaga [slot] e avisa o host, como o servidor faz. */
    private fun entra(canal: CanalMem, slot: Int): Convidado {
        val dele = CanalMem()
        val ida = canal.peer(slot); val volta = dele.peer(0)
        ida.outro = volta; volta.outro = ida
        val c = Convidado(GuestHub(contexto, dele, emptyList()))
        c.hub.onState = { _, s -> c.estados.add(s) }
        c.hub.onMessage = { _, b -> c.msgs.add(b) }
        c.hub.start()
        abertas.add(c.hub::close)
        canal.onPeer(slot, true)
        return c
    }

    private fun conectaTres(canal: CanalMem, h: Host): Map<Int, Convidado> {
        val convidados = (1..3).associateWith { entra(canal, it) }
        convidados.values.forEach { assertEquals(LinkState.Connected, it.estado()) }
        assertEquals(setOf(1 to LinkState.Connected, 2 to LinkState.Connected, 3 to LinkState.Connected), List(3) { h.estado() }.toSet())
        return convidados
    }

    @After fun fecha() = abertas.forEach { it() }

    @Test fun conectaTrocaMensagensEReconecta() {
        val sh = Sinal(); val sg = Sinal(); sh.outro = sg; sg.outro = sh
        val h = ponta(true, sh); var g = ponta(false, sg)
        h.link.peerChanged(true)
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
        h.link.peerChanged(true)
        assertEquals(LinkState.Connected, h.estado()); assertEquals(LinkState.Connected, g.estado())
        h.link.sendReliable(byteArrayOf(9)); assertTrue(g.msg().contentEquals(byteArrayOf(9)))
    }

    @Test fun hostConectaTresConvidados() {
        val canal = CanalMem(); val h = host(canal)
        val convidados = conectaTres(canal, h)

        for ((slot, c) in convidados) {
            h.hub.sendReliable(slot, byteArrayOf(slot.toByte()))
            assertArrayEquals(byteArrayOf(slot.toByte()), c.msg())
        }
        for ((slot, c) in convidados) c.hub.sendFast(0, byteArrayOf((10 + slot).toByte()))
        val recebidas = List(3) { h.msg() }.associate { (slot, b) -> slot to b.toList() }
        assertEquals(mapOf(1 to listOf<Byte>(11), 2 to listOf<Byte>(12), 3 to listOf<Byte>(13)), recebidas)
        // Cada convidado só recebe o que é dele.
        convidados.values.forEach { assertNull(it.msgs.poll(500, TimeUnit.MILLISECONDS)) }
    }

    @Test fun quedaDeUmNaoDerrubaOsOutros() {
        val canal = CanalMem(); val h = host(canal)
        val convidados = conectaTres(canal, h)

        convidados.getValue(2).hub.close()
        canal.onPeer(2, false)
        assertEquals(2 to LinkState.Disconnected, h.estado())
        assertNull(h.estados.poll(3, TimeUnit.SECONDS))
        for (slot in listOf(1, 3)) {
            val c = convidados.getValue(slot)
            assertNull(c.estados.poll(0, TimeUnit.SECONDS))
            h.hub.sendReliable(slot, byteArrayOf(slot.toByte())); assertArrayEquals(byteArrayOf(slot.toByte()), c.msg())
            c.hub.sendReliable(0, byteArrayOf(20)); assertEquals(slot to listOf<Byte>(20), h.msg()?.let { (s, b) -> s to b.toList() })
        }

        // O convidado 2 reabre o app e volta para a mesma vaga.
        val volta = entra(canal, 2)
        assertEquals(LinkState.Connected, volta.estado())
        assertEquals(2 to LinkState.Connected, h.estado())
        h.hub.sendReliable(2, byteArrayOf(7)); assertArrayEquals(byteArrayOf(7), volta.msg())
    }
}
