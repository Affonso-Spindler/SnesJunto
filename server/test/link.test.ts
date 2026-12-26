import assert from "node:assert/strict";
import { test } from "node:test";
import { linkPage } from "../src/link.ts";

test("a página do convite abre o app, mostra o código e oferece o download", async () => {
  const pagina = linkPage("/j/k7m4qx")!;
  assert.equal(pagina.status, 200);
  assert.match(pagina.headers.get("Content-Type")!, /^text\/html; charset=utf-8/);
  const html = await pagina.text();
  assert.match(html, /intent:\/\/entrar\/K7M4QX#Intent;scheme=snesjunto;package=com\.affonso\.snesjunto;/);
  assert.match(html, /K7M 4QX/);
  assert.match(html, /releases\/latest/);
});

test("código inválido não aparece na página", async () => {
  for (const ruim of ["/j/", "/j/K7M4Q0", "/j/%3Cscript%3E", "/j/%E0%A4%A"]) {
    const pagina = linkPage(ruim)!;
    assert.equal(pagina.status, 404, ruim);
    assert.doesNotMatch(await pagina.text(), /<script|intent:/);
  }
});

test("o Android confere que o app é dono dos links", async () => {
  const pagina = linkPage("/.well-known/assetlinks.json")!;
  assert.match(pagina.headers.get("Content-Type")!, /^application\/json/);
  const [regra] = await pagina.json() as any;
  assert.deepEqual(regra.relation, ["delegate_permission/common.handle_all_urls"]);
  assert.equal(regra.target.package_name, "com.affonso.snesjunto");
  assert.match(regra.target.sha256_cert_fingerprints[0], /^B0:4C:FC:(..:){28}7F$/);
});

test("não atende os caminhos das salas", () => {
  for (const outro of ["/", "/rooms", "/rooms/K7M4QX/ws"]) assert.equal(linkPage(outro), null);
});
