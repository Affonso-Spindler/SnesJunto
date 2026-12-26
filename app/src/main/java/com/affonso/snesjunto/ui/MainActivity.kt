package com.affonso.snesjunto.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.affonso.snesjunto.net.InviteLink

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    /** Enquanto a tela de configuração espera uma tecla, ela vem para cá. */
    var captureKey: ((KeyEvent) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Ao voltar pelos apps recentes, o Android entrega o link antigo de novo.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openInvite(intent)
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFFB9AEFF), secondary = Color(0xFFCAC3DC))) {
                Surface(Modifier.fillMaxSize()) {
                    val playing = vm.screen == Screen.Playing
                    LaunchedEffect(playing) { setGameMode(playing) }
                    when (val screen = vm.screen) {
                        is Screen.Invite -> InviteScreen(vm, screen)
                        is Screen.Join -> JoinScreen(vm, screen)
                        Screen.Library -> LibraryScreen(vm)
                        Screen.Settings -> SettingsScreen(vm)
                        Screen.Licenses -> LicensesScreen(vm)
                        Screen.Playing -> GameScreen(vm)
                    }
                    MessageDialog(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); openInvite(intent) }

    private fun openInvite(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) InviteLink.code(intent.dataString)?.let(vm::openInvite) ?: run { vm.message = "Este convite não é válido. Peça um novo." }
    }

    private fun setGameMode(on: Boolean) {
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        captureKey?.let { capture ->
            if (event.keyCode != KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) capture(event)
                return true
            }
        }
        if (vm.confirmLoad && KeyEvent.isGamepadButton(event.keyCode)) {
            vm.gamepads.trackKey(event)
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_A -> vm.answerLoad(true)
                KeyEvent.KEYCODE_BUTTON_B -> vm.answerLoad(false)
            }
            return true
        }
        if (vm.screen == Screen.Playing) vm.gamepads.trackKey(event)
        if (vm.inGame && vm.gamepads.onKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (vm.screen == Screen.Playing) vm.gamepads.trackMotion(event)
        if (vm.inGame && vm.gamepads.onMotion(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onStart() { super.onStart(); vm.onVisible(true) }
    override fun onStop() { vm.onVisible(false); super.onStop() }
}
