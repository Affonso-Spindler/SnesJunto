package com.affonso.snesjunto.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import org.webrtc.PeerConnection
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Troca de mensagens de conexão com o outro aparelho. */
interface Signal {
    var onText: (String) -> Unit
    fun send(text: String)
    fun close()
}

/** Vaga numa sala: o host tem a vaga 0; os convidados, 1 a 3 (controles 2 a 4). [players] é a capacidade da sala (2 ou 4). */
data class Ticket(val code: String, val token: String, val slot: Int, val players: Int)

class InviteException(message: String, val status: Int = 0) : Exception(message)

/** Separa o WebSocket por par. Para o convidado, há um único par: o host (0). */
interface SignalHub {
    var onPeer: (slot: Int, online: Boolean) -> Unit
    /** Sempre o mesmo [Signal] para a mesma vaga. Fechá-lo só o desliga; o WebSocket continua aberto até [close]. */
    fun peer(slot: Int): Signal
    /** Só host: libera a vaga no servidor e derruba quem estiver nela. */
    fun release(slot: Int)
    fun close()
}

/** Fala com o servidor de convites (pasta `server/`). Com [saved], o convidado volta para a mesma vaga ao entrar de novo. */
class SignalingClient(baseUrl: String, private val saved: SavedTickets? = null) {
    private val base = baseUrl.trimEnd('/')
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()

    suspend fun create(players: Int): Ticket =
        call("/rooms", JSONObject().put("players", players)) { Ticket(it.getString("code"), it.getString("token"), 0, players) }

    suspend fun join(code: String): Ticket {
        val token = saved?.tokenFor(code)
        val ticket = try {
            call("/rooms/$code/join", token?.let { JSONObject().put("token", it) }) {
                Ticket(code, it.getString("token"), it.optInt("slot", 1), it.optInt("players", 2))
            }
        } catch (e: InviteException) {
            if (e.status == 404) saved?.notFound(code)
            throw e
        }
        saved?.joined(ticket)
        return ticket
    }

    private suspend fun <T> call(path: String, body: JSONObject?, read: (JSONObject) -> T): T {
        val bytes = body?.toString()?.toByteArray() ?: ByteArray(0)
        return request(Request.Builder().url(base + path).post(bytes.toRequestBody(JSON)).build(), read)
    }

    suspend fun iceServers(ticket: Ticket): List<PeerConnection.IceServer> = request(authorized(ticket, "ice")) { json ->
        val list = json.getJSONArray("iceServers")
        (0 until list.length()).map { i ->
            val s = list.getJSONObject(i)
            val urls = s.getJSONArray("urls").let { u -> (0 until u.length()).map(u::getString) }
            PeerConnection.IceServer.builder(urls).setUsername(s.optString("username")).setPassword(s.optString("credential")).createIceServer()
        }
    }

    private fun authorized(ticket: Ticket, path: String) =
        Request.Builder().url("$base/rooms/${ticket.code}/$path").header("Authorization", "Bearer ${ticket.token}").build()

    private suspend fun <T> request(request: Request, read: (JSONObject) -> T): T = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { r ->
                when (r.code) {
                    200, 201 -> read(JSONObject(r.body!!.string()))
                    401, 404 -> throw InviteException("Código inválido ou expirado. Peça um novo.", r.code)
                    409 -> throw InviteException("Essa partida já está cheia.", r.code)
                    429 -> throw InviteException("Muitas tentativas. Espere um minuto e tente de novo.", r.code)
                    else -> throw InviteException("O servidor de convites não respondeu. Tente de novo.", r.code)
                }
            }
        } catch (_: IOException) {
            throw InviteException("Sem conexão com o servidor de convites. Confira a internet.")
        } catch (_: JSONException) {
            throw InviteException("O servidor de convites não respondeu. Tente de novo.")
        }
    }

    fun open(ticket: Ticket): SignalHub = RoutedHub(Channel(authorized(ticket, "ws")), isHost = ticket.slot == 0)

    /** WebSocket que se reabre sozinho enquanto não for fechado. */
    private inner class Channel(private val request: Request) : Signal {
        private val timer = Executors.newSingleThreadScheduledExecutor()
        @Volatile private var socket: WebSocket? = null
        @Volatile private var closed = false
        @Volatile override var onText: (String) -> Unit = {}

        init { timer.execute(::connect) }

        private fun connect() {
            if (closed) return
            http.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { if (closed) webSocket.cancel() else socket = webSocket }
                override fun onMessage(webSocket: WebSocket, text: String) = onText(text)
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); retry(webSocket) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = retry(webSocket)
            })
        }

        private fun retry(from: WebSocket) {
            if (socket === from) socket = null
            if (!closed) try { timer.schedule(::connect, 2, TimeUnit.SECONDS) } catch (_: java.util.concurrent.RejectedExecutionException) { }
        }

        override fun send(text: String) { socket?.send(text) }

        override fun close() { closed = true; socket?.close(1000, null); timer.shutdownNow() }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** O código como digitado, sem espaços nem hífens, ou `null` se não tem o formato certo. */
        fun normalize(text: String): String? =
            text.filterNot { it.isWhitespace() || it == '-' }.uppercase().takeIf { Regex("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}").matches(it) }
    }
}

/**
 * Reparte o canal com o servidor entre os pares. O servidor marca o que chega ao host com `from` (e o aviso `peer` com
 * `slot`); o host endereça o que manda com `to`. O convidado só fala com o host, sem marcas.
 */
internal class RoutedHub(private val raw: Signal, private val isHost: Boolean) : SignalHub {
    @Volatile override var onPeer: (slot: Int, online: Boolean) -> Unit = { _, _ -> }
    private val peers = HashMap<Int, PeerSignal>()

    init { raw.onText = ::route }

    private fun route(text: String) {
        val m = try { JSONObject(text) } catch (_: JSONException) { return }
        val type = m.optString("type")
        val slot = if (!isHost) 0 else m.optInt(if (type == "peer") "slot" else "from", -1)
        if (isHost && slot !in 1..3) return
        if (type == "peer") onPeer(slot, m.optBoolean("online"))
        // O aviso `peer` também vai ao par, para quem ainda o lê direto do sinal.
        peer(slot).onText(text)
    }

    override fun peer(slot: Int): Signal = synchronized(peers) { peers.getOrPut(slot) { PeerSignal(slot) } }

    override fun release(slot: Int) { if (isHost) raw.send(JSONObject().put("type", "release").put("slot", slot).toString()) }

    override fun close() { raw.onText = {}; raw.close() }

    private inner class PeerSignal(private val slot: Int) : Signal {
        @Volatile override var onText: (String) -> Unit = {}

        override fun send(text: String) {
            if (!isHost) return raw.send(text)
            val m = try { JSONObject(text) } catch (_: JSONException) { return }
            raw.send(m.put("to", slot).toString())
        }

        override fun close() { onText = {} }
    }
}
