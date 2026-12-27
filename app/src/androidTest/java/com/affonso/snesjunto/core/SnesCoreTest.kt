package com.affonso.snesjunto.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class SnesCoreTest {
    private val rom = TestRom.build()

    @After fun descarrega() = SnesCore.unload()

    @Test fun carregaRomDeTeste() {
        assertTrue(SnesCore.load(rom))
        assertEquals(60.0988, SnesCore.fps(), 0.01)
        assertEquals(2048, SnesCore.sram().size)
        assertTrue(SnesCore.coreVersion().contains("af870e0"))
    }

    @Test fun recusaRomVazia() = assertFalse(SnesCore.load(ByteArray(0)))

    @Test fun mesmosComandosMesmoHash() {
        fun partida(): List<Long> {
            assertTrue(SnesCore.load(rom))
            val r = Random(42)
            val hashes = ArrayList<Long>()
            for (f in 1..10_000) {
                SnesCore.runFrame(r.nextInt(0x1000), r.nextInt(0x1000), 0, 0)
                if (f % 300 == 0) hashes.add(SnesCore.stateHash())
            }
            SnesCore.unload()
            return hashes
        }
        val primeira = partida()
        assertEquals(33, primeira.toSet().size)
        assertEquals(primeira, partida())
    }

    @Test fun estadoRestauradoSegueIgual() {
        assertTrue(SnesCore.load(rom))
        repeat(500) { SnesCore.runFrame(it and 0xFFF, 1, 0, 0) }
        val estado = SnesCore.saveState()
        fun segue(): Long { for (f in 500 until 1000) SnesCore.runFrame(f and 0xFFF, 1, 0, 0); return SnesCore.stateHash() }
        val esperado = segue()
        assertTrue(SnesCore.loadState(estado))
        assertEquals(esperado, segue())
    }

    /** Na partida online só o host salva; isso não pode mudar o jogo dele. */
    @Test fun salvarNoMeioNaoMudaOJogo() {
        fun roda(salva: Boolean): Long {
            assertTrue(SnesCore.load(rom))
            val r = Random(7)
            for (f in 1..3000) { SnesCore.runFrame(r.nextInt(0x1000), 0, 0, 0); if (salva && f % 97 == 0) SnesCore.saveState() }
            return SnesCore.stateHash().also { SnesCore.unload() }
        }
        assertEquals(roda(false), roda(true))
    }

    @Test fun controle2AlteraEstado() {
        fun roda(p2: Int): Long {
            assertTrue(SnesCore.load(rom))
            repeat(60) { SnesCore.runFrame(0, p2, 0, 0) }
            return SnesCore.stateHash().also { SnesCore.unload() }
        }
        assertNotEquals(roda(0), roda(1))
    }

    private fun comMultitap(multitap: Boolean, p3: Int, p4: Int): Long {
        assertTrue(SnesCore.load(rom))
        SnesCore.setMultitap(multitap)
        repeat(60) { SnesCore.runFrame(0, 0, p3, p4) }
        return SnesCore.stateHash().also { SnesCore.unload() }
    }

    @Test fun controle3e4AlteramEstadoComMultitap() {
        val parado = comMultitap(true, 0, 0)
        assertNotEquals(parado, comMultitap(true, 1, 0))
        assertNotEquals(parado, comMultitap(true, 0, 1))
        assertNotEquals(comMultitap(true, 1, 0), comMultitap(true, 0, 1))
    }

    @Test fun controle3e4IgnoradosSemMultitap() {
        val parado = comMultitap(false, 0, 0)
        assertEquals(parado, comMultitap(false, 1, 0))
        assertEquals(parado, comMultitap(false, 0, 1))
    }

    @Test fun multitapDeterministico() {
        fun partida(): List<Long> {
            assertTrue(SnesCore.load(rom))
            SnesCore.setMultitap(true)
            val r = Random(99)
            val hashes = ArrayList<Long>()
            for (f in 1..10_000) {
                SnesCore.runFrame(r.nextInt(0x1000), r.nextInt(0x1000), r.nextInt(0x1000), r.nextInt(0x1000))
                if (f % 300 == 0) hashes.add(SnesCore.stateHash())
            }
            SnesCore.unload()
            return hashes
        }
        val primeira = partida()
        assertTrue(primeira.toSet().size > 15)
        assertEquals(primeira, partida())
    }

    @Test fun recusaEstadoInvalido() {
        assertTrue(SnesCore.load(rom))
        assertFalse(SnesCore.loadState(ByteArray(16)))
    }
}
