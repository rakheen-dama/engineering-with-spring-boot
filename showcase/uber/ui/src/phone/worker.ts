import type { Place } from "../logic/geo.ts";
import { ask, type Call } from "../logic/http.ts";
import { Phone, type Snapshot, type World } from "./phone.ts";

// The phone's dedicated worker: this file only connects it to the browser. A worker's timers go on while its tab is hidden.

export type Command =
  | { do: "begin"; driver: string }
  | { do: "on-duty"; place: Place; pressed: boolean }
  | { do: "put-at"; place: Place }
  | { do: "off-duty" | "accept" | "decline" | "back" | "pick-up" | "finish" | "cancel" };
export type Told = { snapshot: Snapshot } | { call: Call };

const tell = (told: Told) => self.postMessage(told);

function world(driver: string): World {
  const lockName = `kerbline-phone-${driver}`;
  return {
    now: () => performance.now(),
    after(ms, then) {
      const timer = setTimeout(then, ms);
      return () => clearTimeout(timer);
    },
    ask: (method, path, body, { deadlineMs, background }) => ask({ method, path, as: driver, body, deadlineMs }, (call) => tell({ call: { ...call, background } })),
    push(heard, ended) {
      const open = new AbortController();
      void listen(driver, open.signal, heard).finally(ended);
      return () => open.abort();
    },
    lock: () =>
      new Promise((resolve) => {
        void navigator.locks.request(lockName, { ifAvailable: true }, (lock) => (lock ? new Promise<void>((letGo) => resolve(letGo)) : resolve(null))).catch(() => resolve(null));
      }),
    unlocked: () => navigator.locks.request(lockName, () => {}),
    session: () => crypto.randomUUID(),
    tell: (snapshot) => tell({ snapshot }),
  };
}

/** Reads the push stream until it ends: with `fetch`, because an EventSource can't say who is asking. */
async function listen(driver: string, signal: AbortSignal, heard: (text: string) => void) {
  const started = performance.now();
  const log = (status: number | null, traceId: string | null) =>
    signal.aborted || tell({ call: { method: "GET", path: "/api/driver/push", status, durationMs: Math.round(performance.now() - started), traceId, background: true } });
  let response: Response;
  try {
    response = await fetch("/api/driver/push", { headers: { Accept: "text/event-stream", "X-Acting-As": driver }, credentials: "omit", cache: "no-store", signal });
  } catch {
    return log(null, null);
  }
  log(response.status, response.headers.get("X-Trace-Id"));
  if (!response.ok || !response.body) return void response.body?.cancel().catch(() => {});
  try {
    const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
    for (let piece = await reader.read(); !piece.done; piece = await reader.read()) heard(piece.value);
  } catch {
    // Broken off, or closed by the phone.
  }
}

let phone: Phone | null = null;

self.addEventListener("message", ({ data }: MessageEvent<Command>) => {
  if (data.do === "begin") {
    phone = new Phone(world(data.driver));
    return phone.open();
  }
  if (!phone) return;
  switch (data.do) {
    case "on-duty": return void phone.goOnDuty(data.place, data.pressed);
    case "put-at": return phone.putAt(data.place);
    case "off-duty": return void phone.goOffDuty();
    case "accept": return phone.accept();
    case "decline": return phone.decline();
    case "back": return phone.back();
    case "pick-up": return phone.pickUp();
    case "finish": return phone.finish();
    case "cancel": return phone.cancel();
  }
});
