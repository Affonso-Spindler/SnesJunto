// Regras da sala, sem depender do Cloudflare.
export type Role = "host" | "guest";
export interface Room { hostToken: string; guestToken: string | null; lastUsed: number }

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

export const newRoom = (now: number): Room => ({ hostToken: newToken(), guestToken: null, lastUsed: now });

export const isExpired = (room: Room, now: number) => now - room.lastUsed >= IDLE_MS;

export function join(room: Room, now: number): { room: Room; token: string } | { error: "missing" | "full" } {
  if (isExpired(room, now)) return { error: "missing" };
  if (room.guestToken) return { error: "full" };
  const token = newToken();
  return { room: { ...room, guestToken: token, lastUsed: now }, token };
}

export function roleOf(room: Room, token: string | null): Role | null {
  if (!token) return null;
  return token === room.hostToken ? "host" : token === room.guestToken ? "guest" : null;
}

export function relayable(message: string): boolean {
  if (message.length > MAX_MESSAGE) return false;
  try {
    return ["offer", "answer", "ice"].includes(JSON.parse(message)?.type);
  } catch {
    return false;
  }
}
