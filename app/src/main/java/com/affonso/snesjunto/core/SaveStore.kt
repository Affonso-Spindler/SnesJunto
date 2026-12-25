package com.affonso.snesjunto.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Saves em disco. Grava em arquivo temporário e renomeia: uma queda nunca corrompe o anterior. */
class SaveStore(private val dir: File) {
    fun readSram(id: String) = read("$id.srm")
    fun writeSram(id: String, data: ByteArray) = write("$id.srm", data)
    fun readQuick(id: String) = read("$id.state")
    fun writeQuick(id: String, data: ByteArray) = write("$id.state", data)

    private fun read(name: String): ByteArray? =
        File(dir, name).takeIf { it.isFile }?.let { try { it.readBytes() } catch (_: IOException) { null } }

    private fun write(name: String, data: ByteArray) {
        dir.mkdirs()
        val tmp = File(dir, "$name.tmp")
        FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        if (!tmp.renameTo(File(dir, name))) throw IOException("não foi possível gravar $name")
    }
}

/** Grava a memória do cartucho quando ela muda. Se a gravação falhar, tenta de novo depois. */
class AutoSaver(
    private val read: () -> ByteArray,
    private val write: (ByteArray) -> Unit,
    private val everyFrames: Int = 300,
) {
    private var saved = ByteArray(0)

    fun start() { saved = read() }
    fun tick(frame: Int) { if (frame % everyFrames == 0) flush() }
    fun flush() {
        val now = read()
        if (now.contentEquals(saved)) return
        try { write(now); saved = now } catch (_: IOException) { }
    }
}
