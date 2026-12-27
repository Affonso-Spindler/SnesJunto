import assert from "node:assert/strict";
import { test } from "node:test";
import { IDLE_MS, isExpired, join, newCode, newRoom, normalizeCode, readRoom, relayable, release, roleOf, routeMessage } from "../src/room.ts";

test("código tem 6 caracteres sem ambíguos", () => {
  const vistos = new Set<string>();
  for (let i = 0; i < 2000; i++) { const c = newCode(); assert.match(c, /^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$/); vistos.add(c); }
  assert.ok(vistos.size > 1990);
});

test("aceita código digitado com espaço, hífen e minúsculas", () => {
  assert.equal(normalizeCode(" k7m-4qx "), "K7M4QX");
  for (const ruim of ["", "K7M4Q", "K7M4QXX", "K7M4Q0", "../../"]) assert.equal(normalizeCode(ruim), null);
});

test("um único convidado", () => {
  const sala = newRoom(0);
  const a = join(sala, 1);
  assert.ok(a.token);
  assert.notEqual(a.token, sala.hostToken);
  assert.deepEqual(join(a.room, 2), { error: "full" });
});

test("expira em 10 minutos sem uso", () => {
  const sala = newRoom(1000);
  assert.equal(IDLE_MS, 600_000);
  assert.equal(isExpired(sala, 1000 + IDLE_MS - 1), false);
  assert.equal(isExpired(sala, 1000 + IDLE_MS), true);
  assert.deepEqual(join(sala, 1000 + IDLE_MS), { error: "missing" });
});

test("token define o papel e serve para reconectar", () => {
  const { room, token } = join(newRoom(0), 1) as any;
  assert.equal(roleOf(room, room.hostToken), "host");
  assert.equal(roleOf(room, token), "g1");
  for (const ruim of ["", "x", null]) assert.equal(roleOf(room, ruim), null);
  assert.equal(roleOf(newRoom(0), ""), null); // sala sem convidado
});

test("só repassa mensagens de conexão, até 64 KB", () => {
  assert.ok(relayable(JSON.stringify({ type: "offer", sdp: "x" })));
  assert.ok(relayable(JSON.stringify({ type: "ice" })));
  assert.equal(relayable(JSON.stringify({ type: "peer", online: true })), false);
  assert.equal(relayable("lixo"), false);
  assert.equal(relayable("null"), false);
  assert.equal(relayable(JSON.stringify({ type: "offer", sdp: "x".repeat(65_536) })), false);
});

const entra = (sala: any, now = 1, token?: string) => join(sala, now, token) as any;

test("capacidade4AceitaTresConvidados", () => {
  let sala = newRoom(0, 4);
  const vagas = [];
  for (let i = 0; i < 3; i++) { const r = entra(sala); vagas.push(r.slot); sala = r.room; assert.equal(roleOf(sala, r.token), `g${r.slot}`); }
  assert.deepEqual(vagas, [1, 2, 3]);
});

test("quartoConvidadoRecebeFull", () => {
  let sala = newRoom(0, 4);
  for (let i = 0; i < 3; i++) sala = entra(sala).room;
  assert.deepEqual(join(sala, 1), { error: "full" });
});

test("semCorpoCapacidade2", () => {
  const sala = newRoom(0);
  assert.equal(sala.capacity, 2);
  assert.equal(sala.guests.length, 1);
  assert.deepEqual(join(entra(sala).room, 2), { error: "full" });
});

test("voltaComTokenMesmaVaga", () => {
  let sala = newRoom(0, 4);
  const a = entra(sala); sala = a.room;
  const b = entra(sala); sala = b.room;
  const volta = entra(sala, 5, b.token);
  assert.equal(volta.slot, b.slot);
  assert.equal(volta.token, b.token);
  assert.equal(volta.room.lastUsed, 5);
  assert.deepEqual(volta.room.guests, sala.guests);
});

test("voltaComSalaCheia", () => {
  let sala = newRoom(0);
  const a = entra(sala); sala = a.room;
  assert.deepEqual(join(sala, 2), { error: "full" });
  const volta = entra(sala, 3, a.token);
  assert.equal(volta.slot, 1);
  assert.equal(volta.token, a.token);
});

test("tokenDeOutraSalaGanhaVagaNova", () => {
  const outra = entra(newRoom(0, 4));
  let sala = newRoom(0, 4);
  sala = entra(sala).room;
  const r = entra(sala, 2, outra.token);
  assert.equal(r.slot, 2);
  assert.notEqual(r.token, outra.token);
  assert.equal(roleOf(r.room, outra.token), null);
  assert.deepEqual(join(entra(newRoom(0)).room, 2, outra.token), { error: "full" });
  assert.equal(entra(sala, 2, sala.hostToken).slot, 2); // o token do host não é de vaga
});

test("releaseLiberaVaga", () => {
  let sala = newRoom(0, 4);
  const a = entra(sala); sala = a.room;
  const b = entra(sala); sala = b.room;
  sala = release(sala, 1);
  assert.deepEqual(sala.guests, [null, b.token, null]);
  assert.equal(roleOf(sala, a.token), null);
  assert.equal(roleOf(sala, b.token), "g2");
  assert.equal(entra(sala).slot, 1);
});

test("tokenAntigoAposReleaseNaoTomaVagaOcupada", () => {
  let sala = newRoom(0);
  const velho = entra(sala); sala = velho.room;
  sala = release(sala, 1);
  const novo = entra(sala, 2); sala = novo.room;
  assert.equal(novo.slot, 1);
  assert.notEqual(novo.token, velho.token);
  assert.deepEqual(join(sala, 3, velho.token), { error: "full" });
  assert.equal(roleOf(sala, velho.token), null);
  assert.equal(roleOf(sala, novo.token), "g1");
});

test("joinDevolveCapacidade", () => {
  for (const capacity of [2, 4] as const) {
    const sala = newRoom(0, capacity);
    assert.equal(sala.capacity, capacity);
    assert.equal(sala.guests.length, capacity - 1);
  }
});

test("salaNoFormatoAntigoViraCapacidade2", () => {
  const antiga = readRoom({ hostToken: "h", guestToken: "g", lastUsed: 7 });
  assert.deepEqual(antiga, { hostToken: "h", guests: ["g"], capacity: 2, lastUsed: 7 });
  assert.equal(roleOf(antiga, "g"), "g1");
  assert.equal(entra(antiga, 8, "g").slot, 1);
  assert.deepEqual(readRoom({ hostToken: "h", guestToken: null, lastUsed: 7 }).guests, [null]);
  const nova = newRoom(0, 4);
  assert.equal(readRoom(nova), nova);
});

test("roteia por vaga e põe o from", () => {
  const sala = newRoom(0, 4);
  const offer = (extra = {}) => JSON.stringify({ type: "offer", sdp: "x", ...extra });
  assert.deepEqual(routeMessage(sala, "host", offer({ to: 3 })), { relay: offer({ to: 3 }), to: "g3" });
  assert.equal(routeMessage(sala, "host", offer()), null); // sala de 4 exige "to"
  assert.equal(routeMessage(sala, "host", offer({ to: 4 })), null);
  assert.deepEqual(routeMessage(newRoom(0), "host", offer()), { relay: offer(), to: "g1" }); // apps 1.x
  assert.equal(routeMessage(newRoom(0), "host", offer({ to: 2 })), null);
  assert.deepEqual(routeMessage(sala, "g2", offer({ from: 3 })), { relay: offer({ from: 2 }), to: "host" });
  assert.deepEqual(routeMessage(sala, "host", JSON.stringify({ type: "release", slot: 2 })), { release: 2 });
  assert.equal(routeMessage(sala, "g1", JSON.stringify({ type: "release", slot: 1 })), null);
  assert.equal(routeMessage(sala, "host", JSON.stringify({ type: "release", slot: 0 })), null);
  assert.equal(routeMessage(sala, "host", JSON.stringify({ type: "peer", online: true, to: 1 })), null);
  for (const ruim of ["lixo", "null", "[]", "3"]) assert.equal(routeMessage(sala, "g1", ruim), null);
});
