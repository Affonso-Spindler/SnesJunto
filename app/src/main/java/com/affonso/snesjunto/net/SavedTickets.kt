package com.affonso.snesjunto.net

import android.content.Context

/**
 * Último ticket de convidado, para voltar à mesma vaga ao entrar de novo com o mesmo código, mesmo com o app reaberto.
 * O app não sabe quando a sala expira: guarda por até [MAX_IDLE_MS] sem uso e descarta quando o servidor nega.
 */
class SavedTickets(private val storage: Storage, private val now: () -> Long) {
    data class Saved(val code: String, val token: String, val slot: Int, val savedAt: Long)

    interface Storage {
        fun read(): Saved?
        fun write(saved: Saved?)
    }

    /** Token a mandar no `join` deste código, ou `null` para entrar como convidado novo. */
    fun tokenFor(code: String): String? = synchronized(this) {
        val s = storage.read() ?: return null
        if (now() - s.savedAt > MAX_IDLE_MS) { storage.write(null); return null }
        s.token.takeIf { s.code == code }
    }

    /** Guarda o ticket devolvido pelo servidor. Com outra vaga, o ticket antigo morreu e é trocado por este. */
    fun joined(ticket: Ticket) = synchronized(this) {
        storage.write(Saved(ticket.code, ticket.token, ticket.slot, now()))
    }

    /** O servidor não conhece mais a sala ou o token. */
    fun notFound(code: String) = synchronized(this) {
        if (storage.read()?.code == code) storage.write(null)
    }

    /** Ainda em uso: adia o descarte por falta de uso. */
    fun touch(code: String) {
        synchronized(this) { storage.read()?.takeIf { it.code == code }?.let { storage.write(it.copy(savedAt = now())) } }
    }

    /** Fim normal da partida ou saída voluntária: entrar de novo é entrar como convidado novo. */
    fun forget() = synchronized(this) { storage.write(null) }

    companion object {
        const val MAX_IDLE_MS = 10 * 60 * 1000L

        fun of(context: Context, now: () -> Long = System::currentTimeMillis) = SavedTickets(Prefs(context), now)
    }

    private class Prefs(context: Context) : Storage {
        private val prefs = context.getSharedPreferences("convite", Context.MODE_PRIVATE)

        override fun read(): Saved? {
            val code = prefs.getString("code", null) ?: return null
            val token = prefs.getString("token", null) ?: return null
            return Saved(code, token, prefs.getInt("slot", 1), prefs.getLong("savedAt", 0))
        }

        override fun write(saved: Saved?) {
            prefs.edit().apply {
                if (saved == null) clear()
                else putString("code", saved.code).putString("token", saved.token).putInt("slot", saved.slot).putLong("savedAt", saved.savedAt)
            }.apply()
        }
    }
}
