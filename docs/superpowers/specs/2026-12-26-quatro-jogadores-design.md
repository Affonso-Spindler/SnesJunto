# SnesJunto: até 4 jogadores online — Design

Data: 2026-12-26 · Plano: `docs/superpowers/plans/2026-12-26-quatro-jogadores.md`

Estende a spec base `docs/superpowers/specs/2026-12-25-snesjunto-design.md`. Tudo o que
está lá continua valendo, exceto o que esta spec muda.

## O que muda na spec base

- **Não-objetivos:** "Mais de 2 jogadores, multitap" deixa de ser um não-objetivo.
  Espectadores e chat de voz ou texto continuam fora.
- **Servidor de convites:**
  - A sala aceita um convidado na sala de 2 ou até 3 na sala de "até 4".
  - Cada vaga fica reservada a quem a ocupa durante a partida, por um segredo de reconexão.
- **Mensagens:** "Atualizem os dois para a mesma versão." passa a ser "Atualizem todos para a mesma versão."

## Partida com até 4 jogadores

- **Sala:**
  - Ao convidar, o host escolhe "2 jogadores" ou "até 4":
    - "2 jogadores" é o padrão, sem multitap, igual à spec base;
    - "até 4" liga o multitap na porta 2.
  - O multitap só é ligado na sala de "até 4", com a mesma configuração em todos antes do primeiro estado.
  - A sala de "até 4" tem sala de espera:
    - quem entra vê as vagas;
    - o host toca em "Começar", habilitado com 1 convidado ou mais;
    - o estado vai para todos de uma vez.
  - O servidor guarda as vagas da sala e devolve a capacidade em `POST /rooms/:c/join`.
  - O link e o código não mudam.
- **Topologia em estrela:**
  - Cada convidado conecta só ao host.
  - O host repassa cada fluxo de comandos assim que chega, sem esperar fechar o quadro.
  - A malha foi descartada: tem mais conexões, exige sinalização entre convidados e lida pior com NAT.
- **Atraso `D` pelo pior par:**
  - O comando do convidado `i` chega ao convidado `j` em `ida_i + ida_j`, porque passa pelo host.
  - Só o host decide `D`. O `Delay` mandado pelo convidado é um pedido.
  - `D = ceil(((rtt_a + rtt_b) / 2 + 2 · jitter_max) · fps / 1000)`, onde `a` e `b` são os dois piores convidados. `D` fica entre 2 e 10 quadros.
  - Com 1 convidado, a fórmula volta à regra de 2 jogadores.
  - O jogo anda no ritmo da pior conexão.
- **Entrada tardia:**
  - Depois do "Começar", as vagas livres continuam abertas.
  - Quem chega entra com o jogo em andamento. O host reenvia o estado a todos, pelo mesmo caminho da divergência.
  - Na entrada tardia e na volta, o host recalcula `D` com o novo pior par, sem descer do `D` atual.
- **Vaga vazia:** controle sem ninguém vale 0. No jogo, o personagem fica parado.
- **Queda de convidado:**
  - **Até 10 s:** os outros esperam. Isso cobre oscilação de rede sem reenviar o estado.
  - **Aos 10 s:** o host anuncia `Leave` e o controle vale 0 a partir de um quadro combinado. O jogo segue e a vaga fica reservada ao token.
  - **Aos 60 s:** o host manda `release` e a vaga fica livre.
  - O app guarda o próprio ticket (código, token, vaga). Quem entra de novo com o mesmo código antes do `release` volta à mesma vaga, sem ação do host.
  - Saída voluntária (`Bye`) e convidado recusado liberam a vaga na hora.
- **Queda do host:** encerra a partida para todos.
- **Compatibilidade:**
  - `PROTOCOL` passa a 2. Apps 1.x e 2.x não jogam juntos.
  - O servidor novo continua atendendo os apps 1.x.
