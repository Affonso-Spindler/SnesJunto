package com.affonso.snesjunto.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

data class Ticket(val code: String, val token: String)

class InviteException(message: String) : Exception(message)

/** Fala com o servidor de convites (pasta `server/`). */
class SignalingClient(baseUrl: String) {
    private val base = baseUrl.trimEnd('/')
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()

    suspend fun create(): Ticket = call("/rooms") { Ticket(it.getString("code"), it.getString("token")) }

    suspend fun join(code: String): Ticket = call("/rooms/$code/join") { Ticket(code, it.getString("token")) }

    private suspend fun <T> call(path: String, read: (JSONObject) -> T): T =
        request(Request.Builder().url(base + path).post(ByteArray(0).toRequestBody()).build(), read)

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
                    401, 404 -> throw InviteException("Código inválido ou expirado. Peça um novo.")
                    409 -> throw InviteException("Essa partida já tem dois jogadores.")
                    429 -> throw InviteException("Muitas tentativas. Espere um minuto e tente de novo.")
                    else -> throw InviteException("O servidor de convites não respondeu. Tente de novo.")
                }
            }
        } catch (_: IOException) {
            throw InviteException("Sem conexão com o servidor de convites. Confira a internet.")
        } catch (_: JSONException) {
            throw InviteException("O servidor de convites não respondeu. Tente de novo.")
        }
    }

    fun open(ticket: Ticket): Signal = Channel(authorized(ticket, "ws"))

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
        /** O código como digitado, sem espaços nem hífens, ou `null` se não tem o formato certo. */
        fun normalize(text: String): String? =
            text.filterNot { it.isWhitespace() || it == '-' }.uppercase().takeIf { Regex("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}").matches(it) }
    }
}
