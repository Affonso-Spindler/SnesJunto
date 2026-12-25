import assert from "node:assert/strict";
import { test } from "node:test";
import { IDLE_MS, isExpired, join, newCode, newRoom, normalizeCode, relayable, roleOf } from "../src/room.ts";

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
  assert.equal(roleOf(room, token), "guest");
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
