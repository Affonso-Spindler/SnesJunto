package com.affonso.snesjunto.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class EmulationLoopTest {
    private val quadros = AtomicInteger()
    private var loop: EmulationLoop? = null

    private fun inicia(source: InputSource, onFrame: (Int) -> Unit = {}) = EmulationLoop(source) {
        quadros.incrementAndGet(); onFrame(it)
    }.also { l ->
        loop = l
        l.start()
        assertTrue(l.onCoreThread { SnesCore.load(TestRom.build()) })
    }

    @After fun fecha() { loop?.run { onCoreThread { SnesCore.unload() }; stop() } }

    @Test fun ritmo() {
        val fim = CountDownLatch(1)
        var t0 = 0L; var t1 = 0L
        val l = inicia({ FrameInputs(intArrayOf(0, 0, 0, 0)) }) {
            if (it == 30) t0 = System.nanoTime()
            if (it == 150) { t1 = System.nanoTime(); fim.countDown() }
        }
        l.resume()
        assertTrue(fim.await(10, TimeUnit.SECONDS))
        assertEquals(2.0, (t1 - t0) / 1e9, 0.2)
    }

    @Test fun esperaQuandoSemEntrada() {
        val l = inicia({ if (it < 5) FrameInputs(intArrayOf(0, 0, 0, 0)) else null })
        l.resume()
        Thread.sleep(400)
        assertEquals(5, quadros.get())
    }

    @Test fun pausaParaEContinuaAtendendoTarefas() {
        val l = inicia({ FrameInputs(intArrayOf(0, 0, 0, 0)) })
        l.resume(); Thread.sleep(200); l.pause()
        val parado = l.onCoreThread { quadros.get() }
        Thread.sleep(200)
        assertEquals(parado, quadros.get())
        assertTrue(parado > 0)
    }

    @Test fun entregaImagem() {
        val l = inicia({ FrameInputs(intArrayOf(Buttons16, 0, 0, 0)) })
        l.resume(); Thread.sleep(300)
        val buf = ByteBuffer.allocateDirect(SnesCore.FRAME_BYTES)
        val tam = SnesCore.copyFrame(buf)
        assertEquals(256, tam ushr 16)
        assertTrue((tam and 0xFFFF) in 224..239)
    }

    private companion object { const val Buttons16 = 0x001 }
}
