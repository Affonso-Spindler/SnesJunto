import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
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

test("o cartão do convite tem imagem com endereço completo, e ela existe", async () => {
  const html = await linkPage("/j/K7M4QX", "https://convites.exemplo")!.text();
  assert.match(html, /<meta property="og:image" content="https:\/\/convites\.exemplo\/convite\.png">/);
  assert.match(html, /<meta property="og:title" content="Toque para entrar na partida">/);
  const png = readFileSync(new URL("../public/convite.png", import.meta.url));
  assert.deepEqual([png.readUInt32BE(16), png.readUInt32BE(20)], [1200, 630]);
  assert.ok(png.length < 300_000); // acima disso o WhatsApp pode ignorar a imagem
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
