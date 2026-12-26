package com.affonso.snesjunto.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SavedTicketsTest {
    private class MemoryStorage : SavedTickets.Storage {
        var saved: SavedTickets.Saved? = null
        override fun read() = saved
        override fun write(saved: SavedTickets.Saved?) { this.saved = saved }
    }

    private var clock = 1_000_000L
    private val storage = MemoryStorage()
    private val tickets = SavedTickets(storage) { clock }

    @Test fun mandaTokenSoParaOMesmoCodigo() {
        tickets.joined(Ticket("K7M4QX", "tok-a", 2, 4))
        assertEquals("tok-a", tickets.tokenFor("K7M4QX"))
        assertNull(tickets.tokenFor("RDPTVE"))
        assertEquals("tok-a", tickets.tokenFor("K7M4QX")) // pedir outro código não apaga
    }

    @Test fun descartaCom404() {
        tickets.joined(Ticket("K7M4QX", "tok-a", 2, 4))
        tickets.notFound("RDPTVE") // outra sala: não mexe
        assertEquals("tok-a", tickets.tokenFor("K7M4QX"))
        tickets.notFound("K7M4QX")
        assertNull(tickets.tokenFor("K7M4QX"))
        assertNull(storage.saved)
    }

    @Test fun descartaComOutraVaga() {
        tickets.joined(Ticket("K7M4QX", "tok-a", 2, 4))
        tickets.joined(Ticket("K7M4QX", "tok-b", 3, 4)) // a vaga 2 foi liberada e ocupada
        assertEquals("tok-b", tickets.tokenFor("K7M4QX"))
        assertEquals(3, storage.saved?.slot)
    }

    @Test fun apagaAoEncerrar() {
        tickets.joined(Ticket("K7M4QX", "tok-a", 1, 2))
        tickets.forget() // `Ended`
        assertNull(tickets.tokenFor("K7M4QX"))
    }

    @Test fun apagaNaSaidaVoluntaria() {
        tickets.joined(Ticket("K7M4QX", "tok-a", 1, 4))
        tickets.forget() // `Bye`
        assertNull(storage.saved)
        assertNull(tickets.tokenFor("K7M4QX"))
    }

    @Test fun guardaSoOUltimo() {
        tickets.joined(Ticket("K7M4QX", "tok-a", 1, 4))
        tickets.joined(Ticket("RDPTVE", "tok-b", 2, 4))
        assertNull(tickets.tokenFor("K7M4QX"))
        assertEquals("tok-b", tickets.tokenFor("RDPTVE"))
    }

    @Test fun descartaDepoisDe10MinutosSemUso() {
        tickets.joined(Ticket("K7M4QX", "tok-a", 1, 4))
        clock += SavedTickets.MAX_IDLE_MS - 1
        tickets.touch("K7M4QX") // partida ainda rodando
        clock += SavedTickets.MAX_IDLE_MS
        assertEquals("tok-a", tickets.tokenFor("K7M4QX"))
        clock += SavedTickets.MAX_IDLE_MS + 1
        assertNull(tickets.tokenFor("K7M4QX"))
        assertNull(storage.saved)
    }
}
