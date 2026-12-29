package com.affonso.snesjunto.ui

import android.opengl.GLSurfaceView
import android.os.Build
import android.view.Surface
import android.view.SurfaceHolder
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.affonso.snesjunto.core.GameRenderer
import com.affonso.snesjunto.input.TouchLayout
import com.affonso.snesjunto.net.NetState
import kotlinx.coroutines.delay

@Composable
fun GameScreen(vm: AppViewModel) {
    val padInUse by vm.gamepads.inUse.collectAsStateWithLifecycle()
    val alwaysTouch by vm.gamepads.alwaysTouch.collectAsStateWithLifecycle()
    BackHandler { if (vm.confirmLoad) vm.answerLoad(false) else if (vm.menuOpen) vm.closeMenu() else vm.openMenu() }
    val room4 = vm.onlinePlayers > 2
    // Sala de "até 4": por alguns segundos ao começar, lembra qual controle é o seu.
    var badge by remember { mutableStateOf(room4) }
    LaunchedEffect(Unit) { delay(BADGE_MS); badge = false }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { context ->
            GLSurfaceView(context).apply {
                setEGLContextClientVersion(2)
                setRenderer(GameRenderer())
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {
                        if (Build.VERSION.SDK_INT >= 30) h.surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                    }
                    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) = Unit
                    override fun surfaceDestroyed(h: SurfaceHolder) = Unit
                })
                vm.session?.onImage = ::requestRender
            }
        }, modifier = Modifier.fillMaxSize())

        if (padInUse && !alwaysTouch) Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); vm.gamepads.onScreenTouch() } })
        else TouchControls(vm.gamepads.mapper::onTouch)

        IconButton(vm::openMenu, Modifier.align(Alignment.TopCenter)) {
            Icon(Icons.Default.Menu, "Menu", tint = Color.White.copy(alpha = .5f))
        }
        if (vm.menuOpen) GameMenu(vm) else if (vm.confirmLoad) ConfirmLoad(vm) else NetStatus(vm.netState, room4, vm.myPlayer)
        if (vm.netState != null) {
            vm.myEmoji?.let { EmojiBubble(it, "Você", Modifier.align(Alignment.TopStart)) }
            vm.friendEmoji?.let { EmojiBubble(it, if (room4) "Controle ${vm.friendEmojiFrom + 1}" else "Amigo", Modifier.align(Alignment.TopEnd)) }
        }
        vm.endNotice?.let { EndDialog(vm, it) }
        Column(Modifier.align(Alignment.TopCenter).padding(top = 56.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            if (badge && vm.netState != null) Toast("Você é o controle ${vm.myPlayer + 1}")
            vm.notice?.let { Toast(it) }
        }
    }
}

@Composable
private fun Toast(text: String) {
    Surface(color = Color.Black.copy(alpha = .75f), contentColor = Color.White, shape = MaterialTheme.shapes.medium) {
        Text(text, Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
    }
}

private const val BADGE_MS = 3000L

/** "o controle 2" ou "os controles 2 e 3"; [players] em índices (0 = controle 1). */
private fun controls(players: Collection<Int>): String {
    val n = players.sorted().map { it + 1 }
    return if (n.size == 1) "o controle ${n[0]}" else "os controles ${n.dropLast(1).joinToString(", ")} e ${n.last()}"
}

private fun String.capitalized() = replaceFirstChar { it.uppercase() }

/** Sem [Surface], que seguraria os toques dos botões L e R logo atrás. */
@Composable
private fun EmojiBubble(emoji: String, from: String, modifier: Modifier) {
    Column(
        modifier.padding(16.dp).background(Color.Black.copy(alpha = .6f), MaterialTheme.shapes.large).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(emoji, fontSize = 44.sp, lineHeight = 52.sp)
        Text(from, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun TouchControls(onMask: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    DisposableEffect(Unit) { onDispose { onMask(0) } }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Botões na tela" }.pointerInput(Unit) {
        awaitEachGesture {
            do {
                val event = awaitPointerEvent()
                val layout = TouchLayout(size.width.toFloat(), size.height.toFloat())
                onMask(layout.maskFor(event.changes.filter { it.pressed }.map { it.position.x to it.position.y }))
            } while (event.changes.any { it.pressed })
            onMask(0)
        }
    }) {
        val layout = TouchLayout(size.width, size.height)
        val fill = Color(0x66181820)
        val line = Color.White.copy(alpha = .45f)
        val d = layout.dpad
        drawCircle(fill, d.r, Offset(d.x, d.y))
        drawCircle(line, d.r, Offset(d.x, d.y), style = Stroke(2.dp.toPx()))
        val arm = d.r * .75f
        val thick = d.r * .42f
        drawLine(line, Offset(d.x - arm, d.y), Offset(d.x + arm, d.y), thick)
        drawLine(line, Offset(d.x, d.y - arm), Offset(d.x, d.y - thick / 2), thick)
        drawLine(line, Offset(d.x, d.y + thick / 2), Offset(d.x, d.y + arm), thick)
        for (b in layout.buttons) {
            drawCircle(fill, b.r, Offset(b.x, b.y))
            drawCircle(line, b.r, Offset(b.x, b.y), style = Stroke(2.dp.toPx()))
            val label = measurer.measure(b.label, TextStyle(Color.White.copy(alpha = .85f), fontSize = (b.r * if (b.label.length > 1) .55f else .8f).toSp()))
            drawText(label, topLeft = Offset(b.x - label.size.width / 2f, b.y - label.size.height / 2f))
        }
    }
}

@Composable
private fun GameMenu(vm: AppViewModel) {
    val canLoad = remember { vm.session?.hasQuickSave() == true }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .7f)), Alignment.Center) {
        Card(Modifier.width(280.dp)) {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(8.dp)) {
                Text("Pausado", style = MaterialTheme.typography.titleLarge)
                Button(vm::closeMenu, Modifier.fillMaxWidth()) { Text("Continuar") }
                if (vm.netState == null || vm.isHost) {
                    OutlinedButton(vm::quickSave, Modifier.fillMaxWidth()) { Text("Salvar agora") }
                    OutlinedButton({ if (vm.netState == null) vm.quickLoad() else vm.askLoad() }, Modifier.fillMaxWidth(), enabled = canLoad) { Text("Carregar") }
                } else Text("Só quem convidou pode salvar e carregar.", style = MaterialTheme.typography.bodySmall)
                TextButton(vm::leaveGame, Modifier.fillMaxWidth()) { Text(if (vm.netState == null) "Sair do jogo" else "Sair da partida") }
            }
        }
    }
}

/** Na própria tela, e não em um diálogo, para que A e B do controle também respondam. */
@Composable
private fun ConfirmLoad(vm: AppViewModel) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .7f)), Alignment.Center) {
        Card(Modifier.width(320.dp)) {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(8.dp)) {
                Text("Carregar o último save?", style = MaterialTheme.typography.titleLarge)
                Text(when {
                    vm.netState == null -> "O que você jogou depois dele será perdido."
                    vm.onlinePlayers > 2 -> "Todos voltam juntos para o save. O que jogaram depois dele será perdido."
                    else -> "Você e seu amigo voltam juntos para o save. O que jogaram depois dele será perdido."
                })
                Button({ vm.answerLoad(true) }, Modifier.fillMaxWidth()) { Text("Carregar (A)") }
                OutlinedButton({ vm.answerLoad(false) }, Modifier.fillMaxWidth()) { Text("Cancelar (B)") }
            }
        }
    }
}

/** Sala de 2: os textos de sempre. Sala de "até 4" ([room4]): diz quem; [me] é o meu índice. */
@Composable
private fun NetStatus(state: NetState?, room4: Boolean, me: Int) {
    val text = when (state) {
        is NetState.Waiting ->
            if (room4 && state.players.isNotEmpty()) "Aguardando ${controls(state.players)}…" else "Aguardando amigo…"
        is NetState.Reconnecting -> {
            val others = state.players - me
            when {
                !room4 || me in state.players || others.isEmpty() -> "Conexão caiu. Reconectando…"
                others.size == 1 -> "${controls(others).capitalized()} caiu. Esperando ele voltar…"
                else -> "${controls(others).capitalized()} caíram. Esperando eles voltarem…"
            }
        }
        NetState.Syncing, NetState.Connecting -> "Sincronizando…"
        is NetState.Paused -> {
            val others = state.players - me
            when {
                state.byMe -> "Pausado"
                !room4 || others.isEmpty() -> "Seu amigo pausou"
                else -> "${controls(others).capitalized()} ${if (others.size == 1) "pausou" else "pausaram"}"
            }
        }
        else -> return
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Surface(color = Color.Black.copy(alpha = .75f), contentColor = Color.White, shape = MaterialTheme.shapes.medium) {
            Text(text, Modifier.padding(horizontal = 24.dp, vertical = 14.dp))
        }
    }
}

@Composable
private fun EndDialog(vm: AppViewModel, end: EndNotice) {
    AlertDialog(
        onDismissRequest = {},
        text = { Text(end.text) },
        confirmButton = { TextButton(vm::leaveGame) { Text("Sair") } },
        dismissButton = { if (end.canContinue) TextButton(vm::continueAlone) { Text("Continuar sozinho") } },
    )
}
