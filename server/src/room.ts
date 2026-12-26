// Regras da sala, sem depender do Cloudflare.
export type Slot = 1 | 2 | 3; // vaga = controle - 1 (controles 2..4)
export type Role = "host" | `g${Slot}`;
export type Capacity = 2 | 4;
/** `guests[i]` é o token da vaga `i + 1`, ou `null` se a vaga está livre. */
export interface Room { hostToken: string; guests: (string | null)[]; capacity: Capacity; lastUsed: number }

const ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"; // sem 0/O, 1/I/L
const CODE = new RegExp(`^[${ALPHABET}]{6}$`);
export const IDLE_MS = 10 * 60_000;
export const MAX_MESSAGE = 64 * 1024;

export function newCode(): string {
  let code = "";
  while (code.length < 6) {
    const [byte] = crypto.getRandomValues(new Uint8Array(1));
    if (byte < ALPHABET.length * 8) code += ALPHABET[byte % ALPHABET.length]; // descarta o resto, sem viés
  }
  return code;
}

export function normalizeCode(text: string): string | null {
  const code = text.replace(/[\s-]/g, "").toUpperCase();
  return CODE.test(code) ? code : null;
}

const newToken = () => Array.from(crypto.getRandomValues(new Uint8Array(24)), (b) => b.toString(16).padStart(2, "0")).join("");

export const newRoom = (now: number, capacity: Capacity = 2): Room =>
  ({ hostToken: newToken(), guests: Array(capacity - 1).fill(null), capacity, lastUsed: now });

/** Lê a sala gravada. Uma sala do formato antigo (`guestToken`, de antes das vagas) vira capacidade 2. */
export function readRoom(stored: any): Room {
  if (Array.isArray(stored.guests)) return stored as Room;
  return { hostToken: stored.hostToken, guests: [stored.guestToken ?? null], capacity: 2, lastUsed: stored.lastUsed };
}

export const isExpired = (room: Room, now: number) => now - room.lastUsed >= IDLE_MS;

export const isSlot = (room: Room, value: unknown): value is Slot =>
  Number.isInteger(value) && (value as number) >= 1 && (value as number) <= room.guests.length;

export const slotOf = (role: Role): Slot | null => (role === "host" ? null : (Number(role.slice(1)) as Slot));

/**
 * O token é o segredo de reconexão: o token de uma vaga desta sala devolve a mesma vaga, mesmo com a
 * sala cheia. Sem token, ou com um token desconhecido, ocupa a primeira vaga livre com um token novo.
 */
export function join(room: Room, now: number, token?: string): { room: Room; token: string; slot: Slot } | { error: "missing" | "full" } {
  if (isExpired(room, now)) return { error: "missing" };
  const mine = token ? room.guests.indexOf(token) : -1;
  if (mine >= 0) return { room: { ...room, lastUsed: now }, token: token!, slot: (mine + 1) as Slot };
  const free = room.guests.indexOf(null);
  if (free < 0) return { error: "full" };
  const fresh = newToken();
  const guests = room.guests.with(free, fresh);
  return { room: { ...room, guests, lastUsed: now }, token: fresh, slot: (free + 1) as Slot };
}

/** Libera a vaga. O token antigo deixa de valer: se voltar, entra como convidado novo. */
export const release = (room: Room, slot: Slot): Room => ({ ...room, guests: room.guests.with(slot - 1, null) });

export function roleOf(room: Room, token: string | null): Role | null {
  if (!token) return null;
  if (token === room.hostToken) return "host";
  const i = room.guests.indexOf(token);
  return i >= 0 ? `g${(i + 1) as Slot}` : null;
}

const SIGNALS = ["offer", "answer", "ice"];

/** Mensagens de conexão, até 64 KB. Os campos `to`/`from` são aceitos e tratados por `routeMessage`. */
export function relayable(message: string): boolean {
  if (message.length > MAX_MESSAGE) return false;
  try {
    return SIGNALS.includes(JSON.parse(message)?.type);
  } catch {
    return false;
  }
}

export type Action = { relay: string; to: Role } | { release: Slot };

/**
 * Decide o que fazer com uma mensagem do WebSocket. `null` = recusada.
 * Convidado → host, com `from` posto pelo servidor. Host → convidado `to`; sem `to`, numa sala de 2,
 * vai para a vaga 1 (apps 1.x). `release` só vale do host e nunca é repassado.
 */
export function routeMessage(room: Room, from: Role, message: string): Action | null {
  if (message.length > MAX_MESSAGE) return null;
  let data: any;
  try {
    data = JSON.parse(message);
  } catch {
    return null;
  }
  if (!data || typeof data !== "object" || Array.isArray(data)) return null;
  if (data.type === "release") return from === "host" && isSlot(room, data.slot) ? { release: data.slot } : null;
  if (!SIGNALS.includes(data.type)) return null;
  const slot = slotOf(from);
  if (slot) return { relay: JSON.stringify({ ...data, from: slot }), to: "host" };
  const to = data.to ?? (room.capacity === 2 ? 1 : undefined);
  return isSlot(room, to) ? { relay: message, to: `g${to}` } : null;
}
