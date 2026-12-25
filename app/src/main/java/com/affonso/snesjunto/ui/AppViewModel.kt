package com.affonso.snesjunto.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.affonso.snesjunto.core.GameSession
import com.affonso.snesjunto.core.SaveStore
import com.affonso.snesjunto.input.GamepadMapper
import com.affonso.snesjunto.input.Gamepads
import com.affonso.snesjunto.library.Game
import com.affonso.snesjunto.library.GameLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Library : Screen
    data object Settings : Screen
    data object Playing : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val library = GameLibrary(app)
    private val store = SaveStore(File(app.filesDir, "saves"))
    val gamepads = Gamepads(app)

    var screen by mutableStateOf<Screen>(Screen.Library); private set
    /** `null` enquanto não há pasta utilizável. */
    var games by mutableStateOf<List<Game>?>(null); private set
    var loading by mutableStateOf(true); private set
    var message by mutableStateOf<String?>(null)
    var menuOpen by mutableStateOf(false); private set
    var session: GameSession? = null; private set

    @Volatile var touchMask = 0
    private var scanJob: Job? = null
    private var visible = true

    init {
        gamepads.onDisconnected = { if (screen == Screen.Playing) openMenu() }
        refresh()
    }

    fun refresh() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            loading = true
            games = if (library.hasFolder()) library.scan() else null
            loading = false
        }
    }

    fun chooseFolder(uri: Uri) { library.setFolder(uri); refresh() }

    fun playAlone(game: Game) {
        if (loading) return
        viewModelScope.launch {
            loading = true
            val loaded = library.load(game)
            val opened = loaded?.let { (rom, id) ->
                val s = GameSession(id, store, ::readPad)
                withContext(Dispatchers.Default) { s.takeIf { it.open(rom) } }
            }
            loading = false
            if (opened == null) { message = "Este arquivo não abriu."; return@launch }
            session = opened
            menuOpen = false
            screen = Screen.Playing
            if (visible) opened.resume()
        }
    }

    private fun readPad() = GamepadMapper.cancelOpposites(gamepads.mapper.mask() or touchMask)

    fun openMenu() { menuOpen = true; session?.pause() }

    fun closeMenu() { gamepads.mapper.releaseAll(); menuOpen = false; if (visible) session?.resume() }

    fun quickSave() { message = if (session?.quickSave() == true) "Jogo salvo." else "Não foi possível salvar."; closeMenu() }
    fun quickLoad() { if (session?.quickLoad() != true) message = "Não foi possível carregar."; closeMenu() }

    fun leaveGame() {
        val s = session ?: return
        session = null
        gamepads.mapper.releaseAll()
        touchMask = 0
        menuOpen = false
        screen = Screen.Library
        s.close()
    }

    fun openSettings() { screen = Screen.Settings }
    fun closeSettings() { screen = Screen.Library }

    fun onVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) { gamepads.mapper.releaseAll(); session?.pause() }
        else if (screen == Screen.Playing && !menuOpen) session?.resume()
        else if (screen == Screen.Library) refresh()
    }

    override fun onCleared() { session?.close(); gamepads.close() }
}
