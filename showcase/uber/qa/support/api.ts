import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { request, type ClientRequest } from "node:http";
import { BASE_URL } from "./env.ts";
import type { Place } from "./geo.ts";

// The public API as one person (contracts/openapi/public-api.yaml). Without Playwright, so that the scripts in load/ and exploratory/ use the same.

export type RideStatus = "MATCHING" | "MATCHED" | "PICKED_UP" | "COMPLETED" | "CANCELLED" | "NO_DRIVERS";
export const UNDER_WAY: RideStatus[] = ["MATCHING", "MATCHED", "PICKED_UP"];
export interface Ride {
  rideId: string;
  status: RideStatus;
  driver: { name: string; car: string; plate: string } | null;
  cents: number;
  asked: number;
}
export interface DriverNow {
  offer: { offerId: string; rideId: string; expiresAt: string } | null;
  ride: Ride | null;
  restingUntil: string | null;
  serverTime: string;
}
export interface City {
  ready: boolean;
  drivers: { onDuty: number; silent: number; onRide: number };
  concert: { riders: number; requested: number; matched: number; nobody: number; failed: number; startedAt: string | null; settledAt: string | null } | null;
  partners: { maps: boolean; push: boolean };
}
export interface Answer {
  status: number;
  body: any; // the JSON, or null
  trace?: string;
}
export interface Call {
  as?: string;
  method: string;
  path: string;
  body?: unknown;
  headers?: Record<string, string>;
  seconds?: number;
}

/** Hears of every call, so that a journey can write the trace ids down. */
export const heard: { by: (line: string, method: string) => void } = { by: () => {} };

function open({ as, method, path, body, headers = {}, seconds = 10 }: Call): { call: ClientRequest; text: string; answer: Promise<Answer> } {
  const text = body === undefined ? "" : JSON.stringify(body);
  const given = { ...(as ? { "X-Acting-As": as } : {}), ...(text ? { "Content-Type": "application/json", "Content-Length": String(Buffer.byteLength(text)) } : {}), ...headers };
  // Looking up "localhost" took 5 s now and then on macOS: a request that was half sent meanwhile was rightly given up by the gateway (408).
  const to = new URL(path, BASE_URL);
  const host = to.host;
  if (/(^|\.)localhost$/.test(to.hostname)) to.hostname = "127.0.0.1"; // where compose.yaml publishes the port, and the cluster its own
  const call = request(to, { method, headers: { Host: host, ...given }, signal: AbortSignal.timeout(seconds * 1000), agent: false });
  const answer = new Promise<Answer>((resolve, reject) => {
    call.on("error", (e) => reject(new Error(`${method} ${path}: no answer (${e.message})`)));
    call.on("response", (response) => {
      const parts: Buffer[] = [];
      response.on("data", (d) => parts.push(d)).on("error", reject).on("end", () => {
        const [came, trace] = [Buffer.concat(parts).toString(), response.headers["x-trace-id"] as string | undefined];
        heard.by(`${as ?? "nobody"}: ${method} ${path} -> ${response.statusCode}${trace ? ` trace ${trace}` : ""}`, method);
        try {
          resolve({ status: response.statusCode!, body: came ? JSON.parse(came) : null, trace });
        } catch {
          reject(new Error(`${method} ${path}: ${response.statusCode}, and no JSON: ${came.slice(0, 80)}`));
        }
      });
    });
  });
  answer.catch(() => {}); // whoever waits for it hears of it
  return { call, text, answer };
}

export function send(what: Call): Promise<Answer> {
  const { call, text, answer } = open(what);
  call.end(text);
  return answer;
}

/**
 * Requests at the same moment: each has a connection of its own and has sent everything but its last byte, and then all the last bytes go
 * out in one go, in the order given. Every one needs a body.
 */
export async function sameMoment(calls: Call[]): Promise<Answer[]> {
  const held = calls.map(open);
  await Promise.all(held.map(({ call, text, answer }) => {
    if (!text) throw new Error("setup: a request without a body can't be held back");
    return Promise.race([new Promise<void>((ok) => call.write(text.slice(0, -1), () => ok())), answer.then(() => { throw new Error("setup: answered before it was whole"); })]);
  }));
  await sleep(50); // sent isn't read yet: the server gets a moment to take all of them up, and waits for the last bytes
  for (const { call, text } of held) call.end(text.slice(-1));
  return Promise.all(held.map((h) => h.answer));
}

export class Person {
  readonly id: string;

  constructor(id: string) {
    this.id = id;
  }

  call = (method: string, path: string, body?: unknown, options: { headers?: Record<string, string>; seconds?: number } = {}) => send({ as: this.id, method, path, body, ...options });

  /** The answer's body; anything but a 2xx is an error. */
  async json<T = any>(method: string, path: string, body?: unknown): Promise<T> {
    const answer = await this.call(method, path, body);
    if (answer.status < 200 || answer.status > 299) throw new Error(`${this.id}: ${method} ${path} -> ${answer.status} ${answer.body?.code ?? ""}`);
    return answer.body as T;
  }

  // ── As a rider ──
  fare = async (pickup: Place, destination: Place) => (await this.json<{ fareId: string }>("POST", "/api/fares", { pickup: { lat: pickup.lat, lng: pickup.lng }, destination })).fareId;
  request = (fareId: string) => this.json<Ride>("POST", "/api/rides", { fareId });
  current = async () => (await this.json<{ ride: Ride | null }>("GET", "/api/rides/current")).ride;
  ride = (id: string) => this.json<Ride>("GET", `/api/rides/${id}`);
  trips = async () => (await this.json<{ items: Ride[] }>("GET", "/api/rides?limit=50")).items;
  cancel = (id: string, seen: "MATCHING" | "MATCHED") => this.call("POST", `/api/rides/${id}/cancel`, { while: seen });

  // ── As a driver ──
  now = () => this.json<DriverNow>("GET", "/api/driver");
  back = () => this.json<DriverNow>("POST", "/api/driver/back");
  answer = (offer: string, answer: "ACCEPT" | "DECLINE") => this.call("PUT", `/api/driver/offers/${offer}`, { answer });
  ping = (session: string, seq: number, { lat, lng }: Place) => this.call("POST", "/api/driver/position", { session, seq, lat, lng }, { seconds: 2 });
}

/** The dispatcher, and the city's buttons. */
export class Dispatcher extends Person {
  constructor() {
    super("gwen");
  }
  city = () => this.json<City>("GET", "/api/city");
  partner = (which: "maps" | "push", answering: boolean) => this.json<City>("PUT", `/api/city/partners/${which}`, { answering });
  free = async (around: Place, radiusMetres = 10_000) =>
    (await this.json<{ drivers: { driverId: string; position: Place & { seenAt: string } }[]; serverTime: string }>("GET", `/api/dispatch/drivers?lat=${around.lat}&lng=${around.lng}&radiusMetres=${radiusMetres}`));
}

export const health = async () => (await send({ method: "GET", path: "/api/system/health" })).body as { status: string; services: Record<string, string> };
export const ready = async (service: string) => (await health()).services[service] === "UP";
export const everyServiceIsReady = async () => (await health()).status === "UP";
export const newSession = () => randomUUID();
