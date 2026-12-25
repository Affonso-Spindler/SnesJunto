# SnesJunto — Design

Data: 2026-12-25 · Situação: aguardando aprovação

"SnesJunto" é nome provisório.

Marcação: **[pedido]** = dito pelo usuário. **[proposta]** = decisão minha, aberta a correção.

## Contexto e propósito

App Android para jogar SNES, principalmente Bomberman, com um amigo pela internet.
Cada um está na sua casa, no próprio Android, com o app instalado. O usuário é o
host e o amigo entra como controle 2. O APK é compartilhado diretamente, sem venda.

O RetroArch já cobre quase tudo isso. Este app se justifica por ser simples:
**abrir, convidar, jogar**.

## Objetivos

1. **[pedido]** Rodar jogos de SNES no Android.
2. **[pedido]** Reconhecer controle Bluetooth.
3. **[pedido]** Apontar uma pasta e listar os jogos dela.
4. **[pedido]** Ser host e chamar um amigo, que joga como controle 2.
5. **[pedido]** Gerar um APK para compartilhar com o amigo.

**Sucesso:** os dois terminam uma sessão de 30 minutos de Super Bomberman, cada
um em sua rede, sem divergência visível entre as telas.

## Fora do escopo

- Venda ou publicação em loja (a licença do Snes9x proíbe uso comercial).
- Baixar, incluir ou transferir ROMs, inclusive de um jogador para o outro.
- Mais de 2 jogadores, multitap, espectadores, chat de voz ou texto.
- Dois controles no mesmo celular.
- Contas, lista de amigos, trapaças, filtros de imagem, outros consoles.
- Rollback. A base (estado salvável e núcleo determinístico) permite evoluir depois.

**Seria um fracasso se:** convidar exigisse configurar IP, porta ou roteador; ou se
os jogos divergissem em silêncio, cada um vendo uma partida diferente.

## Abordagens consideradas

| Abordagem | A favor | Contra |
|---|---|---|
| **1. Sincronizado com atraso fixo (escolhida pelo usuário)** | Simples, estável, pouca internet | Atraso constante; pausa se a rede engasgar |
| 2. Rollback | Resposta mais imediata | Bem mais trabalho; saltos em rede ruim |
| 3. Transmitir a tela | Só o host precisa do jogo | Mais atraso para o amigo |

## O que o usuário vê

```
Biblioteca                      Convite (host)
+------------------------+      +------------------------+
| Meus jogos       [cfg] |      | Super Bomberman        |
| [ Entrar com código ]  |      |                        |
|------------------------|      |       K7M 4QX          |
| Super Bomberman        |      |  [ Compartilhar ]      |
| Super Mario World      |      |                        |
| ...                    |      |  Aguardando amigo...   |
+------------------------+      +------------------------+
 toque no jogo -> [Jogar sozinho] [Chamar amigo]
```

1. Na primeira abertura, o app pede a pasta dos jogos.
2. O host toca no jogo, depois em "Chamar amigo", e manda o código pelo WhatsApp.
3. O amigo toca em "Entrar com código". O app acha o mesmo jogo na pasta dele.
4. O jogo começa do zero nos dois. O host é o controle 1; o amigo, o controle 2.

Cada um usa seu próprio controle Bluetooth normalmente: a porta no jogo é definida
pelo papel na partida, não pelo aparelho.

## Requisitos por parte

### Biblioteca
- Pasta escolhida pelo seletor do sistema (SAF), com permissão persistente.
- Inclui subpastas. Aceita `.sfc`, `.smc` e `.zip` com uma única ROM. **[proposta]**
- Lista em ordem alfabética, com nome vindo do arquivo; sem capas. **[proposta]**
- Atualiza ao abrir o app e por botão. Se a pasta sumir, pede outra.
- Identidade do jogo: SHA-256 da ROM descompactada e sem o cabeçalho de 512 bytes.

### Controles
- Detecta gamepads pelo `InputDevice` do Android, inclusive conectados durante o jogo.
- Mapeamento padrão por posição física, remapeável e salvo por modelo de controle.
- D-pad e analógico esquerdo funcionam como direcional.
- Controles na tela, escondidos quando há gamepad conectado. **[proposta]**
- Se o controle cair, solta todos os botões; sozinho, também pausa.

### Emulação
- Núcleo Snes9x na versão principal atual, pela interface libretro, fixado em um
  commit. Evitar o Snes9x 2010, que tem atalhos de velocidade.
- Compilado com NDK para `arm64-v8a` e `x86_64` (este, para testes no emulador).
- Todo acesso ao núcleo ocorre em uma única thread.
- Vídeo em OpenGL ES, proporção 4:3; áudio por Oboe em baixa latência.
- Ritmo definido pelo jogo (cerca de 60,1 quadros/s NTSC ou 50 PAL), não pela tela.
- O save do cartucho é gravado automaticamente. No modo solo há também um save
  rápido por jogo. **[proposta]**

### Partida online

**Conexão.** WebRTC com canal de dados não ordenado e sem retransmissão para os
comandos, e canal confiável para controle e estado. Tenta conexão direta e usa TURN
se ela for bloqueada.

**Início.** Os dois lados comparam versão do protocolo, versão do núcleo, opções do
núcleo e identidade do jogo. Com tudo igual, o host gera o estado inicial, envia, e
**os dois** o carregam antes do quadro 0.

**Quadros.** O comando lido no quadro `f` vale no quadro `f + D`, nos dois lados.
Cada pacote repete os comandos ainda não confirmados, para que a perda de um pacote
não trave o jogo. Se faltar o comando remoto de um quadro, a emulação espera; após
500 ms, aparece "Aguardando amigo". Nunca se adivinha um comando.

**Atraso `D`.** Calculado no início por metade da ida e volta medida mais uma margem
para variação, entre 2 e 10 quadros. Se houver esperas repetidas, o host anuncia um
`D` maior a partir de um quadro futuro; os quadros da transição repetem o último
comando. Durante a partida, `D` não diminui. A 60 quadros/s, 50 a 80 ms equivalem a
3 a 5 quadros. Isso é meta, a confirmar em teste real.

**Divergência.** A cada 300 quadros os lados comparam um hash do estado no mesmo
quadro. Se diferir, pausam, o host reenvia o estado e o jogo segue. Na terceira
divergência em 5 minutos, a partida termina com aviso.

**Pausa e quedas.** Qualquer um pode pausar, em um quadro combinado. App em segundo
plano conta como pausa. Se a conexão cair, há 60 s para reconectar e retomar pelo
estado do host; depois disso, o host pode continuar sozinho.

**Saves.** Só o host grava o save da partida. O save do amigo nunca é alterado.
Save rápido fica desativado online. **[proposta]**

### Servidor de convites
- Cloudflare Worker com um Durable Object por sala, em SQLite (plano gratuito).
- Apenas apresenta os aparelhos e emite credenciais TURN temporárias. Nenhum comando
  de jogo passa pelo Worker.
- Código de 6 caracteres, sem os ambíguos (0/O, 1/I/L), sorteado com gerador seguro.
  Vale 10 minutos sem uso e aceita um único convidado.
- A sala fica reservada aos dois durante a partida, por um segredo de reconexão.
- Limite de tentativas por IP. Não guarda nome, ROM nem histórico.
- A chave TURN fica como segredo no Worker, nunca no APK nem no git.

## Mensagens de erro obrigatórias

| Situação | O app diz |
|---|---|
| Código errado ou vencido | "Código inválido ou expirado. Peça um novo." |
| Amigo sem o jogo, ou com outra versão | "Você precisa do mesmo arquivo de: <nome>" |
| Versões diferentes do app | "Atualizem os dois para a mesma versão." |
| Sem conexão possível | "Não foi possível conectar. Tentem outra rede." |
| ROM inválida | "Este arquivo não abriu." e volta à lista |

## Tecnologia

- Kotlin e Jetpack Compose, como no PedalTrack; C++ com NDK e CMake para o núcleo.
- `minSdk` 29. Um só módulo Android, mais a pasta `server/` em TypeScript.
- WebRTC por biblioteca pré-compilada do Maven Central. O plano escolhe e fixa a
  versão, após confirmar o suporte a canal de dados.
- Pacote `com.affonso.snesjunto`. Pasta `Claude/SnesJunto`, com repositório próprio.
- Commits em Conventional Commits.

## Entrega do APK

- APK de release assinado. A chave de assinatura fica fora do git e precisa de
  backup: sem ela, não há como atualizar por cima do app instalado.
- O app traz a licença do Snes9x e os avisos das demais bibliotecas.
- **Risco:** desde 30/09/2026, o Google aplica no Brasil a verificação de
  desenvolvedor, inicialmente para lojas participantes. Um APK enviado diretamente
  pode exigir o "fluxo avançado" do Android, com espera de 24 h, ou uma conta de
  distribuição limitada. Testar cedo no aparelho do amigo.

## Testes

- **Unitários:** biblioteca e hash, mapeamento, protocolo de quadros (perda, atraso,
  duplicação e reordenação), cálculo de `D`.
- **Determinismo:** duas instâncias, mesmos comandos, 10 mil quadros, mesmos hashes;
  também após salvar e carregar o estado.
- **Servidor:** validade, sala cheia, limite de tentativas, reconexão.
- **Integração:** dois aparelhos com atraso e perda simulados.
- **Reais:** S25+ com controle Bluetooth; depois os dois celulares, em Wi-Fi e em 4G/5G.
- ROMs de teste automatizado: somente homebrew de licença livre.

## Ordem de construção

1. **Jogar sozinho:** núcleo, imagem, som, pasta e controles. Já gera um APK utilizável.
2. **Sincronia:** prova de determinismo e protocolo, com rede simulada.
3. **Online:** servidor, convite, conexão, quedas.
4. **Entrega:** assinatura, instalação no celular do amigo, partida real.

## Depende do usuário

- Autorizar a instalação do NDK e do CMake.
- Entrar na conta Cloudflare, ativar o TURN, cadastrar a chave como segredo e
  autorizar a publicação do servidor.
- Fornecer os próprios jogos e testar com o amigo.

## Fica a critério de quem constrói

Visual dentro do Material 3, posição dos botões na tela, formato binário dos pacotes
e organização interna das classes.

## Fontes

- [Cloudflare: preços do Realtime/TURN](https://developers.cloudflare.com/realtime/pricing/): 1.000 GB grátis por mês
- [Cloudflare: credenciais TURN](https://developers.cloudflare.com/realtime/turn/generate-credentials/)
- [Cloudflare: Durable Objects](https://developers.cloudflare.com/durable-objects/platform/pricing): 100 mil requisições grátis por dia
- [Android: verificação de desenvolvedor](https://developer.android.com/developer-verification)
- [Licença do Snes9x](https://github.com/snes9xgit/snes9x)
