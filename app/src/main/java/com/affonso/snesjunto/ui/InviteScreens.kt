package com.affonso.snesjunto.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.affonso.snesjunto.BuildConfig
import com.affonso.snesjunto.net.InviteLink
import com.affonso.snesjunto.net.NetState

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(32.dp),
    Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally, content,
)

/** Uma linha com o indicador de espera, como nas telas de convite. */
@Composable
private fun Waiting(text: String) = Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    Text(text)
}

/** Vagas dos convidados na sala de "até 4" (controles 2 a 4). [players] e [me] são índices (0 = controle 1). */
@Composable
private fun Slots(players: Set<Int>, me: Int) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    for (p in 1 until 4) {
        val state = when {
            p == me -> "você"
            p in players -> "conectado"
            else -> "aguardando…"
        }
        Text("Controle ${p + 1}: $state", color = if (p in players || p == me) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Avisos da partida (alguém recusado, alguém que não voltou) também na sala de espera. */
@Composable
private fun Notice(vm: AppViewModel) {
    vm.notice?.let { Text(it, color = MaterialTheme.colorScheme.secondary, textAlign = TextAlign.Center) }
}

@Composable
fun InviteScreen(vm: AppViewModel, invite: Screen.Invite) {
    BackHandler(onBack = vm::leaveGame)
    val context = LocalContext.current
    val code = invite.code.chunked(3).joinToString(" ")
    val room4 = vm.onlinePlayers > 2
    Page {
        Text(invite.gameName, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(if (room4) "Mande o convite para os seus amigos. O código é:" else "Mande o convite para o seu amigo. O código é:")
        Text(code, style = MaterialTheme.typography.displayMedium, fontFamily = FontFamily.Monospace)
        Button({
            val text = InviteLink.message(BuildConfig.SERVER_URL, invite.code, invite.gameName, vm.onlinePlayers)
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }) { Text("Mandar convite") }
        if (room4) {
            Slots(vm.lobbyPlayers, vm.myPlayer)
            // Depois do "Começar", a sala sai do Lobby e espera todos carregarem o estado.
            if (vm.netState is NetState.Lobby) {
                val n = vm.lobbyPlayers.size
                Button(vm::startMatch, enabled = n >= 2) { Text(if (n in 2 until vm.onlinePlayers) "Começar com $n jogadores" else "Começar") }
            } else Waiting("Preparando…")
        } else Waiting(if (vm.netState == NetState.Syncing) "Seu amigo entrou. Preparando…" else "Aguardando amigo…")
        Text("Depois de mandar, volte para esta tela.", textAlign = TextAlign.Center)
        if (room4) Notice(vm)
        TextButton(vm::leaveGame) { Text("Cancelar") }
    }
}

/** Convidado, sala de "até 4": espera o host começar. */
@Composable
private fun GuestLobby(vm: AppViewModel) = Page {
    Text("Você é o controle ${vm.myPlayer + 1}", style = MaterialTheme.typography.titleLarge)
    Slots(vm.lobbyPlayers, vm.myPlayer)
    Waiting(when (vm.netState) {
        is NetState.Lobby -> "Esperando o host começar…"
        is NetState.Reconnecting -> "Conexão caiu. Reconectando…"
        else -> "Conectado. Preparando o jogo…"
    })
    Notice(vm)
    TextButton(vm::leaveGame) { Text("Sair") }
}

@Composable
fun JoinScreen(vm: AppViewModel, join: Screen.Join) {
    BackHandler(onBack = vm::leaveGame)
    var code by rememberSaveable { mutableStateOf("") }
    // Sala de "até 4": depois de conectar ao host, a tela vira a sala de espera.
    if (join.connecting && vm.onlinePlayers > 2 && vm.netState.let { it != null && it != NetState.Connecting }) return GuestLobby(vm)
    Page {
        Text("Entrar na partida", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            code, { code = it.take(12) }, label = { Text("Código do convite") }, singleLine = true, enabled = !join.connecting,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrect = false, KeyboardType.Ascii, ImeAction.Go),
            keyboardActions = KeyboardActions { vm.join(code) },
        )
        if (join.connecting) Waiting(if (vm.netState == NetState.Syncing) "Conectado. Preparando o jogo…" else "Conectando…")
        if (join.connecting) Text("Quem convidou precisa estar com o SnesJunto aberto na tela.", textAlign = TextAlign.Center)
        else Button({ vm.join(code) }, enabled = code.isNotBlank()) { Text("Entrar") }
        TextButton(vm::leaveGame) { Text("Cancelar") }
    }
}
