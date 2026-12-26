package com.affonso.snesjunto.net

/** O convite em forma de link, que abre o app já na partida. */
object InviteLink {
    private val TAGS = Regex("(?:\\s*(?:\\([^()]*\\)|\\[[^\\[\\]]*]))+\\s*$")
    private val FORMAT = Regex("(?:snesjunto://entrar|https?://[^/?#]+/j)/([^/?#]+)/?(?:[?#].*)?")

    fun url(server: String, code: String) = "${server.trimEnd('/')}/j/$code"

    /** Texto para o mensageiro; os asteriscos viram negrito no WhatsApp. */
    fun message(server: String, code: String, game: String) =
        "🎮 *Bora jogar ${title(game)}?*\nToque para entrar no SnesJunto\n\nCódigo: ${code.chunked(3).joinToString(" ")}\n${url(server, code)}"

    /** Nome do jogo sem as marcas do arquivo no fim, como "(USA)" e "[!]". */
    fun title(name: String) = name.replace(TAGS, "").ifBlank { name }

    /** O código dentro do link, ou `null` se não é um convite. */
    fun code(link: String?): String? = link?.let(FORMAT::matchEntire)?.let { SignalingClient.normalize(it.groupValues[1]) }
}
