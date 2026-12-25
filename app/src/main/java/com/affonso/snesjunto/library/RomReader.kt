package com.affonso.snesjunto.library

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Lê uma ROM de `.sfc`, `.smc` ou `.zip`, sempre sem o cabeçalho de copiadora de 512 bytes. */
object RomReader {
    private const val MIN = 0x8000
    private const val MAX = 8 * 1024 * 1024
    private const val HEADER = 512

    fun isSupported(fileName: String) = isRom(fileName) || fileName.endsWith(".zip", ignoreCase = true)

    fun read(fileName: String, input: InputStream): ByteArray? = try {
        when {
            isRom(fileName) -> normalize(readLimited(input))
            fileName.endsWith(".zip", ignoreCase = true) -> readZip(input)
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) { // nome de entrada com codificação inválida
        null
    }

    fun idOf(rom: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(rom).joinToString("") { "%02x".format(it) }

    private fun isRom(name: String) = name.endsWith(".sfc", ignoreCase = true) || name.endsWith(".smc", ignoreCase = true)

    private fun readZip(input: InputStream): ByteArray? {
        var rom: ByteArray? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !isRom(entry.name)) continue
                if (rom != null) return null
                rom = readLimited(zip) ?: return null
            }
        }
        return normalize(rom)
    }

    private fun readLimited(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > MAX + HEADER) return null
        }
    }

    private fun normalize(data: ByteArray?): ByteArray? {
        val rom = if (data != null && data.size % 1024 == HEADER) data.copyOfRange(HEADER, data.size) else data
        return rom?.takeIf { it.size in MIN..MAX }
    }
}
