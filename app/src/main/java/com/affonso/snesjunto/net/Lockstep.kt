package com.affonso.snesjunto.net

import com.affonso.snesjunto.core.FrameInputs
import com.affonso.snesjunto.core.InputSource
import java.nio.ByteBuffer

/**
 * Sincronia por atraso fixo, com um fluxo de comandos por controle (0..3; 0 = host). O comando
 * lido no quadro `f` vale em `f + atraso` em todos os aparelhos e nenhum quadro roda sem o comando
 * de todos os controles ativos.
 *
 * Estrela: o convidado só fala com o host (par 0) e manda o próprio fluxo. O host manda a cada
 * convidado `j` (par `j`, controle `j`) o próprio fluxo e os dos outros convidados, assim que
 * chegam, sem esperar o quadro fechar. Cada destino tem o seu "confirmado até" por fluxo e cada
 * pacote repete o que o destino ainda não confirmou, então perda, duplicação e reordenação não
 * alteram o resultado.
 *
 * Pacote: tipo(1)=2 época(1) n(1) e, para cada fluxo ativo,
 * controle(1) confirmado(4) início(4) quantidade(1) máscaras(2 cada).
 * "Confirmado" é até onde quem envia já recebeu daquele fluxo.
 */
class Lockstep(private val me: Int, private val isHost: Boolean, delay: Int) : InputSource {
    private val streams = Array(PLAYERS) { HashMap<Int, Int>() }
    private val next = IntArray(PLAYERS)                       // por fluxo: primeiro quadro ainda sem comando
    private val kept = IntArray(PLAYERS)                       // por fluxo: primeiro quadro ainda guardado
    private val acked = Array(PLAYERS) { IntArray(PLAYERS) }   // [destino][fluxo]: primeiro quadro não confirmado
    private val leaveAt = IntArray(PLAYERS)
    private var active = 0                                     // bits dos controles ativos
    private var epoch = 0
    private var lastMask = 0
    private var pauseAt = Int.MAX_VALUE
    private var delay = delay
    private var pendingDelay = delay
    private var pendingDelayAt = Int.MAX_VALUE

    init {
        require(me in 0 until PLAYERS && (me == 0) == isHost)
        resetTo(0, delay, 0, setOf(0, 1, me))
    }

    /** Recomeça em [frame]. Os [delay] primeiros quadros valem 0. Controles fora de [active] valem 0. */
    @Synchronized fun resetTo(frame: Int, delay: Int, epoch: Int, active: Set<Int>) {
        val start = frame + delay
        this.active = 1 shl me
        for (p in active) if (p in 0 until PLAYERS) this.active = this.active or (1 shl p)
        for (p in 0 until PLAYERS) {
            streams[p].clear()
            if (isActive(p)) for (f in frame until start) streams[p][f] = 0
            next[p] = start; kept[p] = frame; leaveAt[p] = Int.MAX_VALUE
            acked[p].fill(start)
        }
        this.delay = delay; this.epoch = epoch and 0xFF
        lastMask = 0; pauseAt = Int.MAX_VALUE; pendingDelayAt = Int.MAX_VALUE
    }

    @Synchronized fun scheduleDelay(newDelay: Int, atFrame: Int) { pendingDelay = newDelay; pendingDelayAt = atFrame }
    @Synchronized fun schedulePause(atFrame: Int) { pauseAt = minOf(pauseAt, atFrame) }
    @Synchronized fun clearPause() { pauseAt = Int.MAX_VALUE }

    /** A partir de [atFrame] o controle [player] vale 0 e deixa de ser esperado. */
    @Synchronized fun scheduleLeave(player: Int, atFrame: Int) {
        if (player in 0 until PLAYERS && player != me) leaveAt[player] = minOf(leaveAt[player], atFrame)
    }

    /** Primeiro quadro ainda sem comando do controle [player]. */
    @Synchronized fun received(player: Int): Int = next[player]

    /** Registra o comando lido em [frame]. Chamar uma vez por quadro. */
    @Synchronized fun submitLocal(frame: Int, mask: Int) {
        if (frame >= pendingDelayAt) { delay = maxOf(delay, pendingDelay); pendingDelayAt = Int.MAX_VALUE }
        val mine = streams[me]
        while (next[me] < frame + delay) mine[next[me]++] = lastMask
        lastMask = mask and MASK
        if (next[me] == frame + delay) mine[next[me]++] = lastMask
    }

    /** O que falta [peer] confirmar, mais o que já recebi de cada fluxo. */
    @Synchronized fun packetFor(peer: Int): ByteArray {
        val starts = IntArray(PLAYERS); val counts = IntArray(PLAYERS)
        var n = 0; var size = HEADER
        for (p in 0 until PLAYERS) {
            if (!isActive(p)) continue
            n++
            if (sendsTo(peer, p)) {
                starts[p] = maxOf(acked[peer][p], kept[p])
                counts[p] = (next[p] - starts[p]).coerceIn(0, MAX_INPUTS)
            } else starts[p] = next[p]
            size += ENTRY + counts[p] * 2
        }
        val out = ByteBuffer.allocate(size)
        out.put(TYPE).put(epoch.toByte()).put(n.toByte())
        for (p in 0 until PLAYERS) {
            if (!isActive(p)) continue
            out.put(p.toByte()).putInt(next[p]).putInt(starts[p]).put(counts[p].toByte())
            for (f in starts[p] until starts[p] + counts[p]) out.putShort(streams[p].getValue(f).toShort())
        }
        return out.array()
    }

    @Synchronized fun onPacket(from: Int, data: ByteArray) {
        if (from !in 0 until PLAYERS || data.size < HEADER) return
        val p = ByteBuffer.wrap(data)
        if (p.get() != TYPE || p.get() != epoch.toByte()) return
        val n = p.get().toInt()
        if (n !in 0..PLAYERS) return
        val entries = ArrayList<Entry>(n)
        var seen = 0
        repeat(n) {
            if (p.remaining() < ENTRY) return
            val player = p.get().toInt(); val confirmed = p.getInt(); val start = p.getInt(); val count = p.get().toInt()
            if (player !in 0 until PLAYERS || (seen and (1 shl player)) != 0) return
            if (count !in 0..MAX_INPUTS || p.remaining() < count * 2 || start < 0) return
            seen = seen or (1 shl player)
            entries.add(Entry(player, confirmed, start, IntArray(count) { p.getShort().toInt() and MASK }))
        }
        if (p.hasRemaining()) return
        for (e in entries) {
            if (!isActive(e.player)) continue
            if (sendsTo(from, e.player) && e.confirmed > next[e.player]) return
            if (accepts(from, e.player) && e.masks.isNotEmpty() && e.start > next[e.player]) return
        }
        for (e in entries) {
            val s = e.player
            if (!isActive(s)) continue
            if (sendsTo(from, s)) acked[from][s] = maxOf(acked[from][s], e.confirmed)
            if (accepts(from, s)) for (i in e.masks.indices) if (e.start + i == next[s]) streams[s][next[s]++] = e.masks[i]
        }
    }

    @Synchronized override fun inputsFor(frame: Int): FrameInputs? {
        if (frame >= pauseAt) return null
        val pads = IntArray(PLAYERS)
        for (p in 0 until PLAYERS) if (isActive(p) && frame < leaveAt[p]) pads[p] = streams[p][frame] ?: return null
        for (p in 0 until PLAYERS) forget(p, frame)
        return FrameInputs(pads)
    }

    /** Esquece o que já rodou e todos os destinos daquele fluxo já confirmaram. */
    private fun forget(p: Int, frame: Int) {
        var cut = frame
        for (d in 0 until PLAYERS) if (sendsTo(d, p)) cut = minOf(cut, acked[d][p])
        while (kept[p] < cut) streams[p].remove(kept[p]++)
    }

    private fun isActive(p: Int) = (active and (1 shl p)) != 0

    /** Se mando o fluxo [p] ao par [dest]. */
    private fun sendsTo(dest: Int, p: Int): Boolean = isActive(p) &&
        if (isHost) dest != 0 && dest != p && isActive(dest) && leaveAt[dest] == Int.MAX_VALUE
        else dest == 0 && p == me

    /** Se aceito do par [from] comandos do fluxo [p]: o convidado só do host; o host só o fluxo do próprio convidado. */
    private fun accepts(from: Int, p: Int): Boolean = isActive(p) && p != me &&
        if (isHost) from == p else from == 0

    private class Entry(val player: Int, val confirmed: Int, val start: Int, val masks: IntArray)

    companion object {
        const val TYPE: Byte = 2
        const val PLAYERS = FrameInputs.PADS
        private const val HEADER = 3
        private const val ENTRY = 10
        private const val MAX_INPUTS = 60
        private const val MASK = 0xFFF
    }
}
