import { DurableObject } from "cloudflare:workers";
import { linkPage } from "./link.ts";
import { IDLE_MS, isExpired, join, newCode, newRoom, normalizeCode, relayable, roleOf, type Role, type Room } from "./room.ts";

interface Env {
  ROOMS: DurableObjectNamespace<RoomObject>;
  LIMITER: { limit(options: { key: string }): Promise<{ success: boolean }> };
  TURN_KEY_ID?: string;
  TURN_KEY_TOKEN?: string;
}

const STUN = [{ urls: ["stun:stun.cloudflare.com:3478"] }];
const status = (code: number) => new Response(null, { status: code });
const bearer = (request: Request) => request.headers.get("Authorization")?.match(/^Bearer (\w+)$/)?.[1] ?? null;

export class RoomObject extends DurableObject<Env> {
  private room = () => this.ctx.storage.get<Room>("room");

  private async save(room: Room) {
    await this.ctx.storage.put("room", room);
    await this.ctx.storage.setAlarm(room.lastUsed + IDLE_MS);
  }

  async create(): Promise<string | null> {
    const old = await this.room();
    if (old && !isExpired(old, Date.now())) return null;
    const room = newRoom(Date.now());
    await this.save(room);
    return room.hostToken;
  }

  async join(): Promise<{ token: string } | { error: "missing" | "full" }> {
    const room = await this.room();
    if (!room) return { error: "missing" };
    const result = join(room, Date.now());
    if ("error" in result) return result;
    await this.save(result.room);
    return { token: result.token };
  }

  async authorize(token: string | null): Promise<Role | null> {
    const room = await this.room();
    return room && !isExpired(room, Date.now()) ? roleOf(room, token) : null;
  }

  async fetch(request: Request): Promise<Response> {
    const role = await this.authorize(bearer(request));
    if (!role) return status(401);
    if (request.headers.get("Upgrade") !== "websocket") return status(426);
    for (const old of this.ctx.getWebSockets(role)) old.close(4000, "substituído");
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server, [role]);
    this.ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
    const others = this.others(role);
    others.forEach((ws) => ws.send(JSON.stringify({ type: "peer", online: true })));
    if (others.length) server.send(JSON.stringify({ type: "peer", online: true }));
    return new Response(null, { status: 101, webSocket: client });
  }

  private others = (role: Role) =>
    this.ctx.getWebSockets(role === "host" ? "guest" : "host").filter((ws) => ws.readyState === WebSocket.OPEN);

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer) {
    if (typeof message !== "string" || !relayable(message)) return ws.close(1008, "mensagem recusada");
    this.others(this.ctx.getTags(ws)[0] as Role).forEach((other) => other.send(message));
  }

  async webSocketClose(ws: WebSocket) {
    const role = this.ctx.getTags(ws)[0] as Role;
    // Uma conexão substituída não significa que o jogador saiu.
    if (this.ctx.getWebSockets(role).some((other) => other !== ws && other.readyState === WebSocket.OPEN)) return;
    this.others(role).forEach((other) => other.send(JSON.stringify({ type: "peer", online: false })));
  }

  async alarm() {
    const room = await this.room();
    if (!room) return;
    // Enquanto houver alguém conectado, a sala continua reservada aos dois.
    if (this.ctx.getWebSockets().some((ws) => ws.readyState === WebSocket.OPEN)) return this.save({ ...room, lastUsed: Date.now() });
    if (isExpired(room, Date.now())) await this.ctx.storage.deleteAll();
    else await this.ctx.storage.setAlarm(room.lastUsed + IDLE_MS);
  }
}

async function iceServers(env: Env): Promise<unknown> {
  if (!env.TURN_KEY_ID || !env.TURN_KEY_TOKEN) return STUN;
  try {
    const response = await fetch(`https://rtc.live.cloudflare.com/v1/turn/keys/${env.TURN_KEY_ID}/credentials/generate-ice-servers`, {
      method: "POST",
      headers: { Authorization: `Bearer ${env.TURN_KEY_TOKEN}`, "Content-Type": "application/json" },
      body: JSON.stringify({ ttl: 6 * 3600 }),
    });
    if (response.ok) return (await response.json<{ iceServers: unknown }>()).iceServers;
    console.error("TURN respondeu", response.status);
  } catch (error) {
    console.error("TURN indisponível", String(error));
  }
  return STUN; // sem TURN ainda dá para conectar direto
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const { pathname, origin } = new URL(request.url);
    const page = request.method === "GET" || request.method === "HEAD" ? linkPage(pathname, origin) : null;
    if (page) return page;
    const parts = pathname.split("/").filter(Boolean);
    if (parts[0] !== "rooms") return status(404);
    const route = `${request.method} ${parts.length > 1 ? parts[2] ?? "" : "create"}`;

    if (route === "POST create" || route === "POST join") {
      const key = request.headers.get("CF-Connecting-IP") ?? "local";
      if (!(await env.LIMITER.limit({ key })).success) return status(429);
    }
    if (route === "POST create") {
      for (let i = 0; i < 5; i++) {
        const code = newCode();
        const token = await env.ROOMS.getByName(code).create();
        if (token) return Response.json({ code, token }, { status: 201 });
      }
      return status(503);
    }

    const code = normalizeCode(decodeURIComponent(parts[1] ?? ""));
    if (!code || parts.length !== 3) return status(404);
    const room = env.ROOMS.getByName(code);
    if (route === "POST join") {
      const result = await room.join();
      return "error" in result ? status(result.error === "full" ? 409 : 404) : Response.json(result);
    }
    if (route === "GET ws") return room.fetch(request);
    if (route === "GET ice") {
      return (await room.authorize(bearer(request))) ? Response.json({ iceServers: await iceServers(env) }) : status(401);
    }
    return status(404);
  },
};
