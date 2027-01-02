// Independent QA: what "Behind the scenes" says, against the rows, the bytes and the edge's own log; and the feed by keyboard. Not a journey.
//   node exploratory/ind-drawer.ts
import { execFileSync } from "node:child_process";
import { photo, video } from "../support/files.ts";
import { container } from "../support/infra.ts";
import { copiesOf } from "../support/rows.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, DESK, sleep, tab, type Window } from "./ind-page.ts";

const small = await photo("ind-drawer", { seed: 190 }); const film = await video("ind-drawer", 12, 191);
await main({ ana: ["ben", "the-gallery"], cleo: ["ben"] }, async (scene) => chrome(async (browser) => {
  const { ben, ana } = scene.people;
  /** What the drawer says; once it says all of these, or after 20 s whatever it says by then. */
  const facts = async (w: Window, ...wanted: RegExp[]) => {
    if (!(await w.page.getByText("What the backend did").filter({ visible: true }).count())) await w.by("behind-the-scenes-toggle").click();
    await sleep(600);
    let said = await drawer(w);
    if (wanted.length) await within(20, "the drawer says it", async () => { said = await drawer(w); return wanted.every((r) => said.some((f) => r.test(f))); }).catch(() => {});
    return said;
  };
  const drawer = async (w: Window) => (await w.page.locator("body").innerText()).split("What the backend did")[1]?.split("The last calls")[0].split("\n").filter(Boolean) ?? [];
  const w = await tab(await context(browser, { viewport: DESK }), "ben", "/new"); const caption = scene.caption("drawer");
  await w.choose(small.path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await w.page.waitForURL("**/drafts");
  const p = await within(30, "posted", async () => (await ben.json("GET", "/api/people/ben/posts?limit=1")).items.find((x: any) => x.caption === caption), 200);
  const copies = await within(20, "Ana and Cleo have copies", async () => { const now = await copiesOf(p.id); return now.length === 2 && now; });
  const said = await facts(w, /Copied to 2 feeds/, /went straight to storage, in 1 part/); console.log(`      My drafts: ${said.join(" | ")}`);
  check(said.some((f) => f.includes(`Copied to ${copies.length} feed`)), "how many feeds it was copied to", copies.map((c) => c.reader).join()); check(said.some((f) => /went straight to storage, in 1 part/.test(f)), "straight to storage", small.bytes);
  const d = await scene.sends("ben", film, "drawer film"); await w.open("/drafts"); await sleep(6000); console.log(`      while a film is made: ${(await facts(w)).join(" | ")}`); const v = await scene.posted("ben", d.draft, 60);
  const r = await tab(await context(browser, { viewport: DESK }), "ana", `/posts/${v}`); await within(20, "it plays", async () => (await r.by("video").first().getAttribute("data-playing")) === "true"); await sleep(8000); const played = await facts(r); console.log(`      the film: ${played.join(" | ")}`);
  const log = execFileSync("docker", ["logs", "--since", "60s", container("edge")], { encoding: "utf8" }).split("\n").filter((l) => l.includes(d.draft) && /p\/\d+\.m4s/.test(l)).map((l) => JSON.parse(l)); const by = Object.entries(Object.groupBy(log, (l: any) => `${l.file.split("/")[0]} ${l.cache}`)).map(([k, l]) => `${k} ${l!.length} (${l!.reduce((s: number, x: any) => s + x.bytes, 0)} bytes)`); console.log(`      the edge's log: ${by.join(", ")}`);
  await r.open("/"); await sleep(2500); console.log(`      the feed: ${(await facts(r)).join(" | ")}`);
  const trace = r.page.locator('a[href*="/trace/"]').first(); const href = await trace.getAttribute("href"); const id = href!.split("/trace/")[1]; let found = ""; await within(20, "the trace is there", async () => { found = await (await fetch(`http://127.0.0.1:31130/api/v3/traces/${id}`)).text(); return found.includes("feed-service") && found.includes("gateway"); }, 500).catch(() => {}); check(found.includes("feed-service") && found.includes("gateway"), "the link leads to the call's trace", href); 
  // By keyboard, once the feed is there
  await r.open("/"); await within(10, "posts", async () => (await r.posts()).length > 5); const way: string[] = []; for (let i = 0; i < 20; i++) { await r.page.keyboard.press("Tab"); way.push(await r.page.evaluate(() => { const e = document.activeElement as HTMLElement; const s = getComputedStyle(e); return `${e.tagName.toLowerCase()} ${(e.getAttribute("aria-label") || e.innerText || "").replace(/\s+/g, " ").slice(0, 24)}${s.outlineStyle === "none" ? " [no outline]" : ""}`; })); } console.log(`      Tab: ${way.join(" → ")}`); check(!way.some((x) => x.includes("[no outline]")), "the focus can be seen", way.filter((x) => x.includes("[no")).join());
  check(way.some((x) => /^a Ben/.test(x)), "the posts can be reached by keyboard");
}));
