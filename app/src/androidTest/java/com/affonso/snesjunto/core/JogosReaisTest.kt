package com.affonso.snesjunto.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.affonso.snesjunto.library.RomReader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/** Opcional: usa as ROMs do próprio usuário copiadas para /data/local/tmp/roms. Sem elas, é ignorado. */
@RunWith(AndroidJUnit4::class)
class JogosReaisTest {
    @After fun descarrega() = SnesCore.unload()

    @Test fun mesmaPartidaDaOMesmoResultado() {
        val roms = File("/data/local/tmp/roms").listFiles().orEmpty()
        assumeTrue(roms.isNotEmpty())
        for (file in roms) {
            val rom = file.inputStream().use { RomReader.read(file.name, it) }!!
            val inicial = run { assertTrue(file.name, SnesCore.load(rom)); SnesCore.saveState() }
            fun partida(salva: Boolean): List<Long> {
                assertTrue(SnesCore.load(rom))
                assertTrue(SnesCore.loadState(inicial))
                val r = Random(1)
                var p1 = 0; var p2 = 0
                return (1..6000).mapNotNull { f ->
                    if (f % 6 == 0) { p1 = 1 shl r.nextInt(12); p2 = 1 shl r.nextInt(12) }
                    SnesCore.runFrame(p1, p2, 0, 0)
                    if (salva && f % 97 == 0) SnesCore.saveState() // como o host salvando na partida online
                    if (f % 300 == 0) SnesCore.stateHash() else null
                }
            }
            val a = partida(false)
            assertEquals(file.name, a, partida(true))
            assertTrue("${file.name} parado", a.toSet().size > 15)
            println("${file.name}: ok, estado de ${inicial.size} bytes, ${SnesCore.fps()} fps")
        }
    }

    /** Com o multitap ligado, o Super Bomberman lê o controle 3 (o menu passa a oferecer 4 jogadores). */
    @Test fun superBombermanLeOControle3ComMultitap() {
        val roms = File("/data/local/tmp/roms").listFiles().orEmpty().filter { it.name.contains("bomberman", ignoreCase = true) }
        assumeTrue(roms.isNotEmpty())
        for (file in roms) {
            val rom = file.inputStream().use { RomReader.read(file.name, it) }!!
            fun partida(multitap: Boolean, comP3: Boolean): Long {
                assertTrue(file.name, SnesCore.load(rom))
                SnesCore.setMultitap(multitap)
                val r = Random(3)
                var p3 = 0
                for (f in 1..3000) {
                    if (f % 6 == 0) p3 = if (comP3) 1 shl r.nextInt(12) else 0
                    SnesCore.runFrame(if (f % 120 < 5) START else 0, 0, p3, 0)
                }
                return SnesCore.stateHash()
            }
            assertNotEquals(file.name, partida(true, false), partida(true, true))
            assertEquals(file.name, partida(false, false), partida(false, true))
        }
    }

    private companion object { const val START = 1 shl 3 }
}
