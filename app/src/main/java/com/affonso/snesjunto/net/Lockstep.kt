package com.affonso.snesjunto.net

import com.affonso.snesjunto.core.FrameInputs
import com.affonso.snesjunto.core.InputSource
import java.nio.ByteBuffer

/**
 * Sincronia por atraso fixo. O comando lido no quadro `f` vale em `f + atraso` nos dois lados e
 * nenhum quadro roda sem os dois comandos. Cada pacote repete o que o outro lado ainda não
 * confirmou, então perda, duplicação e reordenação não alteram o resultado.
 *
 * Pacote: tipo(1) época(1) confirmado(4) início(4) quantidade(1) máscaras(2 cada).
 */
class Lockstep(private val isHost: Boolean, delay: Int) : InputSource {
    private val local = HashMap<Int, Int>()
    private val remote = HashMap<Int, Int>()
    private var epoch = 0
    private var nextLocal = 0      // primeiro quadro ainda sem comando local
    private var nextRemote = 0     // primeiro quadro ainda sem comando remoto
    private var firstUnacked = 0
    private var lastMask = 0
    private var pauseAt = Int.MAX_VALUE
    private var delay = delay
    private var pendingDelay = delay
    private var pendingDelayAt = Int.MAX_VALUE

    init { resetTo(0, delay, 0) }

    @Synchronized fun resetTo(frame: Int, delay: Int, epoch: Int) {
        local.clear(); remote.clear()
        for (f in frame until frame + delay) { local[f] = 0; remote[f] = 0 }
        nextLocal = frame + delay; nextRemote = nextLocal; firstUnacked = nextLocal
        this.delay = delay; this.epoch = epoch and 0xFF
        lastMask = 0; pauseAt = Int.MAX_VALUE; pendingDelayAt = Int.MAX_VALUE
    }

    @Synchronized fun scheduleDelay(newDelay: Int, atFrame: Int) { pendingDelay = newDelay; pendingDelayAt = atFrame }
    @Synchronized fun schedulePause(atFrame: Int) { pauseAt = minOf(pauseAt, atFrame) }
    @Synchronized fun clearPause() { pauseAt = Int.MAX_VALUE }

    /** Registra o comando lido em [frame] e devolve o pacote a enviar. Chamar uma vez por quadro. */
    @Synchronized fun submitLocal(frame: Int, mask: Int): ByteArray {
        if (frame >= pendingDelayAt) { delay = maxOf(delay, pendingDelay); pendingDelayAt = Int.MAX_VALUE }
        while (nextLocal < frame + delay) local[nextLocal++] = lastMask
        lastMask = mask and 0xFFF
        if (nextLocal == frame + delay) local[nextLocal++] = lastMask
        return resend()
    }

    @Synchronized fun resend(): ByteArray {
        val count = (nextLocal - firstUnacked).coerceAtMost(MAX_INPUTS)
        val out = ByteBuffer.allocate(HEADER + count * 2)
        out.put(TYPE).put(epoch.toByte()).putInt(nextRemote).putInt(firstUnacked).put(count.toByte())
        for (f in firstUnacked until firstUnacked + count) out.putShort(local.getValue(f).toShort())
        return out.array()
    }

    @Synchronized fun onPacket(data: ByteArray) {
        if (data.size < HEADER) return
        val p = ByteBuffer.wrap(data)
        if (p.get() != TYPE || p.get() != epoch.toByte()) return
        val ack = p.getInt(); val start = p.getInt(); val count = p.get().toInt()
        if (count !in 0..MAX_INPUTS || data.size != HEADER + count * 2) return
        if (ack > nextLocal || start < 0 || start > nextRemote) return
        for (f in start until start + count) {
            val mask = p.getShort().toInt() and 0xFFF
            if (f == nextRemote) { remote[f] = mask; nextRemote++ }
        }
        firstUnacked = maxOf(firstUnacked, ack)
    }

    @Synchronized override fun inputsFor(frame: Int): FrameInputs? {
        if (frame >= pauseAt) return null
        val mine = local[frame] ?: return null
        val theirs = remote[frame] ?: return null
        // Só depois de confirmado o comando local pode ser esquecido.
        remote.remove(frame - 1)
        local.keys.removeAll { it < frame && it < firstUnacked }
        return FrameInputs(if (isHost) intArrayOf(mine, theirs, 0, 0) else intArrayOf(theirs, mine, 0, 0))
    }

    companion object {
        const val TYPE: Byte = 1
        private const val HEADER = 11
        private const val MAX_INPUTS = 60
    }
}
