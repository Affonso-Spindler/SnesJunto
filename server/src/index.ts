import { DurableObject } from "cloudflare:workers";
import { linkPage } from "./link.ts";
import {
  IDLE_MS, isExpired, join, newCode, newRoom, normalizeCode, readRoom, release, roleOf, routeMessage, slotOf,
  type Capacity, type Role, type Room, type Slot,
} from "./room.ts";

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
  private async room(): Promise<Room | undefined> {
    const stored = await this.ctx.storage.get("room");
    return stored ? readRoom(stored) : undefined;
  }

  private async save(room: Room) {
    await this.ctx.storage.put("room", room);
    await this.ctx.storage.setAlarm(room.lastUsed + IDLE_MS);
  }

  async create(capacity: Capacity): Promise<string | null> {
    const old = await this.room();
    if (old && !isExpired(old, Date.now())) return null;
    const room = newRoom(Date.now(), capacity);
    await this.save(room);
    return room.hostToken;
  }

  async join(token?: string): Promise<{ token: string; slot: Slot; players: Capacity } | { error: "missing" | "full" }> {
    const room = await this.room();
    if (!room) return { error: "missing" };
    const result = join(room, Date.now(), token);
    if ("error" in result) return result;
    await this.save(result.room);
    return { token: result.token, slot: result.slot, players: room.capacity };
  }

  async authorize(token: string | null): Promise<Role | null> {
    const room = await this.room();
    return room && !isExpired(room, Date.now()) ? roleOf(room, token) : null;
  }

  async fetch(request: Request): Promise<Response> {
    const role = await this.authorize(bearer(request));
    if (!role) return status(401);
    if (request.headers.get("Upgrade") !== "websocket") return status(426);
    // Também cobre o app reaberto com o WebSocket velho ainda pendurado.
    for (const old of this.ctx.getWebSockets(role)) old.close(4000, "substituído");
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server, [role]);
    this.ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
    for (const other of this.others(role)) {
      other.send(this.peer(this.roleOf(other), role, true));
      server.send(this.peer(role, this.roleOf(other), true));
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  private roleOf = (ws: WebSocket) => this.ctx.getTags(ws)[0] as Role;

  private open = (tag?: string) => this.ctx.getWebSockets(tag).filter((ws) => ws.readyState === WebSocket.OPEN);

  /** O host fala com todos os convidados; cada convidado, só com o host. */
  private others = (role: Role) => (role === "host" ? this.open().filter((ws) => this.roleOf(ws) !== "host") : this.open("host"));

  /** Para o host, diz de qual vaga se trata. Para o convidado, o par é sempre o host. */
  private peer = (to: Role, about: Role, online: boolean) =>
    JSON.stringify(to === "host" ? { type: "peer", online, slot: slotOf(about) } : { type: "peer", online });

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer) {
    const room = await this.room();
    const action = room && typeof message === "string" ? routeMessage(room, this.roleOf(ws), message) : null;
    if (!room || !action) return ws.close(1008, "mensagem recusada");
    if ("relay" in action) return this.open(action.to).forEach((other) => other.send(action.relay));
    await this.save(release(room, action.release));
    for (const guest of this.ctx.getWebSockets(`g${action.release}`)) guest.close(4001, "vaga liberada");
  }

  async webSocketClose(ws: WebSocket) {
    const role = this.roleOf(ws);
    // Uma conexão substituída não significa que o jogador saiu.
    if (this.open(role).some((other) => other !== ws)) return;
    this.others(role).forEach((other) => other.send(this.peer(this.roleOf(other), role, false)));
  }

  async alarm() {
    const room = await this.room();
    if (!room) return;
    // Enquanto houver alguém conectado, a sala continua reservada a todos.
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

/** Corpo JSON opcional: vazio vira `{}`; inválido vira `null`. */
async function body(request: Request): Promise<Record<string, unknown> | null> {
  const text = await request.text();
  if (!text.trim()) return {};
  try {
    const value = JSON.parse(text);
    return value && typeof value === "object" && !Array.isArray(value) ? value : null;
  } catch {
    return null;
  }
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
      const input = await body(request);
      const players = input?.players ?? 2; // apps 1.x não mandam corpo
      if (!input || (players !== 2 && players !== 4)) return status(400);
      for (let i = 0; i < 5; i++) {
        const code = newCode();
        const token = await env.ROOMS.getByName(code).create(players);
        if (token) return Response.json({ code, token }, { status: 201 });
      }
      return status(503);
    }

    const code = normalizeCode(decodeURIComponent(parts[1] ?? ""));
    if (!code || parts.length !== 3) return status(404);
    const room = env.ROOMS.getByName(code);
    if (route === "POST join") {
      const input = await body(request);
      const token = input?.token;
      if (!input || (token !== undefined && typeof token !== "string")) return status(400);
      const result = await room.join(token);
      return "error" in result ? status(result.error === "full" ? 409 : 404) : Response.json(result);
    }
    if (route === "GET ws") return room.fetch(request);
    if (route === "GET ice") {
      return (await room.authorize(bearer(request))) ? Response.json({ iceServers: await iceServers(env) }) : status(401);
    }
    return status(404);
  },
};
