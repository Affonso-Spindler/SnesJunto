# SnesJunto Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** APK Android que roda SNES de uma pasta escolhida, com controle Bluetooth, e permite chamar um amigo pela internet como controle 2.

**Architecture:** O núcleo Snes9x (libretro) roda em C++ atrás de uma fachada JNI, chamada por uma única thread Kotlin. Uma `InputSource` fornece os botões de cada quadro: local no modo solo, `LockstepEngine` no online. O lockstep é Kotlin puro e não conhece WebRTC; o servidor só apresenta os aparelhos.

**Tech Stack:** Kotlin 2.0.21, AGP 8.5.2, Gradle 8.9, Compose BOM 2024.06.00, NDK 27.1.12297006 (r27b), CMake 3.22.1, libretro/snes9x `af870e0e46e02c64818d02db221040cc06d4aafc`, Oboe 1.9.3, `io.github.webrtc-sdk:android:150.7871.10`, Cloudflare Workers.

**Spec:** `docs/superpowers/specs/2026-12-25-snesjunto-design.md`

**Execução:** nativa, nesta sessão. O usuário aprovou o design e pediu para seguir direto até o APK.

## Global Constraints

- `minSdk` 29, `compileSdk`/`targetSdk` 34, pacote `com.affonso.snesjunto`.
- ABIs: `arm64-v8a` e `x86_64`.
- Todo acesso ao núcleo ocorre em uma única thread.
- Nenhuma ROM comercial no repositório; o app não baixa nem transfere ROMs.
- Chave TURN só como segredo do Worker; keystore e senhas fora do git.
- Mensagens de erro com o texto exato da tabela do design.
- Conventional Commits, com a linha de coautoria.
- Publicar o servidor exige autorização do usuário naquele momento.

## Review Focus

1. Controle Bluetooth desliga com botão pressionado: soltar tudo (Tarefa 4).
2. `.smc` com cabeçalho no host e `.sfc` sem ele no amigo: contam como o mesmo jogo (Tarefa 3).
3. App vai para segundo plano no meio da partida: pausa nos dois lados e retoma (Tarefas 6 e 8).
4. `.zip` corrompido, vazio ou com várias ROMs: é ignorado, sem derrubar a lista (Tarefa 3).
5. App encerrado pelo sistema logo após salvar no jogo: o save anterior nunca fica corrompido (Tarefa 2).

## Arquivos

```
app/src/main/cpp/            CMakeLists.txt, core_bridge.cpp (libretro+JNI), audio_out.cpp
app/src/main/cpp/snes9x/     submódulo fixado
app/src/main/java/com/affonso/snesjunto/
  core/     SnesCore, EmulationLoop, InputSource, SaveStore, GameRenderer
  library/  RomReader, GameLibrary
  input/    Buttons, GamepadMapper, TouchPad
  net/      Lockstep, Packets, DelayPolicy, SignalingClient, PeerLink, NetSession
  ui/       MainActivity, LibraryScreen, GameScreen, InviteScreen, SettingsScreen
server/     src/index.ts, src/room.ts, test/, wrangler.jsonc
```

---

### Task 1: Núcleo Snes9x compilando e determinístico

**Files:** Create: Gradle raiz e do app, `cpp/*`, `core/SnesCore.kt`; Test: `androidTest/core/SnesCoreTest.kt`, `androidTest/core/TestRom.kt`

**Interfaces — Produces:**
```kotlin
object SnesCore {               // o núcleo libretro é global: uma instância por processo
  fun load(rom: ByteArray): Boolean
  fun unload()
  fun runFrame(p1: Int, p2: Int)          // máscaras de Buttons
  fun saveState(): ByteArray
  fun loadState(data: ByteArray): Boolean
  fun stateHash(): Long
  fun sram(): ByteArray
  fun setSram(data: ByteArray)
  fun fps(): Double
  fun coreVersion(): String
}
```
`TestRom.build(): ByteArray` gera um LoROM de 32 KB com um programa 65816 que lê os dois controles a cada quadro e acumula os valores na WRAM.

- [ ] Instalar pelo `sdkmanager` oficial: NDK, CMake 3.22.1, emulador e imagem `system-images;android-34;google_atd;x86_64`. Criar o AVD `snesjunto`.
- [ ] Testes: `carregaRomDeTeste`; `recusaRomVazia` (`load(ByteArray(0)) == false`); `mesmosComandosMesmoHash` (10.000 quadros com entradas de semente fixa, duas vezes, hashes iguais a cada 300); `estadoRestauradoSegueIgual` (salva no 500, roda até 1.000, restaura, repete, hash igual); `controle2AlteraEstado` (hash difere com p2 distinto).
- [ ] Implementar e rodar `./gradlew connectedDebugAndroidTest`; esperado: 5 aprovados.
- [ ] Compilar `assembleDebug` e confirmar `libsnesjunto.so` nas duas ABIs.
- [ ] Commit `feat(core): integra Snes9x via libretro`.

### Task 2: Laço de emulação, imagem, som e saves

**Files:** Create: `core/EmulationLoop.kt`, `InputSource.kt`, `GameRenderer.kt`, `SaveStore.kt`, `cpp/audio_out.cpp`; Test: `test/core/SaveStoreTest.kt`, `androidTest/core/EmulationLoopTest.kt`

**Interfaces — Produces:**
```kotlin
interface InputSource { fun inputsFor(frame: Int): FrameInputs? }  // null = esperar
data class FrameInputs(val p1: Int, val p2: Int)
class EmulationLoop(source: InputSource, onFrame: (Int) -> Unit) {
  fun start(); fun pause(); fun resume(); fun stop()
  fun <T> onCoreThread(block: () -> T): T
}
class SaveStore(dir: File) {
  fun readSram(id: String): ByteArray?; fun writeSram(id: String, data: ByteArray)
  fun readQuick(id: String): ByteArray?; fun writeQuick(id: String, data: ByteArray)
}
```
- [ ] Testes: `gravacaoAtomica` (falha antes do rename mantém o save anterior); `idaEVolta`; `esperaQuandoSemEntrada` (quadro não avança com `null`); `ritmo` (60 quadros levam de 0,9 a 1,2 s).
- [ ] Implementar. Ritmo por `System.nanoTime` e `fps()`, com ajuste de até 0,5% pela ocupação do buffer de áudio. SRAM gravada a cada 5 s se mudou, ao pausar e ao sair.
- [ ] Rodar testes; commit `feat(core): adiciona laço, vídeo, áudio e saves`.

### Task 3: Biblioteca de jogos

**Files:** Create: `library/RomReader.kt`, `GameLibrary.kt`; Test: `test/library/RomReaderTest.kt`

**Interfaces — Produces:**
```kotlin
data class Game(val id: String, val name: String, val uri: Uri)  // id = SHA-256 hex
object RomReader { fun read(fileName: String, input: InputStream): ByteArray?; fun idOf(rom: ByteArray): String }
class GameLibrary(context: Context) {
  fun setFolder(uri: Uri); fun hasFolder(): Boolean
  suspend fun scan(): List<Game>; fun findById(id: String): Game?; suspend fun load(game: Game): ByteArray?
}
```
- [ ] Testes: `removeCabecalhoDe512` (com e sem cabeçalho, mesmo id; cabeçalho quando `tamanho % 1024 == 512`); `zipComUmaRom`; `zipComDuasRomsDevolveNull`; `zipCorrompidoDevolveNull`; `maiorQue8MBDevolveNull`; `extensaoDesconhecidaDevolveNull`.
- [ ] Implementar com SAF e permissão persistente; cache de ids por uri, tamanho e data.
- [ ] Rodar `./gradlew testDebugUnitTest`; commit `feat(library): lista jogos da pasta escolhida`.

### Task 4: Controles

**Files:** Create: `input/Buttons.kt`, `GamepadMapper.kt`, `TouchPad.kt`; Test: `test/input/GamepadMapperTest.kt`

**Interfaces — Produces:**
```kotlin
object Buttons { /* bits na ordem libretro: B Y SELECT START UP DOWN LEFT RIGHT A X L R */ }
class GamepadMapper(mapping: Map<Int, Int> = DEFAULT) {
  fun onKey(deviceId: Int, keyCode: Int, down: Boolean): Boolean
  fun onAxis(deviceId: Int, x: Float, y: Float, hatX: Float, hatY: Float)
  fun onDeviceRemoved(deviceId: Int); fun mask(): Int
}
```
- [ ] Testes: `posicaoFisica` (`BUTTON_A`→B, `BUTTON_B`→A, `BUTTON_X`→Y, `BUTTON_Y`→X); `zonaMortaDe035`; `hatEAnalogicoCombinam`; `desconexaoSoltaTudo`; `opostosSeAnulam`; `remapeamento`.
- [ ] Implementar, mais `TouchPad` em Compose e persistência por `InputDevice.descriptor`.
- [ ] Rodar testes; commit `feat(input): adiciona controle Bluetooth e na tela`.

### Task 5: Telas e modo solo

**Files:** Create: `ui/*` exceto convite

**Interfaces — Consumes:** Tarefas 1 a 4.

- [ ] Biblioteca, jogo em tela cheia na horizontal, menu (continuar, salvar, carregar, sair) e remapeamento.
- [ ] Comportamentos: pausa em segundo plano e na queda do controle; ROM inválida mostra "Este arquivo não abriu." e volta à lista; pasta perdida pede outra.
- [ ] Verificar no emulador com a ROM de teste: escolher pasta, abrir, teclas de gamepad por `adb shell input gamepad`, sair e voltar. Conferir por captura de tela.
- [ ] Commit `feat(ui): adiciona biblioteca e modo solo`. **Marco: APK solo.**

### Task 6: Lockstep

**Files:** Create: `net/Lockstep.kt`, `Packets.kt`, `DelayPolicy.kt`; Test: `test/net/*`

**Interfaces — Produces:**
```kotlin
class Lockstep(isHost: Boolean, delay: Int) : InputSource {
  fun submitLocal(frame: Int, mask: Int): ByteArray   // pacote a enviar
  fun resend(): ByteArray                             // enquanto espera
  fun onPacket(data: ByteArray)
  fun scheduleDelay(newDelay: Int, atFrame: Int)
  fun schedulePause(atFrame: Int)
  fun resetTo(frame: Int, delay: Int)
}
object DelayPolicy { fun initial(rttMs: Double, jitterMs: Double, fps: Double): Int }  // 2..10
object Packets { /* INPUT, HELLO, STATE_CHUNK, READY, HASH, DELAY, PAUSE, RESUME, RESYNC, BYE */ }
```
- [ ] Testes: `entradaValeEmFMaisD`; `primeirosDQuadrosNeutros`; `nuncaAdivinha` (sem remoto, `null`); `redeRuim` (20% de perda, duplicação e reordenação, 5.000 quadros, sequências idênticas nos dois lados); `aumentoDeDelayIgualNosDois`; `pausaNoMesmoQuadro`; `pacoteMalformadoIgnorado`; `delayInicial` (RTT 60, jitter 10 → 3; RTT 1000 → 10; RTT 0 → 2).
- [ ] Implementar. `initial = ceil((rtt/2 + 2*jitter) * fps/1000)`, limitado a 2..10. Pacote leva todos os comandos não confirmados, até 60.
- [ ] Rodar testes; commit `feat(net): adiciona sincronia por atraso fixo`.

### Task 7: Servidor de convites

**Files:** Create: `server/*`

**Interfaces — Produces:**
- `POST /rooms` → `201 {code, token}`
- `POST /rooms/{code}/join` → `200 {token}` | `404` | `409`
- `GET /rooms/{code}/ws` com `Authorization: Bearer {token}` → repassa `{type:"offer"|"answer"|"ice"|"peer", ...}` ao outro lado
- `GET /rooms/{code}/ice` com o mesmo cabeçalho → `{iceServers}`; sem segredo TURN configurado, só `stun:stun.cloudflare.com:3478`

- [ ] Testes em `node --test`: formato do código (6 de `ABCDEFGHJKMNPQRSTUVWXYZ23456789`), expiração em 10 min, segundo convidado recebe 409, token errado recebe 401, reconexão com o mesmo token, limite de 10 tentativas por minuto por IP, mensagem acima de 64 KB recusada.
- [ ] Implementar com Durable Object SQLite e WebSocket com hibernação; lógica da sala em módulo puro.
- [ ] Rodar testes e `wrangler dev` local; commit `feat(server): adiciona servidor de convites`.

### Task 8: Conexão e sessão online

**Files:** Create: `net/SignalingClient.kt`, `PeerLink.kt`, `NetSession.kt`; Test: `test/net/NetSessionTest.kt`

**Interfaces — Consumes:** Tarefas 1, 2, 6 e 7. **Produces:**
```kotlin
interface Link { fun sendFast(b: ByteArray); fun sendReliable(b: ByteArray); var onMessage: (ByteArray) -> Unit; var onState: (LinkState) -> Unit }
interface CorePort { fun save(): ByteArray; fun load(b: ByteArray): Boolean; fun hash(): Long }
class NetSession(link: Link, core: CorePort, isHost: Boolean, gameId: String, gameName: String, versions: Versions) {
  val state: StateFlow<NetState>   // Connecting, Syncing, Playing, Waiting, Paused, Reconnecting, Failed(message), Ended
}
```
- [ ] Testes com `Link` falso: jogo diferente e versão diferente dão as mensagens exatas; os dois carregam o estado antes do quadro 0; divergência no quadro 300 leva a reenvio; terceira em 5 min encerra; queda abaixo de 60 s retoma, acima encerra; pausa por segundo plano chega ao outro lado; espera acima de 500 ms vira `Waiting`.
- [ ] Implementar. Canal rápido `ordered=false, maxRetransmits=0`; estado comprimido em blocos de 16 KB no canal confiável.
- [ ] Rodar testes; commit `feat(net): adiciona partida online`.

### Task 9: Telas do convite

- [ ] Host: código, compartilhar e aguardando. Convidado: digitar código. No jogo: "Aguardando amigo", pausa e reconexão. O save do convidado não é gravado; save rápido some online.
- [ ] `BuildConfig.SERVER_URL` vem de `gradle.properties` (`snesjunto.serverUrl`).
- [ ] Verificar partida entre dois processos no emulador, com `wrangler dev`.
- [ ] Commit `feat(ui): adiciona convite e partida online`.

### Task 10: Publicação e APK

- [ ] Tela de licenças com o texto do Snes9x e das bibliotecas.
- [ ] Keystore em `%USERPROFILE%\.snesjunto\`, senha gerada em arquivo ao lado, ambos fora do git. Avisar o usuário sobre o backup.
- [ ] Com autorização: usuário faz login no Cloudflare e cadastra o segredo TURN; publicar e gravar a URL.
- [ ] `./gradlew testDebugUnitTest assembleRelease`; `apksigner verify`; instalar o release no emulador e abrir um jogo.
- [ ] Revisão final do diff; commit `build: gera APK de release`.
- [ ] Entregar o APK e um roteiro curto de teste real no S25+ e com o amigo.
