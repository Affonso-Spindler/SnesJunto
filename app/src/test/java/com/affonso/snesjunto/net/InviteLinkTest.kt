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

    @Test fun `a mensagem termina no link e nao mostra a regiao do arquivo`() {
        assertEquals(
            "🎮 *Bora jogar Super Bomberman 5?*\nToque para entrar no SnesJunto\n\nCódigo: RDP TVE\nhttps://a.b/j/RDPTVE",
            InviteLink.message("https://a.b", "RDPTVE", "Super Bomberman 5 (J)"),
        )
    }

    @Test fun `a mensagem da sala de ate 4 avisa quantos cabem`() {
        assertEquals(
            "🎮 *Bora jogar Super Bomberman 5?*\nAté 4 jogadores. Toque para entrar no SnesJunto\n\nCódigo: RDP TVE\nhttps://a.b/j/RDPTVE",
            InviteLink.message("https://a.b", "RDPTVE", "Super Bomberman 5 (J)", players = 4),
        )
    }

    @Test fun `limpa so as marcas do fim do nome`() {
        assertEquals("Super Soccer", InviteLink.title("Super Soccer (USA) (Arcade) [!]"))
        assertEquals("Jogo (Teste) 2", InviteLink.title("Jogo (Teste) 2"))
        assertEquals("(Hack)", InviteLink.title("(Hack)"))
    }

    @Test fun `recusa o que nao e convite`() {
        for (link in listOf(null, "", "https://a.b/", "https://a.b/j/", "https://a.b/j/K7M4Q0", "https://a.b/rooms/K7M4QX", "https://a.b/j/../../K7M4QXX"))
            assertNull(link, InviteLink.code(link))
    }
}
