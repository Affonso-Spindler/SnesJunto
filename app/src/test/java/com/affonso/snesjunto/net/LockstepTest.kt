package com.affonso.snesjunto.net

import com.affonso.snesjunto.core.FrameInputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class LockstepTest {
    private val host = Lockstep(me = 0, isHost = true, delay = 3)
    private val guest = Lockstep(me = 1, isHost = false, delay = 3)

    /** Registra o comando e devolve o pacote para o único outro lado (2 jogadores). */
    private fun Lockstep.envia(frame: Int, mask: Int, para: Int): ByteArray { submitLocal(frame, mask); return packetFor(para) }
    private fun h(f: Int, m: Int) = host.envia(f, m, 1)
    private fun g(f: Int, m: Int) = guest.envia(f, m, 0)

    // ---------- 2 jogadores ----------

    @Test fun primeirosDQuadrosNeutrosEDepoisEmFMaisD() {
        for (f in 0..3) {
            guest.onPacket(0, h(f, 0x10 + f))
            host.onPacket(1, g(f, 0x20 + f))
        }
        for (f in 0..2) assertEquals(FrameInputs(intArrayOf(0, 0, 0, 0)), host.inputsFor(f))
        assertEquals(FrameInputs(intArrayOf(0x10, 0x20, 0, 0)), host.inputsFor(3))
        for (f in 0..2) guest.inputsFor(f)
        assertEquals(FrameInputs(intArrayOf(0x10, 0x20, 0, 0)), guest.inputsFor(3))
    }

    @Test fun nuncaAdivinha() {
        for (f in 0..3) { host.submitLocal(f, 1); if (f < 3) host.inputsFor(f) }
        assertNull(host.inputsFor(3))
        assertNull(host.inputsFor(3))
    }

    /** Dois lados com perda, duplicação, reordenação e aumento de atraso em quadros diferentes. */
    @Test fun redeRuim() {
        host.scheduleDelay(6, 1000); guest.scheduleDelay(6, 1017)
        val nos = listOf(No(host, 0), No(guest, 1))
        simula(nos, 5000, Random(7), perda = 20)
        assertEquals(nos[0].visto, nos[1].visto)
        assertTrue(nos[0].visto.drop(10).any { it.pads[0] != 0 && it.pads[1] != 0 })
    }

    @Test fun aumentoDeAtrasoRepeteOUltimoComando() {
        host.scheduleDelay(5, 2)
        for (f in 0..2) { guest.onPacket(0, h(f, f + 1)); guest.submitLocal(f, 0) }
        for (f in 0..2) guest.inputsFor(f)
        for (f in 3..5) guest.submitLocal(f, 0)
        // f0 -> 3, f1 -> 4, lacunas 5 e 6 repetem 2, f2 -> 7
        assertEquals(listOf(1, 2, 2), (3..5).map { guest.inputsFor(it)!!.pads[0] })
    }

    @Test fun pausaNoQuadroCombinadoERetoma() {
        for (l in listOf(host, guest)) l.schedulePause(2)
        for (f in 0..2) { guest.onPacket(0, h(f, 1)); host.onPacket(1, g(f, 1)) }
        for (l in listOf(host, guest)) {
            l.inputsFor(0); l.inputsFor(1)
            assertNull(l.inputsFor(2))
            l.clearPause()
            assertEquals(FrameInputs(intArrayOf(0, 0, 0, 0)), l.inputsFor(2))
        }
    }

    @Test fun pacoteMalformadoIgnorado() {
        val bom = g(0, 5)
        for (n in bom.indices) host.onPacket(1, bom.copyOf(n))
        host.onPacket(1, ByteArray(0)); host.onPacket(1, ByteArray(300) { -1 }); host.onPacket(1, bom + 1)
        host.onPacket(1, pacote(0, Fluxo(1, 0, 3, 5), Fluxo(1, 0, 3, 5)))   // fluxo repetido
        host.onPacket(1, pacote(0, Fluxo(4, 0, 3, 5)))                      // controle inexistente
        host.onPacket(1, pacote(0, Fluxo(1, 0, 4, 5)))                      // começa depois do que falta
        for (f in 0..2) { host.submitLocal(f, 0); host.inputsFor(f) }
        host.submitLocal(3, 0)
        assertNull(host.inputsFor(3))
        host.onPacket(1, bom)
        assertEquals(5, host.inputsFor(3)!!.pads[1])
    }

    @Test fun pacoteDeAntesDoReenvioDeEstadoEDescartado() {
        val velho = g(0, 5)
        host.resetTo(frame = 0, delay = 3, epoch = 1, active = setOf(0, 1))
        for (f in 0..3) { host.submitLocal(f, 0); if (f < 3) host.inputsFor(f) }
        host.onPacket(1, velho)
        assertNull(host.inputsFor(3))
        guest.resetTo(frame = 0, delay = 3, epoch = 1, active = setOf(0, 1))
        host.onPacket(1, g(0, 7))
        assertEquals(7, host.inputsFor(3)!!.pads[1])
    }

    /** Mesmas máscaras e mesmos aumentos de atraso: a sequência de comandos é a do Lockstep de 2 jogadores. */
    @Test fun doisJogadoresIgualAoV1() {
        val total = 3000
        host.scheduleDelay(5, 700); guest.scheduleDelay(7, 1500)
        val nos = listOf(No(host, 0), No(guest, 1))
        simula(nos, total, Random(11), perda = 30)

        val v1Host = LockstepV1(true, 3).apply { scheduleDelay(5, 700) }
        val v1Guest = LockstepV1(false, 3).apply { scheduleDelay(7, 1500) }
        val v1 = simulaV1(v1Host, v1Guest, total, Random(11))

        assertEquals(v1.first, v1.second)
        assertEquals(v1.first, nos[0].visto)
        assertEquals(v1.first, nos[1].visto)
    }

    // ---------- até 4 jogadores ----------

    private fun quatro(delay: Int = 3) = listOf(
        Lockstep(0, true, delay), Lockstep(1, false, delay), Lockstep(2, false, delay), Lockstep(3, false, delay),
    ).onEach { it.resetTo(0, delay, 0, setOf(0, 1, 2, 3)) }

    @Test fun quatroJogadoresMesmoResultado() {
        val ls = quatro()
        ls[0].scheduleDelay(5, 500); ls[2].scheduleDelay(6, 777)
        val nos = ls.mapIndexed { i, l -> No(l, i) }
        simula(nos, 3000, Random(23), perda = 30)
        for (no in nos.drop(1)) assertEquals(nos[0].visto, no.visto)
        assertTrue(nos[0].visto.drop(10).any { v -> v.pads.all { it != 0 } })
    }

    @Test fun repasseNaoEsperaQuadroFechado() {
        val (h, g1, g2, g3) = quatro()
        g1.submitLocal(0, 0x11)
        h.onPacket(1, g1.packetFor(0))
        g2.onPacket(0, h.packetFor(2))
        assertEquals(3, h.received(3))          // o convidado 3 ainda não mandou nada
        assertEquals(4, g2.received(1))         // e o comando do 1 já chegou ao 2
        assertEquals(3, g3.received(1))         // quem não recebeu nada do host continua sem
        for (f in 0..2) assertEquals(FrameInputs(intArrayOf(0, 0, 0, 0)), g2.inputsFor(f))
        assertNull(g2.inputsFor(3))
    }

    @Test fun saidaDeJogadorNoMesmoQuadro() {
        val ls = quatro()
        val nos = ls.mapIndexed { i, l -> No(l, i) }
        for (f in 0..9) rodada(nos, f)
        nos[3].vivo = false
        for (f in 10..12) rodada(nos, f)
        assertNull(ls[0].inputsFor(13))
        assertNull(ls[1].inputsFor(13))
        val saida = ls[0].received(3)
        assertEquals(13, saida)
        for (l in ls.take(3)) l.scheduleLeave(3, saida)
        for (f in 13..29) rodada(nos, f)
        for (no in nos.take(3)) assertEquals(30, no.visto.size)
        assertEquals(nos[0].visto, nos[1].visto)
        assertEquals(nos[0].visto, nos[2].visto)
        assertEquals(nos[0].visto.take(10), nos[3].visto)
        assertTrue(nos[0].visto.subList(3, 13).all { it.pads[3] != 0 })
        assertTrue(nos[0].visto.drop(13).all { it.pads[3] == 0 && it.pads[0] != 0 && it.pads[2] != 0 })
    }

    @Test fun controleInativoValeZero() {
        val ls = quatro().take(3)
        for (l in ls) l.resetTo(0, 3, 0, setOf(0, 1, 2))
        val nos = ls.mapIndexed { i, l -> No(l, i) }
        for (f in 0..19) rodada(nos, f)
        for (no in nos) assertEquals(20, no.visto.size)
        assertEquals(nos[0].visto, nos[1].visto)
        assertEquals(nos[0].visto, nos[2].visto)
        assertTrue(nos[0].visto.all { it.pads[3] == 0 })
        assertTrue(nos[0].visto.drop(3).all { it.pads[1] != 0 && it.pads[2] != 0 })
        // Comandos de um controle inativo não entram.
        ls[0].onPacket(3, pacote(0, Fluxo(3, 0, 3, 9)))
        assertEquals(3, ls[0].received(3))
    }

    @Test fun convidadoIgnoraFluxoForjado() {
        val (h, g1, g2, _) = quatro()
        // Outro convidado não fala direto com o 1, nem pelo endereço do host.
        g2.submitLocal(0, 0x22)
        g1.onPacket(2, g2.packetFor(0))
        assertEquals(3, g1.received(2))
        g1.onPacket(2, pacote(0, Fluxo(0, 0, 3, 9)))
        assertEquals(3, g1.received(0))
        // O host não pode escrever o fluxo do próprio convidado.
        g1.onPacket(0, pacote(0, Fluxo(1, 0, 3, 9, 9, 9)))
        assertEquals(3, g1.received(1))
        // Um convidado só escreve o próprio fluxo no host.
        h.onPacket(1, pacote(0, Fluxo(2, 0, 3, 9), Fluxo(0, 0, 3, 9)))
        assertEquals(3, h.received(2))
        assertEquals(3, h.received(0))
        // E o que vem do host, para fluxos de outros, vale.
        g1.onPacket(0, pacote(0, Fluxo(2, 3, 3, 7)))
        assertEquals(4, g1.received(2))
    }

    @Test fun atrasoInicial() {
        assertEquals(3, DelayPolicy.initial(60.0, 10.0, 60.0))
        assertEquals(10, DelayPolicy.initial(1000.0, 0.0, 60.0))
        assertEquals(2, DelayPolicy.initial(0.0, 0.0, 60.0))
    }

    // ---------- rede simulada ----------

    private class No(val ls: Lockstep, val eu: Int) {
        var frame = 0; var submitted = -1; var vivo = true
        val fila = ArrayList<Triple<Int, Int, ByteArray>>()   // (quando, de, pacote)
        val visto = ArrayList<FrameInputs>()
    }

    /** Estrela: o host fala com todos; cada convidado só com o host. */
    private fun pares(eu: Int, n: Int) = if (eu == 0) (1 until n).toList() else listOf(0)

    private fun mascara(eu: Int, f: Int) = Random(eu * 1_000_003 + f).nextInt(1, 0x1000)

    /** Perda de [perda]%, 10% de duplicação e chegada fora de ordem (1 a 7 passos). */
    private fun simula(nos: List<No>, total: Int, r: Random, perda: Int) {
        var t = 0
        fun envia(para: No, de: Int, p: ByteArray) {
            repeat(if (r.nextInt(10) == 0) 2 else 1) { if (r.nextInt(100) >= perda) para.fila.add(Triple(t + r.nextInt(1, 8), de, p)) }
        }
        while (nos.any { it.frame < total }) {
            check(t++ < 2_000_000) { "travou em ${nos.map { it.frame }}" }
            for (no in nos) {
                val chegou = no.fila.filter { it.first <= t }
                no.fila.removeAll { it.first <= t }
                chegou.forEach { no.ls.onPacket(it.second, it.third) }
                if (no.submitted < no.frame) { no.ls.submitLocal(no.frame, mascara(no.eu, no.frame)); no.submitted = no.frame }
                for (par in pares(no.eu, nos.size)) envia(nos[par], no.eu, no.ls.packetFor(par))
                if (no.frame < total) no.ls.inputsFor(no.frame)?.let { no.visto.add(it); no.frame++ }
            }
        }
    }

    /** Rede perfeita: cada vivo registra [f], convidados mandam ao host, o host repassa, todos tentam rodar [f]. */
    private fun rodada(nos: List<No>, f: Int) {
        val vivos = nos.filter { it.vivo }
        for (no in vivos) no.ls.submitLocal(f, mascara(no.eu, f))
        for (no in vivos.drop(1)) nos[0].ls.onPacket(no.eu, no.ls.packetFor(0))
        for (no in vivos.drop(1)) no.ls.onPacket(0, nos[0].ls.packetFor(no.eu))
        for (no in vivos) no.ls.inputsFor(f)?.let { no.visto.add(it); no.frame++ }
    }

    private class Fluxo(val controle: Int, val confirmado: Int, val inicio: Int, vararg val mascaras: Int)

    private fun pacote(epoca: Int, vararg fluxos: Fluxo): ByteArray {
        val out = ByteBuffer.allocate(3 + fluxos.sumOf { 10 + it.mascaras.size * 2 })
        out.put(Lockstep.TYPE).put(epoca.toByte()).put(fluxos.size.toByte())
        for (s in fluxos) {
            out.put(s.controle.toByte()).putInt(s.confirmado).putInt(s.inicio).put(s.mascaras.size.toByte())
            s.mascaras.forEach { out.putShort(it.toShort()) }
        }
        return out.array()
    }

    private fun simulaV1(a: LockstepV1, b: LockstepV1, total: Int, r: Random): Pair<List<FrameInputs>, List<FrameInputs>> {
        class Lado(val ls: LockstepV1, val eu: Int) {
            var frame = 0; var submitted = -1
            val fila = ArrayList<Pair<Int, ByteArray>>(); val visto = ArrayList<FrameInputs>()
        }
        val la = Lado(a, 0); val lb = Lado(b, 1)
        var t = 0
        fun envia(para: Lado, p: ByteArray) {
            repeat(if (r.nextInt(10) == 0) 2 else 1) { if (r.nextInt(100) >= 30) para.fila.add(t + r.nextInt(1, 8) to p) }
        }
        while (la.frame < total || lb.frame < total) {
            check(t++ < 2_000_000) { "travou em ${la.frame}/${lb.frame}" }
            for ((eu, outro) in listOf(la to lb, lb to la)) {
                eu.fila.filter { it.first <= t }.forEach { eu.ls.onPacket(it.second) }
                eu.fila.removeAll { it.first <= t }
                if (eu.submitted < eu.frame) { envia(outro, eu.ls.submitLocal(eu.frame, mascara(eu.eu, eu.frame))); eu.submitted = eu.frame }
                else envia(outro, eu.ls.resend())
                if (eu.frame < total) eu.ls.inputsFor(eu.frame)?.let { eu.visto.add(it); eu.frame++ }
            }
        }
        return la.visto to lb.visto
    }

    /** O Lockstep de 2 jogadores, como era antes dos N fluxos. Referência para [doisJogadoresIgualAoV1]. */
    private class LockstepV1(private val isHost: Boolean, delay: Int) {
        private val local = HashMap<Int, Int>()
        private val remote = HashMap<Int, Int>()
        private var epoch = 0
        private var nextLocal = 0
        private var nextRemote = 0
        private var firstUnacked = 0
        private var lastMask = 0
        private var pauseAt = Int.MAX_VALUE
        private var delay = delay
        private var pendingDelay = delay
        private var pendingDelayAt = Int.MAX_VALUE

        init { resetTo(0, delay, 0) }

        fun resetTo(frame: Int, delay: Int, epoch: Int) {
            local.clear(); remote.clear()
            for (f in frame until frame + delay) { local[f] = 0; remote[f] = 0 }
            nextLocal = frame + delay; nextRemote = nextLocal; firstUnacked = nextLocal
            this.delay = delay; this.epoch = epoch and 0xFF
            lastMask = 0; pauseAt = Int.MAX_VALUE; pendingDelayAt = Int.MAX_VALUE
        }

        fun scheduleDelay(newDelay: Int, atFrame: Int) { pendingDelay = newDelay; pendingDelayAt = atFrame }

        fun submitLocal(frame: Int, mask: Int): ByteArray {
            if (frame >= pendingDelayAt) { delay = maxOf(delay, pendingDelay); pendingDelayAt = Int.MAX_VALUE }
            while (nextLocal < frame + delay) local[nextLocal++] = lastMask
            lastMask = mask and 0xFFF
            if (nextLocal == frame + delay) local[nextLocal++] = lastMask
            return resend()
        }

        fun resend(): ByteArray {
            val count = (nextLocal - firstUnacked).coerceAtMost(60)
            val out = ByteBuffer.allocate(11 + count * 2)
            out.put(1.toByte()).put(epoch.toByte()).putInt(nextRemote).putInt(firstUnacked).put(count.toByte())
            for (f in firstUnacked until firstUnacked + count) out.putShort(local.getValue(f).toShort())
            return out.array()
        }

        fun onPacket(data: ByteArray) {
            if (data.size < 11) return
            val p = ByteBuffer.wrap(data)
            if (p.get() != 1.toByte() || p.get() != epoch.toByte()) return
            val ack = p.getInt(); val start = p.getInt(); val count = p.get().toInt()
            if (count !in 0..60 || data.size != 11 + count * 2) return
            if (ack > nextLocal || start < 0 || start > nextRemote) return
            for (f in start until start + count) {
                val mask = p.getShort().toInt() and 0xFFF
                if (f == nextRemote) { remote[f] = mask; nextRemote++ }
            }
            firstUnacked = maxOf(firstUnacked, ack)
        }

        fun inputsFor(frame: Int): FrameInputs? {
            if (frame >= pauseAt) return null
            val mine = local[frame] ?: return null
            val theirs = remote[frame] ?: return null
            remote.remove(frame - 1)
            local.keys.removeAll { it < frame && it < firstUnacked }
            return FrameInputs(if (isHost) intArrayOf(mine, theirs, 0, 0) else intArrayOf(theirs, mine, 0, 0))
        }
    }
}
