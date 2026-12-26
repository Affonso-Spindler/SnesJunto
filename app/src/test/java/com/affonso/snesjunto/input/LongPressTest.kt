package com.affonso.snesjunto.input

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LongPressTest {
    private val feitos = ArrayList<String>()
    private fun TestScope.novo() = LongPress(this, { feitos.add("curto $it") }, { feitos.add("longo $it") })

    @Test fun soltarAntesDoPrazoEhCurto() = runTest {
        val p = novo()
        p.press(Shortcut.SAVE); advanceTimeBy(1400); assertEquals(emptyList<String>(), feitos)
        p.release(Shortcut.SAVE); advanceTimeBy(5000)
        assertEquals(listOf("curto SAVE"), feitos)
    }

    @Test fun segurarDisparaSozinhoESoltarNaoFazMaisNada() = runTest {
        val p = novo()
        p.press(Shortcut.LOAD); advanceTimeBy(1501)
        assertEquals(listOf("longo LOAD"), feitos)
        p.release(Shortcut.LOAD); advanceTimeBy(5000)
        assertEquals(listOf("longo LOAD"), feitos)
    }

    @Test fun osDoisBotoesSaoIndependentes() = runTest {
        val p = novo()
        p.press(Shortcut.SAVE); advanceTimeBy(300); p.press(Shortcut.LOAD); p.release(Shortcut.LOAD); advanceTimeBy(1300)
        assertEquals(listOf("curto LOAD", "longo SAVE"), feitos)
    }

    @Test fun limparCancelaOQueEstavaApertado() = runTest {
        val p = novo()
        p.press(Shortcut.SAVE); p.clear(); advanceTimeBy(5000); p.release(Shortcut.SAVE)
        assertEquals(emptyList<String>(), feitos)
    }
}
