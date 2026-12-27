package com.affonso.snesjunto.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.affonso.snesjunto.library.Game

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(vm: AppViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::chooseFolder) }
    val pick = {
        try { picker.launch(null) } catch (_: ActivityNotFoundException) { vm.message = "Este aparelho não tem um seletor de pastas." }
    }
    var chosen by remember { mutableStateOf<Game?>(null) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Meus jogos") }, actions = {
            IconButton(vm::refresh) { Icon(Icons.Default.Refresh, "Atualizar") }
            IconButton(vm::openSettings) { Icon(Icons.Default.Settings, "Configurações") }
        })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            val games = vm.games
            when {
                games == null -> if (!vm.loading) Empty(if (vm.pendingInvite == null) "Escolha a pasta onde estão os seus jogos de SNES." else "Para entrar na partida, escolha a pasta onde estão os seus jogos de SNES.", "Escolher pasta", pick)
                games.isEmpty() -> Empty("Nenhum jogo nesta pasta. O app abre arquivos .sfc, .smc e .zip.", "Escolher outra pasta", pick)
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "entrar") {
                        FilledTonalButton(vm::openJoin, Modifier.fillMaxWidth().padding(16.dp)) { Text("Entrar com código") }
                    }
                    items(games, key = { it.uri.toString() }) { game ->
                        ListItem(
                            headlineContent = { Text(game.name) },
                            modifier = Modifier.clickable { chosen = game },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    chosen?.let { game ->
        // "Chamar amigos" pergunta antes quantos vão jogar: o multitap só é ligado na sala de "até 4".
        var friends by remember(game) { mutableStateOf(false) }
        ModalBottomSheet(onDismissRequest = { chosen = null }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp), Arrangement.spacedBy(12.dp)) {
                Text(game.name, style = MaterialTheme.typography.titleLarge)
                if (!friends) {
                    Button({ chosen = null; vm.playAlone(game) }, Modifier.fillMaxWidth()) { Text("Jogar sozinho") }
                    OutlinedButton({ friends = true }, Modifier.fillMaxWidth()) { Text("Chamar amigos") }
                } else {
                    Button({ chosen = null; vm.invite(game, players = 2) }, Modifier.fillMaxWidth()) { Text("2 jogadores") }
                    OutlinedButton({ chosen = null; vm.invite(game, players = 4) }, Modifier.fillMaxWidth()) { Text("Até 4 (multitap)") }
                    Text("Use 4 só em jogos com suporte a multitap.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Empty(text: String, action: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(text, textAlign = TextAlign.Center)
        Button(onClick) { Text(action) }
    }
}

@Composable
fun MessageDialog(vm: AppViewModel) {
    val text = vm.message ?: return
    AlertDialog(
        onDismissRequest = { vm.message = null },
        confirmButton = { TextButton({ vm.message = null }) { Text("OK") } },
        text = { Text(text) },
    )
}
