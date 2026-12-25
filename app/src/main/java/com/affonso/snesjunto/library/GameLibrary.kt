package com.affonso.snesjunto.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

data class Game(val name: String, val fileName: String, val uri: Uri, val size: Long, val modified: Long)

/** Jogos da pasta escolhida pelo usuário, incluindo subpastas. */
class GameLibrary(private val context: Context) {
    private val prefs = context.getSharedPreferences("biblioteca", Context.MODE_PRIVATE)
    private val ids = context.getSharedPreferences("ids", Context.MODE_PRIVATE)

    private val folder: Uri? get() = prefs.getString("pasta", null)?.let(Uri::parse)

    fun hasFolder(): Boolean = folder.let { f -> context.contentResolver.persistedUriPermissions.any { it.uri == f && it.isReadPermission } }

    fun setFolder(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putString("pasta", uri.toString()).apply()
    }

    /** `null` quando a pasta não pode mais ser lida. */
    suspend fun scan(): List<Game>? = withContext(Dispatchers.IO) {
        val tree = folder ?: return@withContext null
        val games = ArrayList<Game>()
        val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree)))
        val seen = HashSet<String>()
        try {
            while (pending.isNotEmpty()) {
                ensureActive()
                val dir = pending.removeFirst()
                if (!seen.add(dir)) continue
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir)
                context.contentResolver.query(children, COLUMNS, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0); val name = c.getString(1) ?: continue
                        if (c.getString(2) == Document.MIME_TYPE_DIR) pending.add(id)
                        else if (RomReader.isSupported(name)) games.add(
                            Game(name.substringBeforeLast('.'), name, DocumentsContract.buildDocumentUriUsingTree(tree, id), c.getLong(3), c.getLong(4)),
                        )
                    }
                } ?: return@withContext null
            }
        } catch (_: SecurityException) {
            return@withContext null
        } catch (_: IllegalArgumentException) { // pasta apagada
            return@withContext null
        }
        games.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** ROM pronta para o núcleo e sua identidade, ou `null` se o arquivo não serve. */
    suspend fun load(game: Game): Pair<ByteArray, String>? = withContext(Dispatchers.IO) {
        try {
            val rom = context.contentResolver.openInputStream(game.uri)?.use { RomReader.read(game.fileName, it) }
            rom?.let { it to RomReader.idOf(it) }?.also { (_, id) -> ids.edit().putString(key(game), id).apply() }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    /** Procura a mesma ROM pelo conteúdo; começa pelos nomes parecidos, que costumam acertar. */
    suspend fun findById(id: String, nameHint: String): Game? {
        val games = scan() ?: return null
        games.firstOrNull { ids.getString(key(it), null) == id }?.let { return it }
        return games.filter { ids.getString(key(it), null) == null }
            .sortedByDescending { it.name.commonPrefixWith(nameHint, ignoreCase = true).length }
            .firstOrNull { load(it)?.second == id }
    }

    private fun key(g: Game) = "${g.uri}|${g.size}|${g.modified}"

    private companion object {
        val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    }
}
