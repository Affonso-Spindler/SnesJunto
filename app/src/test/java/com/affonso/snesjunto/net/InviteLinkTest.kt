package com.affonso.snesjunto.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteLinkTest {
    @Test fun `o link criado leva de volta ao mesmo codigo`() {
        val link = InviteLink.url("https://convites.exemplo/", "K7M4QX")
        assertEquals("https://convites.exemplo/j/K7M4QX", link)
        assertEquals("K7M4QX", InviteLink.code(link))
    }

    @Test fun `aceita o botao da pagina e enfeites que os mensageiros colocam`() {
        for (link in listOf("snesjunto://entrar/K7M4QX", "https://a.b/j/k7m4qx/", "https://a.b/j/K7M4QX?utm_source=x", "https://a.b/j/K7M4QX#y"))
            assertEquals(link, "K7M4QX", InviteLink.code(link))
    }

    @Test fun `recusa o que nao e convite`() {
        for (link in listOf(null, "", "https://a.b/", "https://a.b/j/", "https://a.b/j/K7M4Q0", "https://a.b/rooms/K7M4QX", "https://a.b/j/../../K7M4QXX"))
            assertNull(link, InviteLink.code(link))
    }
}
