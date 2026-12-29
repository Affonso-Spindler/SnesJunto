package com.affonso.snesjunto.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.affonso.snesjunto.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.affonso.snesjunto.input.Buttons
import com.affonso.snesjunto.input.GamepadMapper
import com.affonso.snesjunto.input.PadMapping

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel) {
    BackHandler(onBack = vm::closeSettings)
    val activity = LocalActivityResultRegistryOwner.current as MainActivity
    val pads by vm.gamepads.connected.collectAsStateWithLifecycle()
    val alwaysTouch by vm.gamepads.alwaysTouch.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<String?>(null) }
    val pad = pads.firstOrNull { it.model == selected } ?: pads.firstOrNull { !it.ignored } ?: pads.firstOrNull()
    var mapping by remember(pad?.model) { mutableStateOf(pad?.let(vm.gamepads::mappingFor) ?: GamepadMapper.DEFAULT) }
    var waiting by remember(pad?.model) { mutableStateOf<Int?>(null) }

    DisposableEffect(waiting, pad) {
        val button = waiting
        if (button != null && pad != null) activity.captureKey = { event ->
            if (event.deviceId == pad.deviceId) {
                mapping = PadMapping.assign(mapping, event.keyCode, button)
                vm.gamepads.saveMapping(pad, mapping)
                waiting = null
            }
        }
        onDispose { activity.captureKey = null }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Configurações") },
            navigationIcon = { IconButton(vm::closeSettings) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item { ListItem({ Text("Licenças") }, Modifier.clickable(onClick = vm::openLicenses)); HorizontalDivider() }
            item {
                ListItem(
                    headlineContent = { Text("Sempre mostrar o controle na tela") },
                    supportingContent = { Text("Mesmo com um controle em uso.") },
                    trailingContent = { Switch(alwaysTouch, vm.gamepads::setAlwaysTouch) },
                    modifier = Modifier.clickable { vm.gamepads.setAlwaysTouch(!alwaysTouch) },
                )
                HorizontalDivider()
            }
            if (pad == null) {
                item { Text("Nenhum controle conectado. Pareie o controle nas configurações de Bluetooth do Android e ele aparece aqui.", Modifier.padding(24.dp)) }
                return@LazyColumn
            }
            items(pads, key = { "controle ${it.deviceId}" }) { p ->
                ListItem(
                    headlineContent = { Text(p.name) },
                    supportingContent = { Text(if (p.ignored) "Desligado: o jogo ignora este aparelho" else "Ligado") },
                    leadingContent = { RadioButton(p == pad, { selected = p.model }) },
                    trailingContent = { Switch(!p.ignored, { vm.gamepads.setIgnored(p, !it) }) },
                    modifier = Modifier.clickable { selected = p.model },
                )
            }
            item { HorizontalDivider(); Text("Alguns celulares mostram o leitor de digital como se fosse um controle. Desligue aqui o que não for controle de verdade.", Modifier.padding(16.dp, 16.dp, 16.dp, 0.dp)) }
            if (pad.ignored) return@LazyColumn
            item { Text("Sozinho, L2 salva e R2 carrega o último save, perguntando antes. Online, um toque em L2 manda um emoji amigável e em R2, uma provocação; quem convidou pode segurar L2 para salvar e R2 para carregar.", Modifier.padding(16.dp, 16.dp, 16.dp, 0.dp)); Text("Toque em um botão do SNES e aperte o botão desejado no controle.", Modifier.padding(16.dp)) }
            items(Buttons.NAMES.entries.toList(), key = { it.key }) { (button, name) ->
                val key = mapping.entries.firstOrNull { it.value == button }?.key
                ListItem(
                    headlineContent = { Text(name) },
                    trailingContent = {
                        Text(if (waiting == button) "Aperte agora…" else key?.let { KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_").removePrefix("BUTTON_") } ?: "—")
                    },
                    modifier = Modifier.clickable { waiting = if (waiting == button) null else button },
                )
            }
            item {
                TextButton({ mapping = GamepadMapper.DEFAULT; vm.gamepads.saveMapping(pad, mapping); waiting = null }, Modifier.padding(16.dp)) { Text("Restaurar padrão") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(vm: AppViewModel) {
    BackHandler(onBack = vm::openSettings)
    val context = LocalContext.current
    val lines = remember { context.resources.openRawResource(R.raw.licencas).bufferedReader().use { it.readLines() } }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Licenças") },
            navigationIcon = { IconButton(vm::openSettings) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            items(lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
