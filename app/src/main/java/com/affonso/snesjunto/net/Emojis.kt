package com.affonso.snesjunto.net

/** Emojis da partida online. Só entram os que o Android 10 já sabe desenhar. */
object Emojis {
    val FRIENDLY = listOf("😀", "😄", "👍", "👏", "🤝", "🎉", "🙌", "😎", "🤗", "💪", "🥳", "💚")
    val TEASE = listOf("😜", "😝", "🤪", "😏", "😈", "🤡", "🥱", "🐔", "💩", "👎", "🤣", "🐢", "💣")

    /** Sorteia um emoji diferente do [last], para cada aperto mudar algo na tela. */
    fun pick(from: List<String>, last: String?): String = from.filter { it != last }.random()

    fun isKnown(emoji: String) = emoji in FRIENDLY || emoji in TEASE
}
