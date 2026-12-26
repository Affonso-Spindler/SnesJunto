package com.affonso.snesjunto.net

import org.junit.Assert.assertEquals
import org.junit.Test

class DelayPolicyTest {
    @Test fun umConvidadoDaOMesmoValorDaFormulaDeDoisJogadores() {
        for ((rtt, jitter) in listOf(60.0 to 10.0, 1000.0 to 0.0, 0.0 to 0.0, 130.0 to 25.0, 45.0 to 3.0))
            assertEquals(DelayPolicy.initial(rtt, jitter, 60.0), DelayPolicy.initial(listOf(Rtt(rtt, jitter)), 60.0))
    }

    @Test fun usaOsDoisPioresEAMaiorVariacao() {
        // (100 + 80) / 2 + 2 · 10 = 110 ms → 6,6 quadros → 7
        assertEquals(7, DelayPolicy.initial(listOf(Rtt(20.0, 10.0), Rtt(100.0, 2.0), Rtt(80.0, 0.0)), 60.0))
    }

    @Test fun ficaEntreOMinimoEOMaximo() {
        assertEquals(DelayPolicy.MIN, DelayPolicy.initial(listOf(Rtt(1.0, 0.0), Rtt(1.0, 0.0)), 60.0))
        assertEquals(DelayPolicy.MAX, DelayPolicy.initial(listOf(Rtt(900.0, 0.0), Rtt(900.0, 0.0)), 60.0))
        assertEquals(DelayPolicy.MIN, DelayPolicy.initial(emptyList(), 60.0))
    }
}
