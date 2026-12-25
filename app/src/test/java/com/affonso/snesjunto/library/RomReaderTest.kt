package com.affonso.snesjunto.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RomReaderTest {
    private val rom = ByteArray(0x8000) { (it * 7).toByte() }

    private fun read(name: String, data: ByteArray) = RomReader.read(name, data.inputStream())
    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (n, d) -> z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
    }.toByteArray()

    @Test fun removeCabecalhoDe512() {
        val limpa = read("jogo.sfc", rom)!!
        val comCabecalho = read("JOGO.SMC", ByteArray(512) { 1 } + rom)!!
        assertArrayEquals(rom, limpa)
        assertEquals(RomReader.idOf(limpa), RomReader.idOf(comCabecalho))
        assertEquals(64, RomReader.idOf(limpa).length)
        assertNotEquals(RomReader.idOf(limpa), RomReader.idOf(rom.copyOf().also { it[0] = 99 }))
    }

    @Test fun zipComUmaRom() =
        assertArrayEquals(rom, read("jogo.zip", zip("leia.txt" to byteArrayOf(1), "pasta/jogo.sfc" to rom)))

    @Test fun zipComDuasRomsDevolveNull() = assertNull(read("j.zip", zip("a.sfc" to rom, "b.smc" to rom)))
    @Test fun zipVazioDevolveNull() = assertNull(read("j.zip", zip()))
    @Test fun zipCorrompidoDevolveNull() {
        val z = zip("a.sfc" to ByteArray(0x8000) { (it * it + it / 3).toByte() })
        assertNull(read("j.zip", z.copyOf(z.size / 2)))
        assertNull(read("j.zip", z.also { it[z.size / 2] = (it[z.size / 2] + 1).toByte() }))
        assertNull(read("j.zip", ByteArray(100) { 5 }))
    }
    @Test fun maiorQue8MBDevolveNull() {
        assertNull(read("j.sfc", ByteArray(8 * 1024 * 1024 + 1024)))
        assertNull(read("j.zip", zip("a.sfc" to ByteArray(8 * 1024 * 1024 + 1024))))
    }
    @Test fun menorQue32KBDevolveNull() = assertNull(read("j.sfc", ByteArray(100)))
    @Test fun extensaoDesconhecidaDevolveNull() = assertNull(read("foto.jpg", rom))
}
