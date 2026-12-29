package com.affonso.snesjunto.input

/**
 * Qual controle está mesmo em uso. Alguns celulares têm peças, como o leitor de digital, que o
 * Android apresenta como controle: por isso estar conectado não basta, é preciso ter mandado um
 * comando. Usar só na thread principal.
 */
class PadUse {
    private var current: Int? = null
    val inUse get() = current != null

    fun onInput(deviceId: Int) { current = deviceId }

    fun onTouch() { current = null }

    /** O controle sumiu ou foi desligado nas configurações. Devolve se era o que estava em uso. */
    fun onGone(deviceId: Int): Boolean = (current == deviceId).also { if (it) current = null }
}

private val FINGERPRINT = Regex("""^uinput-|fingerprint|goodix|\bfpc|(^|[-_ ])fp([-_ ]|$)""", RegexOption.IGNORE_CASE)

/** Nomes usados por leitores de digital que se apresentam como controle. */
fun isFingerprintReader(name: String) = FINGERPRINT.containsMatchIn(name)
