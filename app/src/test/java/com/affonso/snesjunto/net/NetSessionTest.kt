package com.affonso.snesjunto.net

import com.affonso.snesjunto.core.FrameInputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** NetSession completos (host e até 3 convidados) ligados por uma rede simulada em estrela, com relógio simulado. */
class NetSessionTest {
    private var agora = 0L
    private val fila = ArrayList<Envio>()
    private val sorte = Random(3)
    private var latencia = 30L
    private var perda = 0
    /** Latência a mais no enlace de um convidado (por vaga). */
    private val extras = HashMap<Int, Long>()

    private class Envio(val quando: Long, val para: FakeHub, val de: Int, val dados: ByteArray)

    /** Hub falso: host com um enlace por convidado; convidado com um só, para o host (vaga 0). */
    private inner class FakeHub(val dono: Int) : Hub {
        val outros = HashMap<Int, FakeHub>()
        val ligados = HashSet<Int>()
        /** Descarta o que for mandado para uma vaga, para simular quem não responde. */
        var descarta: (para: Int, ByteArray) -> Boolean = { _, _ -> false }
        private val ultimoConfiavel = HashMap<Int, Long>()
        override var onMessage: (slot: Int, ByteArray) -> Unit = { _, _ -> }
        override var onState: (slot: Int, LinkState) -> Unit = { _, _ -> }

        override fun sendFast(slot: Int, b: ByteArray) {
            if (slot in ligados && sorte.nextInt(100) >= perda && !descarta(slot, b))
                fila.add(Envio(agora + atraso(slot) + sorte.nextInt(4), outros.getValue(slot), dono, b))
        }

        override fun sendReliable(slot: Int, b: ByteArray) {
            if (slot !in ligados || descarta(slot, b)) return
            // Confiável e em ordem, mesmo se a latência mudar.
            val quando = maxOf(agora + atraso(slot), ultimoConfiavel[slot] ?: 0L).also { ultimoConfiavel[slot] = it }
            fila.add(Envio(quando, outros.getValue(slot), dono, b))
        }

        override fun close() {}

        private fun atraso(slot: Int) = latencia + (extras[maxOf(dono, slot)] ?: 0L)
    }

    private class FakeCore(val aoCarregar: () -> Unit) : CorePort {
        var valor = 1L
        override var frame = 0
        val carregados = ArrayList<Int>()
        override fun save() = ByteArray(40_000) { (valor ushr (it % 8 * 8)).toByte() }
        override fun load(state: ByteArray): Boolean {
            valor = (0..7).fold(0L) { a, i -> a or ((state[i].toLong() and 0xFF) shl (i * 8)) }
            carregados.add(frame); aoCarregar(); return true
        }
        override fun hash() = valor
        override fun post(block: () -> Unit) = block()
    }

    private inner class Lado(
        val vaga: Int,
        vagas: Int = 2,
        versao: Versions = Versions(1, "nucleo"),
        val temJogo: Boolean = true,
    ) {
        val hub = FakeHub(vaga)
        /** Valor do jogo depois de cada quadro, desde o último estado carregado. */
        val historico = HashMap<Int, Long>()
        val core = FakeCore { historico.clear() }
        /** Comandos usados em cada quadro. */
        val entradas = HashMap<Int, FrameInputs>()
        var botao = 0
        val estados = ArrayList<NetState>()
        val emojis = ArrayList<Pair<String, Boolean>>()
        val eventos = ArrayList<NetEvent>()
        val liberadas = ArrayList<Int>()
        /** Mensagens de controle recebidas, com a vaga de quem mandou. */
        val recebidas = ArrayList<Pair<Int, Msg>>()
        val s = NetSession(hub, core, vaga, vagas, versao, 60.0, { botao }, { agora }, { liberadas.add(it) }).also { n ->
            if (vaga == 0) n.setGame("id1", "Super Bomberman")
            n.prepareGame = { id, _, pronto -> if (temJogo) n.setGame(id, "x"); pronto(temJogo) }
            n.onState = { estados.add(it) }
            n.onEvent = { e -> eventos.add(e); if (e is NetEvent.Emoji) emojis.add(e.text to e.mine) }
        }

        init {
            val daSessao = hub.onMessage
            hub.onMessage = { de, b -> Packets.decode(b)?.let { recebidas.add(de to it) }; daSessao(de, b) }
        }

        var proximo = 0.0
        fun passo() {
            s.tick()
            if (agora < proximo) return
            botao = sorte.nextInt(0x1000)
            val i = s.inputsFor(core.frame) ?: return
            core.valor = core.valor * 1_000_003 + i.pads[0] * 7919 + i.pads[1] + i.pads[2] * 104_729L + i.pads[3] * 1_299_709L
            entradas[core.frame] = i
            core.frame++
            historico[core.frame] = core.valor
            s.onFrame(core.frame)
            proximo = maxOf(proximo + 16.6, agora - 50.0)
        }
        val estado get() = s.state
    }

    private fun liga(h: Lado, vararg gs: Lado) = gs.forEach { g ->
        h.hub.outros[g.vaga] = g.hub; g.hub.outros[0] = h.hub
        h.hub.ligados.add(g.vaga); g.hub.ligados.add(0)
        h.hub.onState(g.vaga, LinkState.Connected)
        g.hub.onState(0, LinkState.Connected)
    }

    private fun desliga(h: Lado, vararg gs: Lado) = gs.forEach { g ->
        fila.removeAll { (it.para === g.hub && it.de == 0) || (it.para === h.hub && it.de == g.vaga) }
        h.hub.ligados.remove(g.vaga); g.hub.ligados.remove(0)
        h.hub.onState(g.vaga, LinkState.Disconnected)
        g.hub.onState(0, LinkState.Disconnected)
    }

    private fun roda(ms: Int, vararg l: Lado) = repeat(ms) {
        agora++
        val chegou = fila.filter { it.quando <= agora }
        fila.removeAll(chegou.toSet())
        chegou.forEach { if (it.de in it.para.ligados) it.para.onMessage(it.de, it.dados) }
        l.forEach { it.passo() }
    }

    private fun roda(ms: Int, l: List<Lado>) = roda(ms, *l.toTypedArray())

    /** Sala de 2, como antes: começa sozinha. */
    private fun partida(): Pair<Lado, Lado> {
        val h = Lado(0); val g = Lado(1)
        g.core.valor = 999 // estado próprio, que deve ser trocado pelo do host
        liga(h, g); roda(3000, h, g)
        return h to g
    }

    /** Sala de "até 4" com [n] convidados, já começada pelo host. Devolve o host e os convidados, nessa ordem. */
    private fun sala(n: Int): List<Lado> {
        val h = Lado(0, 4)
        val gs = (1..n).map { v -> Lado(v, 4).also { it.core.valor = 999L + v } }
        val todos = listOf(h) + gs
        liga(h, *gs.toTypedArray()); roda(3000, todos)
        h.s.start(); roda(3000, todos)
        return todos
    }

    /** Desde o último estado carregado, todos tiveram o mesmo valor em cada quadro que rodaram em comum. */
    private fun iguais(vararg l: Lado) {
        val comuns = l.map { it.historico.keys.toSet() }.reduce { a, b -> a intersect b }
        assertTrue("quadros em comum: ${comuns.size}", comuns.size >= 20)
        for (f in comuns) { val v = l[0].historico[f]; for (x in l) assertEquals("quadro $f, vaga ${x.vaga}", v, x.historico[f]) }
    }

    private fun quadros(vararg l: Lado) = l.map { it.core.frame }

    // ---------- 2 jogadores (sala de 2) ----------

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
        val h = Lado(0); val g = Lado(1, versao = Versions(1, "outro"))
        liga(h, g); roda(500, h, g)
        for (l in listOf(h, g)) assertEquals(NetState.Failed("Atualizem todos para a mesma versão."), l.estado)
    }

    @Test fun amigoSemOJogo() {
        val h = Lado(0); val g = Lado(1, temJogo = false)
        liga(h, g); roda(500, h, g)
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
        assertEquals(NetState.Reconnecting(setOf(1)), h.estado)
        assertEquals(NetState.Reconnecting(setOf(1)), g.estado)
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
        assertEquals(NetState.Paused(byMe = true, setOf(1)), g.estado); assertEquals(NetState.Paused(byMe = false, setOf(1)), h.estado)
        val parou = h.core.frame
        h.s.pause(); roda(300, h, g); g.s.resume(); roda(300, h, g)
        assertEquals(parou, h.core.frame)
        assertEquals(NetState.Paused(byMe = false, setOf(0)), g.estado)
        h.s.resume(); roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
        iguais(h, g)
    }

    @Test fun pausaSobreviveAReconexao() {
        val (h, g) = partida()
        g.s.pause(); roda(300, h, g); desliga(h, g); roda(5000, h, g); liga(h, g); roda(3000, h, g)
        assertEquals(NetState.Paused(byMe = false, setOf(1)), h.estado)
        g.s.resume(); roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado)
        iguais(h, g)
    }

    @Test fun esperaAcimaDe500msAvisa() {
        val (h, g) = partida()
        roda(400, h); assertEquals(NetState.Playing, h.estado)
        roda(400, h); assertEquals(NetState.Waiting(setOf(1)), h.estado)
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
        val h = Lado(0); Lado(1)
        h.hub.onState(1, LinkState.Failed)
        assertEquals(NetState.Failed("Não foi possível conectar. Tentem outra rede."), h.estado)
    }

    @Test fun emojiApareceNosDoisSemMexerNaPartida() {
        val (h, g) = partida()
        h.s.sendEmoji("😜"); roda(1000, h, g)
        g.s.sendEmoji("👍"); roda(1000, h, g)
        assertEquals(listOf("😜" to true, "👍" to false), h.emojis)
        assertEquals(listOf("😜" to false, "👍" to true), g.emojis)
        assertTrue(NetEvent.Emoji(1, "👍", mine = false) in h.eventos)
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
        h.hub.onMessage(1, Packets.encode(Msg.Emoji(1, "um texto qualquer")))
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
        assertEquals(NetState.Paused(byMe = false, setOf(1)), h.estado)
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
        // Só lixo de verdade: bytes que por acaso formam uma mensagem válida (um Bye, por exemplo) seriam atendidos.
        repeat(300) { val lixo = sorte.nextBytes(sorte.nextInt(60)); if (Packets.decode(lixo) == null) h.hub.onMessage(1, lixo) }
        h.hub.onMessage(1, Packets.encode(Msg.StateBegin(9, 0, 3, Int.MAX_VALUE, Int.MAX_VALUE, 0b11)))
        g.hub.onMessage(0, Packets.encode(Msg.StateBegin(9, 0, 3, Int.MAX_VALUE, Int.MAX_VALUE, 0b11)))
        roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado)
    }

    // ---------- até 4 jogadores ----------

    @Test fun tresConvidadosSincronizam() {
        val todos = sala(3); val h = todos[0]
        for (l in todos) { assertEquals(NetState.Playing, l.estado); assertEquals(1, l.core.carregados.size) }
        roda(5000, todos)
        assertTrue("quadros: ${h.core.frame}", h.core.frame > 300)
        iguais(*todos.toTypedArray())
        // Os quatro controles chegam ao jogo.
        for (p in 0..3) assertTrue("controle $p", h.entradas.values.any { it.pads[p] != 0 })
    }

    @Test fun salaDeEsperaSoComecaNoStart() {
        val h = Lado(0, 4); val g1 = Lado(1, 4); val g2 = Lado(2, 4)
        liga(h, g1, g2); roda(5000, h, g1, g2)
        for (l in listOf(h, g1, g2)) {
            assertEquals(NetState.Lobby(setOf(0, 1, 2)), l.estado)
            assertTrue(l.core.carregados.isEmpty())
        }
        assertEquals(0, h.core.frame)
        assertTrue(NetEvent.Joined(2) in g1.eventos)
        h.s.start(); roda(1000, h, g1, g2)
        for (l in listOf(h, g1, g2)) { assertEquals(NetState.Playing, l.estado); assertEquals(1, l.core.carregados.size) }
    }

    @Test fun startSemConvidadoRecusado() {
        val h = Lado(0, 4)
        h.s.start(); roda(1000, h)
        assertEquals(NetState.Lobby(setOf(0)), h.estado)
        val g = Lado(1, 4)
        liga(h, g); roda(100, h, g) // ainda medindo a rede
        h.s.start(); roda(3000, h, g)
        assertEquals(NetState.Lobby(setOf(0, 1)), h.estado)
        assertTrue(h.core.carregados.isEmpty())
        h.s.start(); roda(1000, h, g)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
    }

    @Test fun salaDe2ComecaSozinha() {
        val h = Lado(0, 2); val g = Lado(1, 2)
        liga(h, g); roda(3000, h, g)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g.estado)
        assertTrue((h.estados + g.estados).none { it is NetState.Lobby })
    }

    @Test fun entradaTardiaReenviaATodos() {
        val todos = sala(2); val (h, g1, g2) = todos
        roda(2000, todos)
        val g3 = Lado(3, 4).also { it.core.valor = 77 }
        liga(h, g3); roda(4000, todos + g3)
        for (l in todos) assertEquals("vaga ${l.vaga}", 2, l.core.carregados.size)
        assertEquals(1, g3.core.carregados.size)
        for (l in todos + g3) assertEquals(NetState.Playing, l.estado)
        assertTrue(NetEvent.Joined(3) in h.eventos); assertTrue(NetEvent.Joined(3) in g1.eventos)
        iguais(h, g1, g2, g3)
    }

    @Test fun divergenciaEmUmReenviaATodos() {
        val todos = sala(3)
        todos[2].core.valor++
        roda(12_000, todos)
        for (l in todos) {
            assertEquals("vaga ${l.vaga}", NetState.Playing, l.estado)
            assertEquals("vaga ${l.vaga}", 2, l.core.carregados.size)
        }
        iguais(*todos.toTypedArray())
    }

    @Test fun pausaDoConvidado3PausaTodos() {
        val todos = sala(3); val (h, g1, g2, g3) = todos
        g3.s.pause(); roda(500, todos)
        assertEquals(NetState.Paused(byMe = true, setOf(3)), g3.estado)
        for (l in listOf(h, g1, g2)) assertEquals(NetState.Paused(byMe = false, setOf(3)), l.estado)
        val parados = quadros(h, g1, g2, g3)
        roda(1000, todos)
        assertEquals(parados, quadros(h, g1, g2, g3))
        g3.s.resume(); roda(1000, todos)
        for (l in todos) assertEquals(NetState.Playing, l.estado)
        iguais(*todos.toTypedArray())
    }

    @Test fun resumeDeUmNaoRetomaComOutroPausado() {
        val todos = sala(3); val (h, g1, g2, g3) = todos
        g1.s.pause(); g3.s.pause(); roda(500, todos)
        g1.s.resume(); roda(500, todos)
        val parados = quadros(h, g1, g2, g3)
        roda(1000, todos)
        assertEquals(parados, quadros(h, g1, g2, g3))
        for (l in listOf(h, g1, g2)) assertEquals(NetState.Paused(byMe = false, setOf(3)), l.estado)
        assertEquals(NetState.Paused(byMe = true, setOf(3)), g3.estado)
        g3.s.resume(); roda(1000, todos)
        for (l in todos) assertEquals(NetState.Playing, l.estado)
        iguais(*todos.toTypedArray())
    }

    @Test fun quedaEsperaAte10s() {
        val (h, g1, g2, g3) = sala(3)
        desliga(h, g3)
        assertEquals(NetState.Reconnecting(setOf(3)), h.estado)
        roda(300, h, g1, g2)
        val parados = quadros(h, g1, g2)
        roda(9_000, h, g1, g2)
        assertEquals(parados, quadros(h, g1, g2))
        assertEquals(NetState.Reconnecting(setOf(3)), h.estado)
        assertEquals(NetState.Reconnecting(setOf(3)), g1.estado)
        assertTrue(h.eventos.none { it is NetEvent.Absent })
        assertTrue(h.liberadas.isEmpty())
    }

    @Test fun quedaDe10sTiraControle() {
        val (h, g1, g2, g3) = sala(3)
        desliga(h, g3)
        val parou = h.core.frame
        roda(13_000, h, g1, g2) // 10 s parado + ~3 s jogando sem a vaga 3
        for (l in listOf(h, g1, g2)) assertEquals(NetState.Playing, l.estado)
        assertTrue(h.core.frame > parou + 30)
        assertTrue(NetEvent.Absent(3) in h.eventos); assertTrue(NetEvent.Absent(3) in g1.eventos)
        assertTrue(h.liberadas.isEmpty()) // a vaga continua reservada
        // O controle da vaga 3 vale 0 a partir do mesmo quadro em todos.
        val ultimos = listOf(h, g1, g2).map { l -> l.entradas.filterValues { it.pads[3] != 0 }.keys.maxOf { it } }
        assertEquals(1, ultimos.toSet().size)
        assertTrue(h.core.frame > ultimos[0] + 100)
        for (l in listOf(h, g1, g2)) assertTrue((ultimos[0] + 1 until l.core.frame).all { l.entradas.getValue(it).pads[3] == 0 })
        iguais(h, g1, g2)
    }

    @Test fun releaseAos60s() {
        val (h, g1, g2, g3) = sala(3)
        desliga(h, g3)
        roda(59_000, h, g1, g2)
        assertTrue(h.liberadas.isEmpty())
        roda(1_200, h, g1, g2)
        assertEquals(listOf(3), h.liberadas)
        assertTrue(NetEvent.Left(3) in h.eventos)
        assertEquals(NetState.Playing, h.estado)
    }

    @Test fun quedaComVoltaAntesDe10sRetoma() {
        val todos = sala(3); val (h, g1, g2, g3) = todos
        desliga(h, g3); roda(5000, h, g1, g2)
        liga(h, g3); roda(4000, todos)
        for (l in todos) assertEquals("vaga ${l.vaga}", NetState.Playing, l.estado)
        assertTrue(h.eventos.none { it is NetEvent.Absent })
        assertTrue(NetEvent.Returned(3) in h.eventos); assertTrue(NetEvent.Returned(3) in g1.eventos)
        assertTrue(h.liberadas.isEmpty())
        iguais(*todos.toTypedArray())
    }

    @Test fun voltaComAppReabertoReenviaATodos() {
        val (h, g1, g2, g3) = sala(3)
        desliga(h, g3)
        roda(2000, h, g1, g2)
        val reaberto = Lado(3, 4).also { it.core.valor = 4242 }
        liga(h, reaberto); roda(4000, h, g1, g2, reaberto)
        for (l in listOf(h, g1, g2, reaberto)) assertEquals("vaga ${l.vaga}", NetState.Playing, l.estado)
        for (l in listOf(h, g1, g2)) assertEquals("vaga ${l.vaga}", 2, l.core.carregados.size)
        assertEquals(1, reaberto.core.carregados.size)
        assertTrue(NetEvent.Returned(3) in h.eventos)
        assertFalse(g3.estado == NetState.Playing)
        iguais(h, g1, g2, reaberto)
    }

    @Test fun voltaDepoisDoLeaveReativaControle() {
        val todos = sala(3); val (h, g1, g2, g3) = todos
        desliga(h, g3); roda(11_000, h, g1, g2)
        assertTrue(NetEvent.Absent(3) in h.eventos)
        liga(h, g3); roda(4000, todos)
        for (l in todos) assertEquals("vaga ${l.vaga}", NetState.Playing, l.estado)
        assertTrue(NetEvent.Returned(3) in h.eventos)
        val desde = h.core.carregados.last()
        assertTrue(h.entradas.filterKeys { it >= desde + 10 }.values.any { it.pads[3] != 0 })
        assertTrue(h.liberadas.isEmpty())
        iguais(*todos.toTypedArray())
    }

    @Test fun quedaNaSalaDeEsperaLiberaEm10s() {
        val h = Lado(0, 4); val g1 = Lado(1, 4); val g2 = Lado(2, 4)
        liga(h, g1, g2); roda(3000, h, g1, g2)
        assertEquals(NetState.Lobby(setOf(0, 1, 2)), h.estado)
        desliga(h, g2)
        assertEquals(NetState.Lobby(setOf(0, 1)), h.estado)
        roda(9_000, h, g1)
        assertTrue(h.liberadas.isEmpty())
        roda(1_200, h, g1)
        assertEquals(listOf(2), h.liberadas)
        assertTrue(NetEvent.Left(2) in h.eventos)
        assertEquals(NetState.Lobby(setOf(0, 1)), g1.estado)
    }

    @Test fun byeDoConvidadoSaiNaHora() {
        val (h, g1, g2, g3) = sala(3)
        g2.s.leave(); roda(200, h, g1, g3)
        assertEquals(listOf(2), h.liberadas)
        assertTrue(NetEvent.Left(2) in h.eventos); assertTrue(NetEvent.Left(2) in g1.eventos)
        val f = h.core.frame
        roda(2000, h, g1, g3)
        for (l in listOf(h, g1, g3)) assertEquals(NetState.Playing, l.estado)
        assertTrue(h.core.frame > f + 60)
        iguais(h, g1, g3)
    }

    @Test fun rejectLiberaVaga() {
        val h = Lado(0, 4); val g1 = Lado(1, 4)
        liga(h, g1); roda(3000, h, g1); h.s.start(); roda(2000, h, g1)
        val semJogo = Lado(2, 4, temJogo = false)
        val outraVersao = Lado(3, 4, versao = Versions(1, "outro"))
        liga(h, semJogo, outraVersao); roda(1000, h, g1, semJogo, outraVersao)
        assertEquals(listOf(2, 3), h.liberadas.sorted())
        assertTrue(NetEvent.Refused(2, Msg.REJECT_GAME) in h.eventos)
        assertTrue(NetEvent.Refused(3, Msg.REJECT_VERSION) in h.eventos)
        assertEquals(NetState.Failed("Você precisa do mesmo arquivo de: Super Bomberman"), semJogo.estado)
        assertEquals(NetState.Failed("Atualizem todos para a mesma versão."), outraVersao.estado)
        assertEquals(NetState.Playing, h.estado); assertEquals(NetState.Playing, g1.estado)
        assertEquals(1, h.core.carregados.size); assertEquals(1, g1.core.carregados.size)
    }

    @Test fun readyNaoRespondidoViraQueda() {
        val todos = sala(2); val (h, g1, g2) = todos
        val mudo = Lado(3, 4)
        mudo.hub.descarta = { _, b -> Packets.decode(b) is Msg.Ready }
        liga(h, mudo); roda(2000, todos + mudo)
        assertEquals(NetState.Syncing, h.estado)
        val parados = quadros(h, g1, g2)
        roda(8_000, todos + mudo)
        assertEquals(parados, quadros(h, g1, g2))
        roda(3_000, todos + mudo)
        for (l in todos) assertEquals("vaga ${l.vaga}", NetState.Playing, l.estado)
        assertTrue(NetEvent.Absent(3) in h.eventos)
        assertTrue(h.core.frame > parados[0] + 30)
        assertTrue(h.liberadas.isEmpty())
        roda(50_000, todos + mudo)
        assertEquals(listOf(3), h.liberadas)
        iguais(h, g1, g2)
    }

    @Test fun entradaTardiaComCaidoMantemAtivo() {
        val todos = sala(2); val (h, g1, g2) = todos
        desliga(h, g2); roda(1000, h, g1)
        val g3 = Lado(3, 4)
        liga(h, g3); roda(2000, h, g1, g3)
        // O estado sai com o controle da vaga 2 ainda ativo, e todos o esperam.
        val begin = g3.recebidas.map { it.second }.filterIsInstance<Msg.StateBegin>().last()
        assertEquals(0b1111, begin.active)
        assertEquals(NetState.Reconnecting(setOf(2)), h.estado)
        liga(h, g2); roda(4000, todos + g3)
        for (l in todos + g3) assertEquals("vaga ${l.vaga}", NetState.Playing, l.estado)
        assertTrue(h.eventos.none { it is NetEvent.Absent })
        iguais(h, g1, g2, g3)
    }

    @Test fun entradaTardiaNaoBaixaD() {
        val (h, g1) = sala(1)
        assertTrue(h.s.delay < 9)
        h.hub.onMessage(1, Packets.encode(Msg.Delay(9))) // pedido do convidado
        roda(500, h, g1)
        assertEquals(9, h.s.delay); assertEquals(9, g1.s.delay)
        val g2 = Lado(2, 4)
        liga(h, g2); roda(3000, h, g1, g2)
        assertEquals(9, g2.recebidas.map { it.second }.filterIsInstance<Msg.StateBegin>().last().delay)
        for (l in listOf(h, g1, g2)) { assertEquals(9, l.s.delay); assertEquals(NetState.Playing, l.estado) }
    }

    @Test fun delayDoConvidadoEPedido() {
        val todos = sala(2); val (h, g1, g2) = todos
        val antes = g1.s.delay
        // O convidado 1 nunca recebe o valor anunciado pelo host: se mudasse, seria por conta própria.
        h.hub.descarta = { para, b -> para == 1 && Packets.decode(b) is Msg.Delay }
        extras[1] = 150
        roda(15_000, todos)
        assertTrue(h.recebidas.any { it.first == 1 && it.second is Msg.Delay })
        assertEquals(antes, g1.s.delay)
        assertTrue("${h.s.delay} > $antes", h.s.delay > antes)
        assertEquals(h.s.delay, g2.s.delay)
        iguais(*todos.toTypedArray())
    }

    @Test fun quedaDoHostEncerraTodos() {
        val todos = sala(3); val h = todos[0]; val gs = todos.drop(1)
        desliga(h, *gs.toTypedArray())
        for (g in gs) assertEquals(NetState.Reconnecting(setOf(g.vaga)), g.estado)
        roda(60_100, todos)
        for (g in gs) assertEquals("vaga ${g.vaga}", NetState.Ended("A conexão com seu amigo caiu."), g.estado)
    }

    @Test fun hostSaiEncerraTodos() {
        val todos = sala(3); val h = todos[0]; val gs = todos.drop(1)
        h.s.leave(); roda(200, gs)
        for (g in gs) assertEquals(NetState.Ended("Seu amigo saiu da partida."), g.estado)
    }
}
