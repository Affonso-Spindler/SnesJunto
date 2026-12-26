package com.affonso.snesjunto.net

import com.affonso.snesjunto.core.FrameInputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class LockstepTest {
    private val host = Lockstep(isHost = true, delay = 3)
    private val guest = Lockstep(isHost = false, delay = 3)

    @Test fun primeirosDQuadrosNeutrosEDepoisEmFMaisD() {
        for (f in 0..3) {
            guest.onPacket(host.submitLocal(f, 0x10 + f))
            host.onPacket(guest.submitLocal(f, 0x20 + f))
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
        val r = Random(7)
        val total = 5000
        class Lado(val ls: Lockstep) {
            var frame = 0; var submitted = -1
            val fila = ArrayList<Pair<Int, ByteArray>>(); val visto = ArrayList<FrameInputs>()
        }
        val a = Lado(host); val b = Lado(guest)
        fun envia(para: Lado, p: ByteArray, t: Int) {
            repeat(if (r.nextInt(10) == 0) 2 else 1) { if (r.nextInt(5) != 0) para.fila.add(t + r.nextInt(1, 8) to p) }
        }
        host.scheduleDelay(6, 1000); guest.scheduleDelay(6, 1017)
        var t = 0
        while (a.frame < total || b.frame < total) {
            check(t++ < 400_000) { "travou em ${a.frame}/${b.frame}" }
            for ((eu, outro) in listOf(a to b, b to a)) {
                eu.fila.filter { it.first <= t }.forEach { eu.ls.onPacket(it.second) }
                eu.fila.removeAll { it.first <= t }
                if (eu.submitted < eu.frame) { envia(outro, eu.ls.submitLocal(eu.frame, r.nextInt(0x1000)), t); eu.submitted = eu.frame }
                else envia(outro, eu.ls.resend(), t)
                if (eu.frame < total) eu.ls.inputsFor(eu.frame)?.let { eu.visto.add(it); eu.frame++ }
            }
        }
        assertEquals(a.visto, b.visto)
        assertEquals(true, a.visto.drop(10).any { it.pads[0] != 0 && it.pads[1] != 0 })
    }

    @Test fun aumentoDeAtrasoRepeteOUltimoComando() {
        host.scheduleDelay(5, 2)
        for (f in 0..2) { guest.onPacket(host.submitLocal(f, f + 1)); guest.submitLocal(f, 0) }
        for (f in 0..2) guest.inputsFor(f)
        for (f in 3..5) guest.submitLocal(f, 0)
        // f0 -> 3, f1 -> 4, lacunas 5 e 6 repetem 2, f2 -> 7
        assertEquals(listOf(1, 2, 2), (3..5).map { guest.inputsFor(it)!!.pads[0] })
    }

    @Test fun pausaNoQuadroCombinadoERetoma() {
        for (l in listOf(host, guest)) l.schedulePause(2)
        for (f in 0..2) { guest.onPacket(host.submitLocal(f, 1)); host.onPacket(guest.submitLocal(f, 1)) }
        for (l in listOf(host, guest)) {
            l.inputsFor(0); l.inputsFor(1)
            assertNull(l.inputsFor(2))
            l.clearPause()
            assertEquals(FrameInputs(intArrayOf(0, 0, 0, 0)), l.inputsFor(2))
        }
    }

    @Test fun pacoteMalformadoIgnorado() {
        val bom = guest.submitLocal(0, 5)
        for (n in bom.indices) host.onPacket(bom.copyOf(n))
        host.onPacket(ByteArray(0)); host.onPacket(ByteArray(300) { -1 }); host.onPacket(bom + 1)
        for (f in 0..2) { host.submitLocal(f, 0); host.inputsFor(f) }
        host.submitLocal(3, 0)
        assertNull(host.inputsFor(3))
        host.onPacket(bom)
        assertEquals(5, host.inputsFor(3)!!.pads[1])
    }

    @Test fun pacoteDeAntesDoReenvioDeEstadoEDescartado() {
        val velho = guest.submitLocal(0, 5)
        host.resetTo(frame = 0, delay = 3, epoch = 1)
        for (f in 0..3) { host.submitLocal(f, 0); if (f < 3) host.inputsFor(f) }
        host.onPacket(velho)
        assertNull(host.inputsFor(3))
        guest.resetTo(frame = 0, delay = 3, epoch = 1)
        host.onPacket(guest.submitLocal(0, 7))
        assertEquals(7, host.inputsFor(3)!!.pads[1])
    }

    @Test fun atrasoInicial() {
        assertEquals(3, DelayPolicy.initial(60.0, 10.0, 60.0))
        assertEquals(10, DelayPolicy.initial(1000.0, 0.0, 60.0))
        assertEquals(2, DelayPolicy.initial(0.0, 0.0, 60.0))
    }
}
