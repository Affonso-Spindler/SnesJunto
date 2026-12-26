// Páginas abertas pelo link do convite. Abrir o link não ocupa a vaga: só o app entra na sala.
import { normalizeCode } from "./room.ts";

const PACKAGE = "com.affonso.snesjunto";
const DOWNLOAD = "https://github.com/Affonso-Spindler/SnesJunto/releases/latest";
// Impressão digital pública do certificado que assina o APK.
const CERTIFICATE = "b04cfcdedcac80f7ada3857fa953beca3b5ac685ac56d347b75f53cca71c937f".toUpperCase().match(/../g)!.join(":");

const ASSET_LINKS = [{
  relation: ["delegate_permission/common.handle_all_urls"],
  target: { namespace: "android_app", package_name: PACKAGE, sha256_cert_fingerprints: [CERTIFICATE] },
}];

function html(status: number, body: string, card = ""): Response {
  const page = `<!doctype html>
<html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><title>Convite do SnesJunto</title>
${card}
<style>
body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:20px;padding:32px;box-sizing:border-box;background:#141218;color:#e6e0e9;font:18px/1.5 system-ui,sans-serif;text-align:center}
h1,p{margin:0;max-width:26em}h1{font-size:26px}a{color:#b9aeff}
.b{background:#b9aeff;color:#1d1637;padding:14px 28px;border-radius:28px;text-decoration:none;font-weight:600}
.c{font:600 40px ui-monospace,monospace}
</style></head><body>${body}</body></html>`;
  return new Response(page, {
    status,
    headers: {
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store",
      "Referrer-Policy": "no-referrer",
      "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'",
    },
  });
}

/** O que o WhatsApp mostra acima da mensagem. A imagem fica em `public/`. */
const card = (origin: string) => `<meta property="og:title" content="Toque para entrar na partida">
<meta property="og:description" content="Convite do SnesJunto">
<meta property="og:image" content="${origin}/convite.png">
<meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">`;

function invite(code: string, origin: string): Response {
  const open = `intent://entrar/${code}#Intent;scheme=snesjunto;package=${PACKAGE};S.browser_fallback_url=${encodeURIComponent(DOWNLOAD)};end`;
  return html(200, `<h1>Você foi chamado para jogar</h1>
<a class="b" href="${open}">Abrir no SnesJunto</a>
<p>Ainda não tem o app? <a href="${DOWNLOAD}">Baixe o SnesJunto</a>, escolha a pasta dos seus jogos e toque no convite de novo.</p>
<p>Se preferir, toque em “Entrar com código” no app e digite:</p>
<p class="c">${code.slice(0, 3)} ${code.slice(3)}</p>`, card(origin));
}

/** Responde às páginas do convite, ou `null` se o caminho não é delas. */
export function linkPage(path: string, origin = ""): Response | null {
  if (path === "/.well-known/assetlinks.json") return Response.json(ASSET_LINKS);
  if (!path.startsWith("/j/")) return null;
  const code = normalizeCode(path.slice(3).replace(/\/$/, ""));
  return code ? invite(code, origin) : html(404, "<h1>Este convite não é válido</h1><p>Peça um novo para quem convidou você.</p>");
}
