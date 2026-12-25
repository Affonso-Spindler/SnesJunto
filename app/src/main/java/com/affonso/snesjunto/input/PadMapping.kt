package com.affonso.snesjunto.input

/** Mapeamento tecla → botão guardado como texto `tecla:botão,...`. */
object PadMapping {
    fun format(mapping: Map<Int, Int>) = mapping.entries.joinToString(",") { "${it.key}:${it.value}" }

    fun parse(text: String): Map<Int, Int>? = try {
        text.split(",").associate { pair -> pair.split(":").let { it[0].toInt() to it[1].toInt() } }
    } catch (_: RuntimeException) {
        null
    }

    /** Cada botão do SNES fica com uma única tecla. */
    fun assign(mapping: Map<Int, Int>, keyCode: Int, button: Int) =
        mapping.filterValues { it != button } + (keyCode to button)
}
