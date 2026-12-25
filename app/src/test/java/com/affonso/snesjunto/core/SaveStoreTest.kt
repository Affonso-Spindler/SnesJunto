package com.affonso.snesjunto.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SaveStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { SaveStore(tmp.root) }

    @Test fun idaEVolta() {
        assertNull(store.readSram("jogo"))
        store.writeSram("jogo", byteArrayOf(1, 2, 3))
        store.writeQuick("jogo", byteArrayOf(9))
        assertArrayEquals(byteArrayOf(1, 2, 3), store.readSram("jogo"))
        assertArrayEquals(byteArrayOf(9), store.readQuick("jogo"))
        assertNull(store.readSram("outro"))
    }

    @Test fun gravacaoInterrompidaMantemOSaveAnterior() {
        store.writeSram("jogo", byteArrayOf(1, 2, 3))
        File(tmp.root, "jogo.srm.tmp").mkdirs() // impede a gravação do temporário
        assertThrows(IOException::class.java) { store.writeSram("jogo", byteArrayOf(4)) }
        assertArrayEquals(byteArrayOf(1, 2, 3), store.readSram("jogo"))
    }

    @Test fun autoSaverSoGravaQuandoMuda() {
        var sram = byteArrayOf(0, 0)
        val gravados = ArrayList<ByteArray>()
        val saver = AutoSaver({ sram }, { gravados.add(it) }, everyFrames = 300)
        saver.start()
        for (f in 1..600) saver.tick(f)
        assertEquals(0, gravados.size)
        sram = byteArrayOf(5, 0)
        for (f in 601..899) saver.tick(f)
        assertEquals(0, gravados.size)
        saver.tick(900); saver.tick(1200)
        assertEquals(1, gravados.size)
        sram = byteArrayOf(6, 0)
        saver.flush(); saver.flush()
        assertEquals(2, gravados.size)
        assertArrayEquals(byteArrayOf(6, 0), gravados[1])
    }

    @Test fun autoSaverTentaDeNovoSeAGravacaoFalhar() {
        var falhar = true
        var gravou = 0
        var sram = byteArrayOf(0)
        val saver = AutoSaver({ sram }, { if (falhar) throw IOException("cheio") else gravou++ })
        saver.start()
        sram = byteArrayOf(1)
        saver.flush()
        falhar = false
        saver.flush()
        assertEquals(1, gravou)
    }
}
