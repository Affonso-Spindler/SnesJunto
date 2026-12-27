# SnesJunto: até 4 jogadores online

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a partida online aceita até 4 jogadores. O host é o controle 1 e os convidados são os controles 2 a 4, pelo multitap do SNES. Exemplo: Super Bomberman com 4 pessoas, cada uma no seu celular.

**Architecture:** estrela com o host no centro. Cada convidado tem uma única conexão WebRTC, com o host. O host repassa a cada convidado os comandos dos outros assim que chegam, sem esperar o quadro fechar. Assim, com 2 jogadores, a latência fica igual à de hoje. O lockstep passa de "local + remoto" para um fluxo de comandos por jogador. O servidor guarda vagas numeradas e encaminha a sinalização pelo número da vaga.

**Spec:** `docs/superpowers/specs/2026-12-26-quatro-jogadores-design.md`, que estende a spec base `docs/superpowers/specs/2026-12-25-snesjunto-design.md` sem alterá-la.

## Decisões

| Tema | Decisão | Alternativa descartada |
|---|---|---|
| Topologia | Estrela: host ↔ cada convidado | Malha (N·(N-1)/2 conexões, sinalização entre convidados, NAT pior) |
| Repasse | O host repassa cada fluxo de comandos assim que chega | Pacote do quadro fechado: com 2 jogadores, a latência do convidado vira a ida e volta inteira |
| Multitap | O host escolhe ao convidar: "2 jogadores" (padrão, sem multitap) ou "até 4" (multitap na porta 2) | Multitap sempre ligado: alguns jogos se comportam mal com o multitap conectado |
| Início | Sala de "até 4": sala de espera. Quem entra vê as vagas e espera. O host toca em "Começar" (habilitado com 1+ convidado) e manda o estado a todos de uma vez. Sala de 2: começa sozinha quando o convidado conecta, como hoje | Começar no primeiro convidado: a tela do convite some e quem chega depois força um reenvio do estado |
| Entrada tardia | Depois do "Começar", as vagas livres continuam abertas: quem chega entra com o jogo em andamento e o host reenvia o estado a todos (mesmo caminho da divergência). A volta de quem caiu usa o mesmo caminho | Fechar a sala no "Começar" |
| Vaga vazia | Controle sem ninguém = máscara 0. No jogo, o personagem fica parado: o SNES não avisa que o controle saiu e não passa o personagem para o computador | — |
| Queda de convidado | Duas etapas. **10 s:** os outros esperam (cobre oscilação de rede sem reenviar o estado). Depois, o host anuncia `Leave` e o controle vale 0 a partir de um quadro combinado; o jogo segue e a vaga continua reservada ao token. **60 s:** o host manda `release` e a vaga fica livre | Esperar 60 s com todos travados; encerrar a partida para todos |
| Volta com o mesmo código | O app guarda o próprio ticket (código, token, vaga). Ao entrar de novo com o mesmo código, manda o token e o servidor devolve a mesma vaga, mesmo com o app fechado e reaberto, antes ou depois do `Leave`. Depois do `release` (60 s), a vaga está livre e quem chega com o código a ocupa (inclusive em outro aparelho). O host não faz nada | Vagas presas ao token para sempre: quem fecha o app perde a vaga, e a sala cheia recusa a volta |
| Saída voluntária (`Bye` do convidado) | `Leave` e `release` na hora, sem esperar. O app apaga o ticket guardado | Encerrar a partida para todos, como hoje |
| Convidado recusado (`Reject` de versão ou de jogo) | O host libera a vaga na hora (`release`) | Vaga presa até expirar |
| Capacidade no convidado | `POST /rooms/:c/join` devolve `players`. O link e o código não mudam | Capacidade no link; capacidade no `Hello` |
| Atraso | Só o host decide `D`. O `Delay` mandado pelo convidado é um pedido. Na entrada tardia e na volta, o host recalcula `D` com o novo pior par, mas nunca abaixo do `D` atual | Cada lado sobe `D` sozinho, como hoje |
| Queda do host | Encerra para todos, como hoje | Migração de host (complexa, fora de escopo) |
| Save/load | Só o host, como hoje; carregar leva todos juntos | — |
| Compatibilidade | `PROTOCOL` 1 → 2. Apps 1.x e 2.x não jogam juntos ("Atualizem os dois…" vira "Atualizem todos…"). O servidor novo continua atendendo os apps 1.x | Servidor separado por versão |

**Atraso `D`.** O comando do convidado `i` chega ao convidado `j` em `ida_i + ida_j`, passando pelo host. O host mede a ida e volta de cada convidado e usa o pior par:
`D = ceil(((rtt_a + rtt_b) / 2 + 2 · jitter_max) · fps / 1000)`, onde `a` e `b` são os dois piores convidados, entre 2 e 10 quadros.
Com 1 convidado, o par vira (host, convidado) e a fórmula volta a `rtt/2 + 2·jitter`, igual a hoje.

**Trade-off assumido:** o jogo anda no ritmo da pior conexão. Com 4 pessoas, `D` tende a subir. Um convidado em 4G atrasa todos.

## Global Constraints

- Tudo da spec original continua valendo: uma thread no núcleo, nenhuma ROM no repositório, Conventional Commits com coautoria.
- O modo solo e a partida de 2 jogadores continuam idênticos para o usuário.
- O multitap só é ligado quando a sala é de "até 4". A configuração é igual em todos os aparelhos antes do primeiro estado.
- Publicar o servidor exige autorização do usuário naquele momento. **O deploy do servidor vem antes da publicação do APK**, e o servidor novo precisa atender os apps 1.x (Task 2).
- Mensagens novas seguem a tabela da Task 9.

## Review Focus

1. Perda, duplicação e reordenação de pacotes com 4 fluxos e repasse pelo host: o resultado é idêntico em todos (Task 5).
2. Convidado entra com o jogo rodando: todos recebem o mesmo estado e ninguém fica em outra época (Task 7).
3. Convidado 3 cai e não volta: depois de 10 s, os outros seguem com o controle 3 em 0, a partir do mesmo quadro em todos; aos 60 s a vaga é liberada (Tasks 5 e 7).
4. Divergência em apenas um convidado: o host reenvia a todos, não só a ele (Task 7).
4a. Convidado fecha o app no meio da partida e entra de novo com o mesmo código: volta para o mesmo controle, sem ação do host, antes e depois do `Leave` (até 60 s) (Tasks 2, 3 e 7). Um token antigo nunca toma a vaga de quem a ocupou depois do `release`.
5. App 1.x com o servidor novo: criar, entrar e conectar funcionam como antes (Task 2).
6. Jogo sem suporte a multitap em sala de 2: o multitap fica desligado e nada muda (Task 1).

## Arquivos

```
app/src/main/cpp/core_bridge.cpp            pads[5], multitap
app/src/main/java/com/affonso/snesjunto/
  core/   SnesCore (runFrame com 4 pads, setMultitap), InputSource (FrameInputs com 4), EmulationLoop, GameSession
  net/    Lockstep (N fluxos), Packets (v2), DelayPolicy (pior par), NetSession (host com N pares),
          PeerLink (uma por par), PeerHub (novo, host), SignalingClient (vagas e endereçamento),
          SavedTickets (novo, volta com o mesmo código)
  ui/     AppViewModel, InviteScreens, GameScreen
server/src/  room.ts (vagas), index.ts (endereçamento), test/
```

---

### Task 1: Núcleo com 4 controles e multitap

**Files:** Modify: `cpp/core_bridge.cpp`, `core/SnesCore.kt`, `core/InputSource.kt`, `core/EmulationLoop.kt`, `core/GameSession.kt`; Test: `androidTest/core/SnesCoreTest.kt`, `androidTest/core/TestRom.kt`

**Interfaces — Produces:**
```kotlin
data class FrameInputs(val pads: IntArray)          // tamanho 4; índice 0 = controle 1
object SnesCore {
  fun runFrame(p1: Int, p2: Int, p3: Int, p4: Int)  // evita alocar por quadro
  fun setMultitap(on: Boolean)                       // chamar logo após load, antes do 1º quadro
}
```
Como o snes9x libretro faz: com a porta 0 em `JOYPAD` e a porta 1 em `RETRO_DEVICE_JOYPAD_MULTITAP`, o núcleo consulta as portas libretro 0 (controle 1) e 1–4 (multitap). O controle 2 continua na porta 1. `Settings.MultiPlayer5Master` já vem `TRUE` (`libretro.cpp:1751`).

- [ ] `core_bridge.cpp`: `g_pads[5]`; `onInput` aceita `port <= 4`; `runFrame` recebe 4 máscaras (`g_pads[1..4]` = controles 2..5, com o 5 sempre 0); `setMultitap` chama `retro_set_controller_port_device(1, on ? MULTITAP : JOYPAD)`; `shutdown` zera tudo.
- [ ] `FrameInputs` com 4 pads. `solo` = `[pad, 0, 0, 0]`. Ajustar `EmulationLoop.run` e os chamadores.
- [ ] `TestRom`: com o multitap ligado, ler também os controles 3 e 4 (protocolo do multitap: `$4201` bit 7 e leitura serial de `$4017`) e acumular na WRAM.
- [ ] Testes: `controle3e4AlteramEstadoComMultitap`; `controle3e4IgnoradosSemMultitap`; `multitapDeterministico` (10.000 quadros, 4 pads de semente fixa, duas vezes, hashes iguais); os 5 testes atuais continuam passando.
- [ ] `JogosReaisTest`: se houver Super Bomberman na pasta de teste, conferir que com o multitap ligado o menu oferece 4 jogadores (hash muda com o p3).
- [ ] Commit `feat(core): suporta 4 controles pelo multitap`.

### Task 2: Servidor com vagas numeradas

**Files:** Modify: `server/src/room.ts`, `server/src/index.ts`; Test: `server/test/room.test.ts`, `server/test/integration.test.ts`

**Interfaces — Produces:**
```ts
type Slot = 1 | 2 | 3;                      // vaga = controle - 1 (controles 2..4)
type Role = "host" | `g${Slot}`;
interface Room { hostToken: string; guests: (string | null)[]; capacity: 2 | 4; lastUsed: number }
// POST /rooms           corpo opcional {"players": 2|4}; sem corpo = 2 (apps 1.x)
// POST /rooms/:c/join   corpo opcional {"token": "..."} -> { token, slot, players }
//                       token de uma vaga desta sala -> a mesma vaga e o mesmo token (volta)
//                       sem token, ou token desconhecido -> primeira vaga livre, token novo
// WS host -> servidor: {"type":"release","slot":n}  libera a vaga (não é repassado)
// WS: convidado -> host: servidor acrescenta "from": slot (sobrescreve o que vier)
//     host -> convidado: exige "to": slot; sem "to" e capacity 2 -> vaga 1 (apps 1.x)
//     {"type":"peer","online":bool,"slot":n}  para o host; para o convidado, só o host (sem slot)
```
- [ ] `room.ts`: `newRoom(now, capacity)`, `join` ocupa a primeira vaga livre e devolve `"full"` quando acabaram; `roleOf` devolve `g1..g3`. O token é o segredo de reconexão: `join(room, now, token?)` com o token de uma vaga devolve a mesma vaga, mesmo com a sala cheia. `release(room, slot)` zera a vaga; o token antigo deixa de valer e, se voltar, é tratado como convidado novo.
- [ ] `room.ts`: uma sala gravada no formato antigo (`guestToken`, criada antes do deploy) é lida como capacidade 2, com `guestToken` em `guests[0]`. Assim o deploy não derruba as partidas abertas.
- [ ] `index.ts`: `release` só é aceito do host, com `slot` válido; fecha o WebSocket daquela vaga (`4001`, "vaga liberada"). Uma nova conexão com o mesmo token continua derrubando a anterior (`4000`, já existe), o que cobre o app reaberto com o WebSocket velho ainda pendurado.
- [ ] `index.ts`: tags por papel, `others` vira roteamento (host → `g{to}`; convidado → host), `webSocketClose` avisa o host com o `slot`. `relayable` aceita os campos `to`/`from`.
- [ ] Testes de `room`: `capacidade4AceitaTresConvidados`; `quartoConvidadoRecebeFull`; `semCorpoCapacidade2`; `voltaComTokenMesmaVaga`; `voltaComSalaCheia`; `tokenDeOutraSalaGanhaVagaNova`; `releaseLiberaVaga`; `tokenAntigoAposReleaseNaoTomaVagaOcupada`; `joinDevolveCapacidade`; `salaNoFormatoAntigoViraCapacidade2`.
- [ ] Testes de integração da volta: `releaseSoDoHost`; `releaseNaoERepassado`; `releaseFechaWsDaVaga`.
- [ ] Testes de integração: `convidadoNaoFalaComConvidado`; `hostEnderecaPorVaga`; `fromNaoPodeSerForjado`; `cliente1xSemToFunciona` (host sem `to`, capacidade 2).
- [ ] Rodar `npm test` em `server/`; commit `feat(server): salas com até 3 convidados`.
- [ ] **Deploy só com autorização do usuário**, antes de qualquer APK 2.x sair.

### Task 3: Sinalização endereçada no app

**Files:** Modify: `net/SignalingClient.kt`; Create: `net/SavedTickets.kt`; Test: `test/net/SignalingClientTest.kt` (novo, só a parte pura), `test/net/SavedTicketsTest.kt`

**Interfaces — Produces:**
```kotlin
data class Ticket(val code: String, val token: String, val slot: Int, val players: Int)   // host: slot 0
class SignalingClient {
  suspend fun create(players: Int): Ticket
  suspend fun join(code: String): Ticket
  fun open(ticket: Ticket): SignalHub
}
/** Separa o WebSocket por par. Para o convidado, há um único par: o host (0). */
interface SignalHub { var onPeer: (slot: Int, online: Boolean) -> Unit; fun peer(slot: Int): Signal; fun close() }
```
- [ ] `SignalHub` lê `from`/`slot` e entrega a mensagem ao `Signal` daquele par. Ao enviar, o host põe `to`.
- [ ] `409` → "Essa partida já está cheia."
- [ ] `SavedTickets` (novo, `net/SavedTickets.kt`, `SharedPreferences`): guarda o último ticket de convidado (`code`, `token`, `slot`, `savedAt`). `join(code)` manda o token guardado quando o código é o mesmo. Apaga ao fim normal da partida (`Ended`), na saída voluntária e quando o servidor responde com outra vaga. O app não sabe quando a sala expira (o servidor estende o prazo enquanto alguém está conectado): guarda por até 10 min sem uso, como referência, e descarta o ticket se o servidor responder `404` ou devolver outra vaga.
- [ ] `SignalHub.release(slot)` (só host).
- [ ] Testes puros de `SavedTickets` com armazenamento falso: `mandaTokenSoParaOMesmoCodigo`; `descartaCom404`; `descartaComOutraVaga`; `apagaAoEncerrar`; `apagaNaSaidaVoluntaria`; `guardaSoOUltimo`.
- [ ] Teste: `separaMensagensPorVaga`; `hostEnviaComTo`; `convidadoEnviaSemTo`.
- [ ] Commit `feat(net): sinalização por vaga`.

### Task 4: Uma `PeerLink` por convidado

**Files:** Modify: `net/PeerLink.kt`, `net/Link.kt`; Create: `net/PeerHub.kt`; Test: `androidTest/net/PeerLinkTest.kt`

**Interfaces — Produces:**
```kotlin
/** Host: uma conexão por convidado. Convidado: uma única conexão, com o host (slot 0). */
interface Hub {
  var onMessage: (slot: Int, ByteArray) -> Unit
  var onState: (slot: Int, LinkState) -> Unit
  fun sendFast(slot: Int, b: ByteArray); fun sendReliable(slot: Int, b: ByteArray)
  fun close()
}
```
- [ ] `PeerLink` passa a receber um `Signal` de um par só e deixa de ler `peer` (o `PeerHub` repassa `onPeer`). A lógica de oferta e reconexão não muda.
- [ ] `PeerHub` cria a `PeerLink` de uma vaga no primeiro `peer online` e a mantém até `close`. Um `peer online` de uma vaga cuja `PeerLink` morreu (app do convidado reaberto) cria outra no lugar. A `PeerConnectionFactory` é compartilhada entre as conexões.
- [ ] O convidado usa um `Hub` de um par só (adaptador fino sobre `PeerLink`).
- [ ] Teste instrumentado: `hostConectaTresConvidados` (sinalização em memória); `quedaDeUmNaoDerrubaOsOutros`.
- [ ] Commit `feat(net): host conecta vários convidados`.

### Task 5: Lockstep com N fluxos e repasse

**Files:** Modify: `net/Lockstep.kt`; Test: `test/net/LockstepTest.kt`

**Modelo:** um fluxo de máscaras por controle (0..3). Cada aparelho produz o seu fluxo e precisa de todos os ativos para rodar o quadro `f`. O convidado manda o próprio fluxo ao host. O host manda a cada convidado o seu fluxo e os dos outros convidados, à medida que chegam. Cada destino tem seu "confirmado até", por fluxo.

**Pacote v2:** `tipo(1)=2 época(1) n(1)` e, para cada fluxo: `controle(1) confirmado(4) início(4) quantidade(1) máscaras(2 cada)`. "Confirmado" é o que quem envia já recebeu daquele fluxo. No pior caso (4 fluxos × 60 quadros) são 3 + 4 × 10 + 480 = 523 bytes, abaixo do MTU.

```kotlin
class Lockstep(me: Int, isHost: Boolean, delay: Int) : InputSource {
  fun resetTo(frame: Int, delay: Int, epoch: Int, active: Set<Int>)
  fun submitLocal(frame: Int, mask: Int)
  fun packetFor(peer: Int): ByteArray            // o que falta confirmar para esse destino
  fun onPacket(from: Int, data: ByteArray)
  fun scheduleLeave(player: Int, atFrame: Int)   // a partir daí o controle vale 0 e não é esperado
  fun scheduleDelay(...); fun schedulePause(...); fun clearPause()
  override fun inputsFor(frame: Int): FrameInputs?
}
```
- [ ] O convidado só aceita fluxos vindos do host (`from == 0`). O host só aceita de cada convidado o fluxo do próprio controle.
- [ ] O host repassa os fluxos recebidos: `packetFor(j)` inclui os fluxos de todos menos `j`.
- [ ] Testes (existentes adaptados a 2 jogadores, mais): `quatroJogadoresMesmoResultado` (rede simulada com perda de 30%, duplicação e reordenação; as sequências de `FrameInputs` são iguais nos 4); `repasseNaoEsperaQuadroFechado` (o comando do convidado 1 chega ao 2 antes do convidado 3 mandar o dele); `saidaDeJogadorNoMesmoQuadro`; `controleInativoValeZero`; `convidadoIgnoraFluxoForjado`; `doisJogadoresIgualAoV1` (mesma sequência do `Lockstep` antigo).
- [ ] Commit `feat(net): lockstep para até 4 jogadores`.

### Task 6: Mensagens v2

**Files:** Modify: `net/Packets.kt`; Test: `test/net/PacketsTest.kt`

- [ ] `Hello` ganha `slot: Int`. A capacidade vem do `join` (Task 2), não do `Hello`.
- [ ] `StateBegin` ganha `active: Int` (máscara de bits dos controles ativos).
- [ ] `Pause`, `Resume` e `Emoji` ganham `from: Int`. O host repassa os três a todos. No `Pause` mandado pelo convidado, o `frame` é ignorado: o host escolhe o quadro.
- [ ] `Delay` não muda de formato. Do convidado para o host, é um pedido. Do host para os convidados, é o valor que passa a valer.
- [ ] Novas: `Leave(player, frame)` (o host anuncia a saída de um controle) e `Peers(mask)` (quem está conectado, para a tela).
- [ ] Testes de ida e volta para cada mensagem; `rejeitaBytesSobrando`.
- [ ] Commit `feat(net): mensagens da partida com vários jogadores`.

### Task 7: `NetSession` com vários pares

**Files:** Modify: `net/NetSession.kt`, `net/DelayPolicy.kt`, `net/Link.kt`; Test: `test/net/NetSessionTest.kt`

O estado de cada par sai para uma classe `Peer` (hello aceito, pronto na época, medições, hashes, pausa, `disconnectedAt`). O convidado tem um único `Peer`, o host. O fluxo do convidado não muda.

- [ ] **Sala de espera (só "até 4"):** `Hello` válido → medir a rede → `Peers(mask)` a todos. Nada de estado ainda. `start()` (botão "Começar" do host, exige 1+ convidado com a rede medida) → `D` pelo pior par entre todos → `sendState` para todos, época 1. Sala de 2: `start()` automático no primeiro `Hello`, como hoje.
- [ ] **Entrada depois do início:** `Hello` válido de um convidado → medir a rede dele → `sendState` para **todos** os conectados, com uma época nova e `D` recalculado pelo pior par, nunca abaixo do atual. O jogo só volta a andar quando todos mandarem `Ready` daquela época. Quem não responder em 10 s é tratado como queda normal (Leave em 10 s, release em 60 s). Um convidado caído que ainda não recebeu `Leave` continua no `active`: o estado chega a ele quando voltar.
- [ ] **`DelayPolicy.initial(rtts: List<Rtt>, fps)`** com a regra do pior par. Teste: com um convidado, dá o mesmo valor da fórmula atual.
- [ ] **Hash:** o host compara o seu com o de cada convidado. Qualquer diferença → `sendState` para todos. O limite de 3 divergências em 5 minutos continua por partida.
- [ ] **Pausa:** quem pausa avisa o host. O host escolhe o quadro, anuncia `Pause(from, frame)` a todos e só retoma quando ninguém estiver pausado (cada `Resume(from)` tira um da lista).
- [ ] **Atraso:** só o host sobe `D` e anuncia. Ele decide pelas esperas que vê e pelos `Delay` que os convidados mandam como pedido. O convidado nunca aplica o próprio pedido.
- [ ] **Queda de convidado:** `Reconnecting` mostra quem caiu e todos esperam. Aos 10 s, `Leave(player, frame)` para todos e o jogo segue com o controle em 0. A vaga continua reservada ao token. Aos 60 s, `release(slot)` no servidor. Na sala de espera, a vaga é liberada 10 s depois da queda (não há jogo a proteger).
- [ ] **Saída voluntária:** `Bye` do convidado → `Leave` e `release` na hora.
- [ ] **Recusa:** `Reject` de versão ou de jogo para um convidado → `release` da vaga na hora. Os outros não são afetados.
- [ ] **Volta:** um `Hello` de uma vaga já conhecida (app reaberto, mesmo token) zera o `Peer` daquela vaga e segue o caminho da entrada tardia: `sendState` para todos, época nova, controle ativo de novo no `active`. Vale antes e depois do `Leave`, até o `release`. Depois do `release`, quem chega na vaga é um convidado novo pelo mesmo caminho. Nenhuma ação do host em nenhum dos casos.
- [ ] **Queda do host:** os convidados encerram, como hoje.
- [ ] `NetState.Waiting`/`Reconnecting`/`Paused` ganham `players: Set<Int>` para a tela dizer quem.
- [ ] Testes com `Hub` falso e relógio controlado: `tresConvidadosSincronizam`; `salaDeEsperaSoComecaNoStart`; `startSemConvidadoRecusado`; `salaDe2ComecaSozinha`; `entradaTardiaReenviaATodos`; `divergenciaEmUmReenviaATodos`; `pausaDoConvidado3PausaTodos`; `resumeDeUmNaoRetomaComOutroPausado`; `quedaEsperaAte10s`; `quedaDe10sTiraControle`; `releaseAos60s`; `quedaComVoltaAntesDe10sRetoma`; `voltaComAppReabertoReenviaATodos`; `voltaDepoisDoLeaveReativaControle`; `quedaNaSalaDeEsperaLiberaEm10s`; `byeDoConvidadoSaiNaHora`; `rejectLiberaVaga`; `readyNaoRespondidoViraQueda`; `entradaTardiaComCaidoMantemAtivo`; `entradaTardiaNaoBaixaD`; `delayDoConvidadoEPedido`; `quedaDoHostEncerraTodos`; os testes atuais de 2 jogadores continuam passando.
- [ ] Commit `feat(net): partida online com até 4 jogadores`.

### Task 8: Ligar tudo no app

**Files:** Modify: `ui/AppViewModel.kt`, `core/GameSession.kt`

- [ ] `invite(game, players)`: `create(players)`, `setMultitap(players == 4)` antes do primeiro quadro, `PeerHub`.
- [ ] `join`: usa `SavedTickets` (manda o token guardado e salva o ticket recebido); o slot vem do `Ticket`; o controle local é `slot + 1`; `setMultitap(ticket.players == 4)` antes do primeiro quadro.
- [ ] `PROTOCOL = 2`.
- [ ] Ao sair do online (o host continua sozinho), desligar o multitap só se o jogo for reiniciado; no meio do jogo, manter.
- [ ] Commit `feat(ui): liga a partida de até 4 jogadores`.

### Task 9: Telas e mensagens

**Files:** Modify: `ui/InviteScreens.kt`, `ui/GameScreen.kt`, `ui/LibraryScreen.kt`, `net/InviteLink.kt`

- [ ] Ao tocar em "Chamar amigos": escolher "2 jogadores" ou "Até 4 (multitap)", com a dica "Use 4 só em jogos com suporte a multitap".
- [ ] Sala de "até 4", host: código, "Mandar convite" e as vagas ("Controle 2: conectado", "Controle 3: aguardando…"). Botão "Começar" desabilitado até o primeiro convidado conectar; com vagas livres, o botão diz "Começar com N jogadores". O convite continua valendo depois do início.
- [ ] Sala de "até 4", convidado: "Você é o controle N", as mesmas vagas e "Esperando o host começar…".
- [ ] Sala de 2: tela igual à de hoje, começa sozinha.
- [ ] No jogo, um selo "Você é o controle N" por 3 s ao começar.
- [ ] Emojis mostram o número de quem mandou.

| Situação | Mensagem |
|---|---|
| Sala cheia | "Essa partida já está cheia." |
| Esperando um jogador | "Aguardando o controle N…" |
| Jogador caiu | "O controle N caiu. Esperando ele voltar…" |
| Convidado caiu (no próprio aparelho) | "A conexão caiu. Para voltar, entre de novo com o código XXXX." |
| Jogador voltou | "O controle N voltou." |
| Jogador não voltou em 10 s | "O controle N não voltou. O jogo segue sem ele até ele entrar de novo." |
| Jogador saiu (`Bye`) ou vaga liberada (60 s) | "O controle N saiu. O jogo segue sem ele." |
| Versões diferentes | "Atualizem todos para a mesma versão." |
| Convidado sem o arquivo | Host: "O controle N precisa do mesmo arquivo de: X". Convidado: igual a hoje |

- [ ] Commit `feat(ui): convite e avisos para vários jogadores`.

### Task 10: Documentação

- [ ] Spec da feature (`docs/superpowers/specs/2026-12-26-quatro-jogadores-design.md`, sem alterar a spec base): registrar que o multitap e os "mais de 2 jogadores" deixam de ser não-objetivos; descrever a topologia, o `D` pelo pior par, a entrada tardia e a queda de convidado (10 s para o `Leave`, 60 s para o `release`).
- [ ] README: como convidar 3 pessoas e quais jogos usam multitap.
- [ ] Commit `docs: partida online com até 4 jogadores`.

### Task 11: Testes reais

- [ ] 4 aparelhos em Wi-Fi: Super Bomberman por 30 min, cada um no seu controle.
- [ ] 2 em Wi-Fi e 2 em 4G/5G: anotar o `D` inicial e o final e as esperas por minuto.
- [ ] Um convidado entra no meio, sai e volta.
- [ ] Convidado fecha o app (forçar parada) e entra de novo pelo link: antes de 10 s e entre 10 s e 60 s. Nos dois casos volta como o mesmo controle, sem tocar no host. Depois de 60 s, entra na primeira vaga livre.
- [ ] Oscilação curta de Wi-Fi (desligar e ligar em menos de 10 s): ninguém perde o controle e o estado não é reenviado.
- [ ] Sala de 4 cheia: um convidado cai, passa dos 60 s e outra pessoa entra no lugar dele com o código.
- [ ] Super Bomberman: com um jogador fora, o boneco dele fica parado e a partida segue.
- [ ] Um app 1.x e um 2.x tentam jogar juntos: mensagem de versão.
- [ ] Um app 1.x com o servidor novo, em partida de 2.

## Riscos

- **Latência:** o convidado ↔ convidado passa pelo host (duas idas). É o custo da estrela. Se o host estiver em 4G, todos sofrem: na tela do convite, sugerir que convide quem estiver na melhor rede.
- **Upload do host:** são 3 fluxos pequenos (~30 KB/s no total) e, na sincronia, 3 cópias do estado comprimido de uma vez. Não deve ser problema, mas a entrada tardia pausa todos por alguns segundos.
- **TURN:** até 3 conexões por partida pelo TURN da Cloudflare. Conferir a cota do plano.
- **Multitap em jogo sem suporte:** por isso é opcional e o padrão é 2.
- **Tamanho da mudança:** o `NetSession` (349 linhas) é o ponto mais arriscado. A extração de `Peer` (Task 7) vem com os testes de 2 jogadores passando antes de qualquer regra nova.
