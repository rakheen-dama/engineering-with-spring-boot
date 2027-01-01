// The independent QA: callers that are slow or never read, hundreds of them, while a desk hands in and somebody looks at the board.
//   node exploratory/qa-slow.ts
import { connect, type Socket } from "node:net";
import { setTimeout as sleep } from "node:timers/promises";
import { ask, Books, pass, say } from "./qa-books.ts";
import { audit, ready, until } from "./qa-parts.ts";

await until(60_000, "ready", ready);
const books = new Books("slow", 8); await books.begin();
let over = false; const lending = books.lend(200, () => over, 10);
const many = (n: number, first: string, then?: (s: Socket) => void, deaf = false) => Array.from({ length: n }, () => { const s = connect({ port: 31100, host: "127.0.0.1" }); s.on("error", () => {}); s.write(first); if (deaf) s.pause(); else s.resume(); then?.(s); return s; });
const trickle = (text: string) => (s: Socket) => { let i = 0; const t = setInterval(() => { if (s.destroyed || i >= text.length) clearInterval(t); else s.write(text[i++]); }, 1000); };
const head = (path: string, more: string) => `${path} HTTP/1.1\r\nHost: 127.0.0.1:31100\r\n${more}`;
const scenes: [string, () => Socket[]][] = [
  ["300 that send a letter of a head a second", () => many(300, "GET /v1/board/ever HT", trickle("TP/1.1\r\nHost: x\r\nX-A: aaaaaaaaaaaaaaaaaaaaaaaaaaa"))],
  ["300 with a good pass and a letter of a body a second", () => many(300, head("POST /v1/loans", `Authorization: Bearer ${pass("qa-9")}\r\nIdempotency-Key: k\r\nContent-Type: application/json\r\nContent-Length: 5000\r\n\r\n{`), trickle(" ".repeat(60)))],
  ["300 without a pass and a letter of a body a second", () => many(300, head("POST /v1/loans", "Idempotency-Key: k\r\nContent-Type: application/json\r\nContent-Length: 5000\r\n\r\n{"), trickle(" ".repeat(60)))],
  ["300 that ask for a thousand titles ten times and never read", () => many(300, head("GET /v1/board/ever?limit=1000", "\r\n").repeat(10), undefined, true)],
];
for (const [what, go] of scenes) {
  const [handed, odd] = [new Map(books.answers), new Map(books.odd)], from = Date.now();
  books.slowest = { in: 0, board: 0 };
  const all = go(); await sleep(20_000);
  const diff = (now: Map<string, number>, was: Map<string, number>) => [...now].map(([k, v]) => [k, v - (was.get(k) ?? 0)] as const).filter(([, v]) => v).map(([k, v]) => `${k} x${v}`).join(", ");
  say(`${what}: after 20 s ${all.filter((s) => !s.destroyed).length} are still there; handing in: ${diff(books.answers, handed)}, slowest ${books.slowest.in} ms; looking: ${diff(books.odd, odd) || "always 200"}, slowest ${books.slowest.board} ms`);
  for (const s of all) s.destroy(); await sleep(4000); void from;
  const a = await ask("GET", "/v1/board/ever"); say(`   4 s later: ${a.status} in ${a.got - a.sent} ms`);
}
over = true; await lending; await books.exact(60); await books.stop(); books.judge(); books.wrong.push(...(await audit({ prefix: books.prefix, counts: books.ever() })));
for (const w of books.wrong.slice(0, 20)) say(`WRONG ${w}`); say(books.wrong.length ? "WRONG" : "nothing wrong"); process.exit(books.wrong.length ? 1 : 0);
