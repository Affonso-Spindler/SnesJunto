// Requer `wrangler dev` em BASE. O limite por IP é testado por último, pois bloqueia as chamadas seguintes.
// O limite é de 10 criações/entradas por minuto: os testes antes dele usam 9.
import assert from "node:assert/strict";
import { test } from "node:test";

const BASE = process.env.BASE ?? "http://127.0.0.1:8787";
const post = (path: string, body?: object) => fetch(BASE + path, { method: "POST", body: body && JSON.stringify(body) });

function socket(code: string, token: string) {
  const ws = new WebSocket(`${BASE.replace("http", "ws")}/rooms/${code}/ws`, { headers: { Authorization: `Bearer ${token}` } } as any);
  const queue: string[] = []; const waiting: ((s: string) => void)[] = [];
  ws.onmessage = (e) => { const w = waiting.shift(); w ? w(e.data) : queue.push(e.data); };
  return {
    ws,
    open: new Promise((ok, no) => { ws.onopen = ok; ws.onerror = no; }),
    closed: new Promise<number>((ok) => { ws.onclose = (e) => ok(e.code); }),
    next: () => new Promise<any>((ok, no) => {
      const done = (s: string) => ok(s === "pong" ? s : JSON.parse(s));
      if (queue.length) return done(queue.shift()!);
      waiting.push(done); setTimeout(() => no(new Error("sem mensagem")), 3000).unref();
    }),
  };
}

test("convite completo: criar, entrar, trocar mensagens, cair e voltar", async () => {
  const criada = await post("/rooms");
  assert.equal(criada.status, 201);
  const { code, token: host } = await criada.json() as any;
  assert.equal((await post("/rooms/ZZZZZZ/join")).status, 404);
  const entrou = await post(`/rooms/${code.toLowerCase()}/join`);
  assert.equal(entrou.status, 200);
  const { token: guest, slot, players } = await entrou.json() as any;
  assert.equal(slot, 1);
  assert.equal(players, 2);
  assert.equal((await post(`/rooms/${code}/join`)).status, 409);

  const ice = (t: string) => fetch(`${BASE}/rooms/${code}/ice`, { headers: { Authorization: `Bearer ${t}` } });
  assert.equal((await ice("errado")).status, 401);
  assert.ok(((await (await ice(guest)).json()) as any).iceServers.length > 0);

  const h = socket(code, host); await h.open;
  let g = socket(code, guest); await g.open;
  assert.deepEqual(await h.next(), { type: "peer", online: true, slot: 1 });
  assert.deepEqual(await g.next(), { type: "peer", online: true });
  h.ws.send(JSON.stringify({ type: "offer", sdp: "oi" }));
  assert.deepEqual(await g.next(), { type: "offer", sdp: "oi" });
  g.ws.send("ping");
  assert.equal(await g.next(), "pong");
  g.ws.close();
  assert.deepEqual(await h.next(), { type: "peer", online: false, slot: 1 });
  g = socket(code, guest); await g.open;
  assert.deepEqual(await h.next(), { type: "peer", online: true, slot: 1 });
  await g.next();
  g.ws.send("x".repeat(70_000));
  assert.equal(await g.closed, 1008);
  h.ws.close();
});

test("cliente1xSemToFunciona", async () => {
  const { code, token: host } = await (await post("/rooms")).json() as any; // app 1.x: sem corpo
  const { token: guest } = await (await post(`/rooms/${code}/join`)).json() as any;
  const h = socket(code, host); await h.open;
  const g = socket(code, guest); await g.open;
  await h.next(); await g.next();
  h.ws.send(JSON.stringify({ type: "answer", sdp: "a" }));
  assert.deepEqual(await g.next(), { type: "answer", sdp: "a" });
  g.ws.send(JSON.stringify({ type: "ice", sdp: "c" }));
  assert.deepEqual(await h.next(), { type: "ice", sdp: "c", from: 1 }); // campo a mais, o app 1.x ignora
  h.ws.close(); g.ws.close();
});

test("sala de até 4", async (t) => {
  const criada = await post("/rooms", { players: 4 });
  assert.equal(criada.status, 201);
  const { code, token: host } = await criada.json() as any;
  const t1 = await (await post(`/rooms/${code}/join`)).json() as any;
  const t2 = await (await post(`/rooms/${code}/join`, { token: "desconhecido" })).json() as any;
  assert.deepEqual([t1.slot, t1.players, t2.slot, t2.players], [1, 4, 2, 4]);

  const h = socket(code, host); await h.open;
  const g1 = socket(code, t1.token); await g1.open;
  assert.deepEqual(await h.next(), { type: "peer", online: true, slot: 1 });
  assert.deepEqual(await g1.next(), { type: "peer", online: true });
  const g2 = socket(code, t2.token); await g2.open;
  assert.deepEqual(await h.next(), { type: "peer", online: true, slot: 2 });
  assert.deepEqual(await g2.next(), { type: "peer", online: true });

  await t.test("convidadoNaoFalaComConvidado", async () => {
    g1.ws.send(JSON.stringify({ type: "offer", sdp: "de g1" }));
    assert.deepEqual(await h.next(), { type: "offer", sdp: "de g1", from: 1 });
    h.ws.send(JSON.stringify({ type: "ice", sdp: "marca", to: 2 }));
    assert.deepEqual(await g2.next(), { type: "ice", sdp: "marca", to: 2 }); // nada de g1 antes
  });

  await t.test("hostEnderecaPorVaga", async () => {
    h.ws.send(JSON.stringify({ type: "offer", sdp: "para 2", to: 2 }));
    h.ws.send(JSON.stringify({ type: "offer", sdp: "para 1", to: 1 }));
    assert.deepEqual(await g2.next(), { type: "offer", sdp: "para 2", to: 2 });
    assert.deepEqual(await g1.next(), { type: "offer", sdp: "para 1", to: 1 });
  });

  await t.test("fromNaoPodeSerForjado", async () => {
    g1.ws.send(JSON.stringify({ type: "answer", sdp: "x", from: 2 }));
    assert.deepEqual(await h.next(), { type: "answer", sdp: "x", from: 1 });
  });

  await t.test("releaseNaoERepassado", async () => {
    h.ws.send(JSON.stringify({ type: "release", slot: 3 })); // vaga vazia
    h.ws.send(JSON.stringify({ type: "ice", sdp: "depois", to: 1 }));
    assert.deepEqual(await g1.next(), { type: "ice", sdp: "depois", to: 1 });
    g2.ws.send(JSON.stringify({ type: "ice", sdp: "depois" }));
    assert.deepEqual(await h.next(), { type: "ice", sdp: "depois", from: 2 });
  });

  await t.test("releaseSoDoHost", async () => {
    g1.ws.send(JSON.stringify({ type: "release", slot: 2 }));
    assert.equal(await g1.closed, 1008);
    h.ws.send(JSON.stringify({ type: "ice", sdp: "ainda", to: 2 }));
    assert.deepEqual(await g2.next(), { type: "ice", sdp: "ainda", to: 2 }); // a vaga 2 continua
  });

  await t.test("releaseFechaWsDaVaga", async () => {
    h.ws.send(JSON.stringify({ type: "release", slot: 2 }));
    assert.equal(await g2.closed, 4001);
    const velho = socket(code, t2.token);
    await assert.rejects(velho.open); // o token liberado não vale mais
    const ice = await fetch(`${BASE}/rooms/${code}/ice`, { headers: { Authorization: `Bearer ${t2.token}` } });
    assert.equal(ice.status, 401);
  });

  h.ws.close();
});

test("limita tentativas por IP", async () => {
  const codes = [];
  for (let i = 0; i < 25; i++) codes.push((await post("/rooms/AAAAAA/join")).status);
  assert.ok(codes.includes(429));
});
