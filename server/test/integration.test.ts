// Requer `wrangler dev` em BASE. O limite por IP é testado por último, pois bloqueia as chamadas seguintes.
import assert from "node:assert/strict";
import { test } from "node:test";

const BASE = process.env.BASE ?? "http://127.0.0.1:8787";
const post = (path: string) => fetch(BASE + path, { method: "POST" });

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
  const { token: guest } = await entrou.json() as any;
  assert.equal((await post(`/rooms/${code}/join`)).status, 409);

  const ice = (t: string) => fetch(`${BASE}/rooms/${code}/ice`, { headers: { Authorization: `Bearer ${t}` } });
  assert.equal((await ice("errado")).status, 401);
  assert.ok(((await (await ice(guest)).json()) as any).iceServers.length > 0);

  const h = socket(code, host); await h.open;
  let g = socket(code, guest); await g.open;
  assert.deepEqual(await h.next(), { type: "peer", online: true });
  assert.deepEqual(await g.next(), { type: "peer", online: true });
  h.ws.send(JSON.stringify({ type: "offer", sdp: "oi" }));
  assert.deepEqual(await g.next(), { type: "offer", sdp: "oi" });
  g.ws.send("ping");
  assert.equal(await g.next(), "pong");
  g.ws.close();
  assert.deepEqual(await h.next(), { type: "peer", online: false });
  g = socket(code, guest); await g.open;
  assert.deepEqual(await h.next(), { type: "peer", online: true });
  await g.next();
  g.ws.send("x".repeat(70_000));
  assert.equal(await g.closed, 1008);
  h.ws.close();
});

test("limita tentativas por IP", async () => {
  const codes = [];
  for (let i = 0; i < 25; i++) codes.push((await post("/rooms/AAAAAA/join")).status);
  assert.ok(codes.includes(429));
});
