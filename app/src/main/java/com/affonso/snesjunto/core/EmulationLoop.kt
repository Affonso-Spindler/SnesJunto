package com.affonso.snesjunto.core

import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

/**
 * Dona da única thread que toca o núcleo. Nasce pausada; [onFrame] recebe o total de quadros
 * já executados e roda nessa mesma thread.
 */
class EmulationLoop(@Volatile var source: InputSource, private val onFrame: (Int) -> Unit) {
    private val tasks = LinkedBlockingQueue<Runnable>()
    private val thread = Thread(::run, "emulacao")
    @Volatile private var paused = true
    @Volatile private var stopped = false

    /** Próximo quadro a executar. Só pode ser alterado dentro de [onCoreThread]. */
    var frame = 0

    fun start() { thread.priority = Thread.MAX_PRIORITY; thread.start() }
    fun resume() { paused = false; tasks.offer {} }
    fun pause() { paused = true }
    fun stop() { stopped = true; tasks.offer {}; if (Thread.currentThread() !== thread) thread.join() }

    fun <T> onCoreThread(block: () -> T): T {
        if (Thread.currentThread() === thread) return block()
        check(!stopped) { "laço encerrado" }
        val task = FutureTask(block)
        tasks.offer(task)
        try { return task.get() } catch (e: ExecutionException) { throw e.cause ?: e }
    }

    /** Agenda sem esperar o resultado. */
    fun post(block: () -> Unit) { if (!stopped) tasks.offer(block) }

    private fun run() {
        var deadline = 0L
        var playing = false
        while (!stopped) {
            while (true) (tasks.poll() ?: break).run()
            if (paused) {
                if (playing) { SnesCore.audioStop(); playing = false }
                deadline = 0
                tasks.poll(50, TimeUnit.MILLISECONDS)?.run()
                continue
            }
            if (!playing) { SnesCore.audioStart(); playing = true }
            if (deadline != 0L) sleepUntil(deadline)
            val inputs = source.inputsFor(frame)
            if (inputs == null) {
                deadline = 0
                tasks.poll(1, TimeUnit.MILLISECONDS)?.run()
                continue
            }
            val now = System.nanoTime()
            // Muito atrasado (aparelho travou): segue do agora em vez de acelerar o jogo.
            if (deadline == 0L || now - deadline > MAX_LAG_NS) deadline = now
            val p = inputs.pads
            SnesCore.runFrame(p[0], p[1], p[2], p[3])
            onFrame(++frame)
            deadline += framePeriodNs()
        }
        if (playing) SnesCore.audioStop()
        while (true) (tasks.poll() ?: break).run()
    }

    /** Período do console, ajustado em até 0,5% para o áudio não sobrar nem faltar. */
    private fun framePeriodNs(): Long {
        val error = (SnesCore.audioFill() - 1.0).coerceIn(-1.0, 1.0)
        return (1e9 / SnesCore.fps() * (1 + 0.005 * error)).toLong()
    }

    private fun sleepUntil(deadline: Long) {
        while (!stopped) {
            val left = deadline - System.nanoTime()
            if (left <= 0) return
            LockSupport.parkNanos(left)
        }
    }

    private companion object { const val MAX_LAG_NS = 100_000_000L }
}
