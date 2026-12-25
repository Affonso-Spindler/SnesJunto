package com.affonso.snesjunto.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojisTest {
    @Test fun sorteiaDaListaSemRepetirOAnterior() {
        for (lista in listOf(Emojis.FRIENDLY, Emojis.TEASE)) {
            var ultimo: String? = null
            val vistos = HashSet<String>()
            repeat(500) {
                val e = Emojis.pick(lista, ultimo)
                assertTrue(e in lista); assertNotEquals(ultimo, e)
                ultimo = e; vistos.add(e)
            }
            assertEquals(lista.toSet(), vistos)
        }
    }

    @Test fun amigavelEProvocacaoNaoSeMisturam() = assertTrue((Emojis.FRIENDLY intersect Emojis.TEASE.toSet()).isEmpty())
}
