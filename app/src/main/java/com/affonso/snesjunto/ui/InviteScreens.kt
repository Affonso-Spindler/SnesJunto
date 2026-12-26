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

@Composable
fun InviteScreen(vm: AppViewModel, invite: Screen.Invite) {
    BackHandler(onBack = vm::leaveGame)
    val context = LocalContext.current
    val code = invite.code.chunked(3).joinToString(" ")
    Page {
        Text(invite.gameName, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text("Mande o convite para o seu amigo. O código é:")
        Text(code, style = MaterialTheme.typography.displayMedium, fontFamily = FontFamily.Monospace)
        Button({
            val link = InviteLink.url(BuildConfig.SERVER_URL, invite.code)
            val text = "Bora jogar ${invite.gameName}? Toque para entrar: $link\n\nSe não abrir, toque em \"Entrar com código\" no SnesJunto e digite: $code"
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }) { Text("Mandar convite") }
        Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(if (vm.netState == NetState.Syncing) "Seu amigo entrou. Preparando…" else "Aguardando amigo…")
        }
        Text("Depois de mandar, volte para esta tela.", textAlign = TextAlign.Center)
        TextButton(vm::leaveGame) { Text("Cancelar") }
    }
}

@Composable
fun JoinScreen(vm: AppViewModel, join: Screen.Join) {
    BackHandler(onBack = vm::leaveGame)
    var code by rememberSaveable { mutableStateOf("") }
    Page {
        Text("Entrar na partida", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            code, { code = it.take(12) }, label = { Text("Código do convite") }, singleLine = true, enabled = !join.connecting,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrect = false, KeyboardType.Ascii, ImeAction.Go),
            keyboardActions = KeyboardActions { vm.join(code) },
        )
        if (join.connecting) Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(if (vm.netState == NetState.Syncing) "Conectado. Preparando o jogo…" else "Conectando…")
        }
        if (join.connecting) Text("Quem convidou precisa estar com o SnesJunto aberto na tela.", textAlign = TextAlign.Center)
        else Button({ vm.join(code) }, enabled = code.isNotBlank()) { Text("Entrar") }
        TextButton(vm::leaveGame) { Text("Cancelar") }
    }
}
