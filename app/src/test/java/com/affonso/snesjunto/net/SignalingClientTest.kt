package com.affonso.snesjunto.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalingClientTest {
    /** O WebSocket com o servidor: guarda o que sai e deixa simular o que chega. */
    private class FakeSocket : Signal {
        override var onText: (String) -> Unit = {}
        val sent = ArrayList<String>()
        var closed = false
        override fun send(text: String) { sent += text }
        override fun close() { closed = true }
    }

    @Test fun separaMensagensPorVaga() {
        val socket = FakeSocket()
        val hub = RoutedHub(socket, isHost = true)
        val got = mapOf(1 to ArrayList<String>(), 2 to ArrayList<String>(), 3 to ArrayList<String>())
        for ((slot, list) in got) hub.peer(slot).onText = { list += JSONObject(it).getString("type") }
        val peers = ArrayList<Pair<Int, Boolean>>()
        hub.onPeer = { slot, online -> peers += slot to online }

        socket.onText("""{"type":"peer","online":true,"slot":2}""")
        socket.onText("""{"type":"offer","sdp":"x","from":3}""")
        socket.onText("""{"type":"answer","sdp":"y","from":2}""")
        socket.onText("""{"type":"ice","mid":"0","line":0,"sdp":"z","from":1}""")
        socket.onText("""{"type":"answer","sdp":"sem vaga"}""")
        socket.onText("""{"type":"answer","sdp":"vaga invalida","from":7}""")
        socket.onText("isso não é json")

        assertEquals(listOf(2 to true), peers)
        assertEquals(listOf("ice"), got[1])
        assertEquals(listOf("peer", "answer"), got[2])
        assertEquals(listOf("offer"), got[3])
        assertSame(hub.peer(2), hub.peer(2))
    }

    @Test fun convidadoRecebeTudoComoDoHost() {
        val socket = FakeSocket()
        val hub = RoutedHub(socket, isHost = false)
        val got = ArrayList<String>()
        hub.peer(0).onText = { got += it }
        var online: Pair<Int, Boolean>? = null
        hub.onPeer = { slot, on -> online = slot to on }

        socket.onText("""{"type":"peer","online":false}""")
        socket.onText("""{"type":"offer","sdp":"x"}""")

        assertEquals(0 to false, online)
        assertEquals(2, got.size)
    }

    @Test fun hostEnviaComTo() {
        val socket = FakeSocket()
        val hub = RoutedHub(socket, isHost = true)
        hub.peer(3).send("""{"type":"offer","sdp":"x"}""")
        hub.release(2)

        val offer = JSONObject(socket.sent[0])
        assertEquals("offer", offer.getString("type"))
        assertEquals("x", offer.getString("sdp"))
        assertEquals(3, offer.getInt("to"))
        val release = JSONObject(socket.sent[1])
        assertEquals("release", release.getString("type"))
        assertEquals(2, release.getInt("slot"))
    }

    @Test fun convidadoEnviaSemTo() {
        val socket = FakeSocket()
        val hub = RoutedHub(socket, isHost = false)
        val text = """{"type":"answer","sdp":"y"}"""
        hub.peer(0).send(text)
        hub.release(1) // só o host libera vagas

        assertEquals(listOf(text), socket.sent)
        assertFalse(JSONObject(socket.sent[0]).has("to"))
    }

    @Test fun fecharUmParNaoFechaOCanal() {
        val socket = FakeSocket()
        val hub = RoutedHub(socket, isHost = true)
        var got = 0
        hub.peer(1).onText = { got++ }
        hub.peer(1).close()
        socket.onText("""{"type":"offer","sdp":"x","from":1}""")
        assertEquals(0, got)
        assertFalse(socket.closed)

        hub.close()
        assertTrue(socket.closed)
    }
}
