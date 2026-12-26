package com.affonso.snesjunto.net

/** O convite em forma de link, que abre o app já na partida. */
object InviteLink {
    private val FORMAT = Regex("(?:snesjunto://entrar|https?://[^/?#]+/j)/([^/?#]+)/?(?:[?#].*)?")

    fun url(server: String, code: String) = "${server.trimEnd('/')}/j/$code"

    /** O código dentro do link, ou `null` se não é um convite. */
    fun code(link: String?): String? = link?.let(FORMAT::matchEntire)?.let { SignalingClient.normalize(it.groupValues[1]) }
}
