# SnesJunto

Emulador de Super Nintendo para Android, feito para jogar com amigos pela internet: até 4 pessoas, cada uma no seu celular e no seu controle.

**[Baixar o APK](https://github.com/Affonso-Spindler/SnesJunto/releases/latest)**

> O app não traz nenhum jogo. Você precisa ter os seus próprios arquivos.

## O que ele faz

- Lê os jogos de uma pasta do celular (`.sfc`, `.smc` ou `.zip`).
- Reconhece controles Bluetooth e permite trocar os botões. Os botões aparecem na tela até você usar um controle, e voltam quando você toca na tela. Para deixá-los sempre visíveis, ligue **Sempre mostrar o controle na tela** nas Configurações.
- Salva e carrega o jogo na hora, sozinho ou na partida online.
- Chama até 3 amigos com um link, ou com um código de 6 caracteres.
- Troca emojis durante a partida online.

## Instalar

Precisa de Android 10 ou mais novo, em um celular de 64 bits (arm64).

1. No celular, abra a [página de downloads](https://github.com/Affonso-Spindler/SnesJunto/releases/latest) e baixe o arquivo `SnesJunto-….apk`.
2. Abra o arquivo baixado. Se o Android avisar que o navegador não pode instalar apps, toque em **Configurações**, permita e volte.
3. Toque em **Instalar**.
4. Abra o SnesJunto e escolha a pasta onde estão seus jogos.

Para atualizar, instale a versão nova por cima. Os saves continuam.

Se o celular bloquear a instalação:

- **Samsung:** o Bloqueador automático impede apps de fora da loja. Ele fica em Configurações > Segurança e privacidade. Se você o desligar para instalar, ligue de novo depois.
- **Play Protect:** pode avisar que não conhece o app, porque ele não está na Play Store.

## Jogar com um amigo

Todos precisam do SnesJunto na mesma versão e **do mesmo arquivo do jogo**.

1. **Quem convida:** toque no jogo, depois em **Chamar amigos**, escolha **2 jogadores** e toque em **Mandar convite**. Volte para o SnesJunto e deixe-o aberto na tela.
2. **Quem entra:** toque no link do convite. O app abre, procura o jogo e entra sozinho. Se o link não abrir o app, toque em **Entrar com código** e digite o código.

A partida começa sozinha quando os dois se conectam. Quem convidou é o controle 1.

Os celulares se conectam diretamente um ao outro, e algumas redes bloqueiam isso. Se não conectar, tentem outra rede, como trocar o 4G/5G pelo Wi-Fi.

## Jogar em 3 ou 4

Funciona só em jogos com suporte a multitap, o acessório que ligava mais controles ao Super Nintendo.

1. **Quem convida:** toque no jogo, depois em **Chamar amigos**, escolha **Até 4 (multitap)** e toque em **Mandar convite**. Mande o mesmo convite para as 3 pessoas.
2. **Quem entra:** igual à partida de 2. A tela mostra qual controle é o seu e espera quem convidou começar.
3. **Quem convidou** vê quem já entrou e toca em **Começar**. Dá para começar com 2 ou 3 jogadores: as vagas livres continuam abertas, e quem chegar depois entra com o jogo em andamento.

Quem convidou é o controle 1; quem entra fica com o primeiro controle livre, do 2 ao 4.

Alguns jogos conhecidos com multitap:

- **Super Bomberman** (e as continuações da série);
- **Secret of Mana**, até 3 jogadores;
- **NBA Jam**.

Na dúvida, teste: se o jogo não reconhecer os controles 3 e 4, ele não tem suporte. Em jogos de 1 ou 2 jogadores, prefira **2 jogadores**, porque alguns se comportam mal com o multitap ligado.

Na partida de 3 ou 4:

- os comandos passam pelo celular de quem convidou, e o jogo anda no ritmo da pior conexão. Quem convida deve estar na melhor rede, de preferência no Wi-Fi;
- se alguém cair, os outros esperam até 10 segundos. Depois, o jogo segue e o personagem dele fica parado;
- quem caiu ou fechou o app volta para o mesmo controle entrando de novo com o mesmo link ou código, em até 1 minuto. Depois disso, a vaga fica livre para qualquer pessoa com o código;
- se quem convidou sair, a partida termina para todos.

## Botões L2 e R2

| | Sozinho | Online |
|---|---|---|
| **L2** | Salva o jogo | Toque: emoji amigável. Segurar: salva |
| **R2** | Pergunta e carrega o último save | Toque: emoji de provocação. Segurar: pergunta e carrega |

Eles funcionam só no controle, não nos botões da tela. Salvar e carregar também estão no menu do jogo (☰).

Há um save por jogo, e salvar de novo substitui o anterior. Na partida online:

- só quem convidou salva e carrega, e o save fica no celular dele;
- ao carregar, todos voltam juntos para o mesmo ponto;
- para continuar outro dia, quem convidou chama os amigos de novo para o mesmo jogo e carrega o save.

## Para desenvolvedores

O app é em Kotlin com Jetpack Compose e usa o núcleo [snes9x](https://github.com/libretro/snes9x) (libretro). No online, todos os aparelhos rodam o mesmo jogo e trocam só os comandos, por WebRTC, em estrela: cada convidado se liga a quem convidou, que repassa os comandos. O servidor em `server/` (Cloudflare Workers) apenas apresenta os aparelhos e guarda as vagas da sala.

Para compilar, use JDK 17, Android SDK 34, NDK 27.1.12297006 e CMake 3.22.1:

```sh
git clone --recurse-submodules https://github.com/Affonso-Spindler/SnesJunto.git
cd SnesJunto
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Se for distribuir sua própria versão, publique a pasta `server/` na sua conta do Cloudflare e troque `snesjunto.serverUrl` em `gradle.properties`. Com o valor vazio, o modo online fica desativado.

## Licenças

Projeto pessoal, sem fins comerciais. O snes9x proíbe uso comercial; veja a [licença dele](https://github.com/libretro/snes9x/blob/master/LICENSE). As licenças dos componentes usados estão no app, em Configurações > Licenças.

Super Nintendo é marca da Nintendo. Este projeto não tem ligação com ela.
