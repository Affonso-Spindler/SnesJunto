package com.affonso.snesjunto.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Dois NetSession completos ligados por uma rede simulada, com relógio simulado. */
class NetSessionTest {
    private var agora = 0L
    private val fila = ArrayList<Triple<Long, FakeLink, ByteArray>>()
    private val sorte = Random(3)
    private var latencia = 30L
    private var perda = 0

    private inner class FakeLink : Link {
        lateinit var outro: FakeLink
        var ligado = false
        override var onMessage: (ByteArray) -> Unit = {}
        override var onState: (LinkState) -> Unit = {}
        override fun sendFast(b: ByteArray) { if (ligado && sorte.nextInt(100) >= perda) fila.add(Triple(agora + latencia + sorte.nextInt(4), outro, b)) }
        override fun sendReliable(b: ByteArray) { if (ligado) fila.add(Triple(agora + latencia, outro, b)) }
    }

    private class FakeCore : CorePort {
        var valor = 1L
        override var frame = 0
        val carregados = ArrayList<Int>()
        override fun save() = ByteArray(40_000) { (valor ushr (it % 8 * 8)).toByte() }
        override fun load(state: ByteArray): Boolean {
            valor = (0..7).fold(0L) { a, i -> a or ((state[i].toLong() and 0xFF) shl (i * 8)) }
            carregados.add(frame); return true
        }
        override fun hash() = valor
        override fun post(block: () -> Unit) = block()
    }

    private inner class Lado(isHost: Boolean, versao: Versions = Versions(1, "nucleo"), val temJogo: Boolean = true) {
        val link = FakeLink(); val core = FakeCore()
        var botao = 0
        val estados = ArrayList<NetState>()
        val emojis = ArrayList<Pair<String, Boolean>>()
        val s = NetSession(link, core, isHost, versao, 60.0, { botao }, { agora }).also { n ->
            if (isHost) n.setGame("id1", "Super Bomberman")
            n.prepareGame = { id, _, pronto -> if (temJogo) n.setGame(id, "x"); pronto(temJogo) }
            n.onState = { estados.add(it) }
            n.onEmoji = { emoji, meu -> emojis.add(emoji to meu) }
        }
        var proximo = 0.0
        fun passo() {
            s.tick()
            if (agora < proximo) return
            botao = sorte.nextInt(0x1000)
            val i = s.inputsFor(core.frame) ?: return
            core.valor = core.valor * 1_000_003 + i.pads[0] * 7919 + i.pads[1]
            core.frame++
            s.onFrame(core.frame)
            proximo = maxOf(proximo + 16.6, agora - 50.0)
        }
        val estado get() = s.state
    }

    private fun par(h: Lado, g: Lado) { h.link.outro = g.link; g.link.outro = h.link }
    private fun liga(vararg l: Lado) = l.forEach { it.link.ligado = true; it.link.onState(LinkState.Connected) }
    private fun desliga(vararg l: Lado) { fila.clear(); l.forEach { it.link.ligado = false; it.link.onState(LinkState.Disconnected) } }

    private fun roda(ms: Int, vararg l: Lado) = repeat(ms) {
        agora++
        val chegou = fila.filter { it.first <= agora }
        fila.removeAll(chegou)
        chegou.forEach { it.second.onMessage(it.third) }
        l.forEach { it.passo() }
    }

    private fun partida(): Pair<Lado, Lado> {
        val h = Lado(true); val g = Lado(false)
        g.core.valor = 999 // estado próprio, que deve ser trocado pelo do host
        par(h, g); liga(h, g); roda(3000, h, g)
        return h to g
    }

    /** Leva os dois ao mesmo quadro e compara. */
    private fun iguais(h: Lado, g: Lado) {
        repeat(200) { if (h.core.frame != g.core.frame) { val atras = if (h.core.frame < g.core.frame) h else g; roda(1, atras) } }
        assertEquals(h.core.frame, g.core.frame)
        assertEquals(h.core.valor, g.core.valor)
    }

    @Test fun conectaCarregaOEstadoDoHostNosDoisEJoga() {
        val (h, g) = partida()
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
        assertEquals(listOf(0), h.core.carregados); assertEquals(listOf(0), g.core.carregados)
        assertTrue(h.core.frame > 60)
        iguais(h, g)
    }

    @Test fun continuaIgualComRedeRuim() {
        perda = 20
        val (h, g) = partida(); roda(20_000, h, g)
        assertTrue("quadros: ${h.core.frame}", h.core.frame > 900)
        assertEquals(1, h.core.carregados.size) // nenhuma divergência
        iguais(h, g)
    }

    @Test fun versoesDiferentes() {
        val h = Lado(true); val g = Lado(false, Versions(1, "outro"))
        par(h, g); liga(h, g); roda(500, h, g)
        for (l in listOf(h, g)) assertEquals(NetState.Failed("Atualizem os dois para a mesma versão."), l.estado)
    }

    @Test fun amigoSemOJogo() {
        val h = Lado(true); val g = Lado(false, temJogo = false)
        par(h, g); liga(h, g); roda(500, h, g)
        assertEquals(NetState.Failed("Você precisa do mesmo arquivo de: Super Bomberman"), g.estado)
        assertEquals(NetState.Failed("Seu amigo precisa do mesmo arquivo de: Super Bomberman"), h.estado)
    }

    @Test fun divergenciaReenviaOEstado() {
        val (h, g) = partida()
        g.core.valor++
        roda(12_000, h, g)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
        assertEquals(2, g.core.carregados.size)
        iguais(h, g)
    }

    @Test fun terceiraDivergenciaEmCincoMinutosEncerra() {
        val (h, g) = partida()
        repeat(3) { g.core.valor++; roda(8_000, h, g) }
        for (l in listOf(h, g)) assertEquals(NetState.Failed("O jogo saiu de sincronia e foi encerrado."), l.estado)
    }

    @Test fun quedaCurtaRetomaDoHost() {
        val (h, g) = partida()
        desliga(h, g)
        assertEquals(NetState.Reconnecting, h.estado)
        val parou = h.core.frame
        roda(30_000, h, g)
        assertEquals(parou, h.core.frame)
        liga(h, g); roda(3000, h, g)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
        assertTrue(h.core.frame > parou + 30)
        iguais(h, g)
    }

    @Test fun quedaLongaEncerra() {
        val (h, g) = partida()
        desliga(h, g); roda(60_100, h, g)
        for (l in listOf(h, g)) assertEquals(NetState.Ended("A conexão com seu amigo caiu."), l.estado)
    }

    @Test fun pausaValeParaOsDoisESoVoltaQuandoAmbosVoltam() {
        val (h, g) = partida()
        g.s.pause(); roda(500, h, g)
        assertEquals(NetState.Paused(byMe = true), g.estado); assertEquals(NetState.Paused(byMe = false), h.estado)
        val parou = h.core.frame
        h.s.pause(); roda(300, h, g); g.s.resume(); roda(300, h, g)
        assertEquals(parou, h.core.frame)
        assertEquals(NetState.Paused(byMe = false), g.estado)
        h.s.resume(); roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
        iguais(h, g)
    }

    @Test fun pausaSobreviveAReconexao() {
        val (h, g) = partida()
        g.s.pause(); roda(300, h, g); desliga(h, g); roda(5000, h, g); liga(h, g); roda(3000, h, g)
        assertEquals(NetState.Paused(byMe = false), h.estado)
        g.s.resume(); roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado)
        iguais(h, g)
    }

    @Test fun esperaAcimaDe500msAvisa() {
        val (h, g) = partida()
        roda(400, h); assertEquals(NetState.Playing, h.estado)
        roda(400, h); assertEquals(NetState.Waiting, h.estado)
        roda(500, h, g); assertEquals(NetState.Playing, h.estado)
    }

    @Test fun esperasRepetidasAumentamOAtraso() {
        val (h, g) = partida()
        val antes = h.s.delay
        latencia = 90; roda(15_000, h, g)
        assertTrue("${h.s.delay} > $antes", h.s.delay > antes)
        assertNotEquals(0, g.s.delay)
        val f = h.core.frame; roda(5_000, h, g)
        assertTrue("fluido: ${h.core.frame - f}", h.core.frame - f > 270)
        iguais(h, g)
    }

    @Test fun sairAvisaOOutro() {
        val (h, g) = partida()
        g.s.leave(); roda(200, h, g)
        assertEquals(NetState.Ended("Seu amigo saiu da partida."), h.estado)
    }

    @Test fun nuncaConectou() {
        val h = Lado(true); val g = Lado(false); par(h, g)
        h.link.onState(LinkState.Failed)
        assertEquals(NetState.Failed("Não foi possível conectar. Tentem outra rede."), h.estado)
    }

    @Test fun emojiApareceNosDoisSemMexerNaPartida() {
        val (h, g) = partida()
        h.s.sendEmoji("😜"); roda(1000, h, g)
        g.s.sendEmoji("👍"); roda(1000, h, g)
        assertEquals(listOf("😜" to true, "👍" to false), h.emojis)
        assertEquals(listOf("😜" to false, "👍" to true), g.emojis)
        assertEquals(1, h.core.carregados.size)
        iguais(h, g)
    }

    @Test fun emojisSeguidosTemIntervaloMinimo() {
        val (h, g) = partida()
        repeat(20) { h.s.sendEmoji("😜"); roda(10, h, g) }
        roda(500, h, g)
        assertEquals(1, h.emojis.size); assertEquals(1, g.emojis.size)
        h.s.sendEmoji("😜"); roda(100, h, g)
        assertEquals(2, g.emojis.size)
    }

    @Test fun emojiNaoVaiSemConexaoNemAceitaTextoQualquer() {
        val (h, g) = partida()
        h.link.onMessage(Packets.encode(Msg.Emoji(1, "um texto qualquer")))
        desliga(h, g); h.s.sendEmoji("😜")
        assertTrue(h.emojis.isEmpty())
    }

    @Test fun hostCarregaUmSaveEOsDoisVoltam() {
        val (h, g) = partida()
        val salvo = h.core.save(); val valor = h.core.valor
        roda(5000, h, g)
        var deu: Boolean? = null
        h.s.pause(); roda(500, h, g)
        h.s.loadState(salvo) { deu = it }
        assertEquals(true, deu); assertEquals(valor, h.core.valor)
        h.s.resume()
        roda(200, h, g) // tempo de o estado chegar ao convidado
        assertEquals(2, g.core.carregados.size)
        roda(2000, h, g)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
        iguais(h, g)
        roda(8000, h, g)
        assertEquals("sem nova divergência", 2, g.core.carregados.size)
    }

    @Test fun carregarComOAmigoPausadoContinuaPausado() {
        val (h, g) = partida()
        val salvo = h.core.save()
        g.s.pause(); roda(500, h, g)
        h.s.loadState(salvo) {}; roda(1000, h, g)
        assertEquals(NetState.Paused(byMe = false), h.estado)
        g.s.resume(); roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado)
        iguais(h, g)
    }

    @Test fun soOHostConectadoCarrega() {
        val (h, g) = partida()
        val salvo = h.core.save()
        val respostas = ArrayList<Boolean>()
        g.s.loadState(salvo) { respostas.add(it) }
        desliga(h, g); h.s.loadState(salvo) { respostas.add(it) }
        assertEquals(listOf(false, false), respostas)
        assertEquals(1, h.core.carregados.size); assertEquals(1, g.core.carregados.size)
    }

    @Test fun lixoNaRedeNaoDerruba() {
        val (h, g) = partida()
        repeat(300) { h.link.onMessage(sorte.nextBytes(sorte.nextInt(60))) }
        h.link.onMessage(Packets.encode(Msg.StateBegin(9, 0, 3, Int.MAX_VALUE, Int.MAX_VALUE, 0b11)))
        g.link.onMessage(Packets.encode(Msg.StateBegin(9, 0, 3, Int.MAX_VALUE, Int.MAX_VALUE, 0b11)))
        roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado)
    }
}
