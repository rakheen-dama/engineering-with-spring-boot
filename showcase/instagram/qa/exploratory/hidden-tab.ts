// A feed page in a hidden tab asks for nothing, and when it is shown again it looks at once (contracts/README.md, "Polling by the page"). Not a journey.
//   node exploratory/hidden-tab.ts [seconds hidden=20]      CHROME=<a real Chrome>
// Playwright makes every tab look focused, so the tab is hidden in a plain Chrome over its debugging port; Playwright only prepares the profile.
import { spawn } from "node:child_process";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { chromium } from "@playwright/test";
import { BASE_URL } from "../support/env.ts";
import { photo } from "../support/files.ts";
import { wholeFeed } from "../support/posting.ts";
import { Halfstop } from "../support/screen.ts";
import { named, within } from "../support/wait.ts";
import { check, main, since } from "./lib.ts";

const CHROME = process.env.CHROME ?? "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const seconds = Number(process.argv[2] ?? 20);
const file = await photo("hidden-tab", { seed: 171 });

await main({ ana: ["ben"] }, async (scene) => {
  const { ana } = scene.people;
  await scene.has("ben", file, ["before"]);
  const profile = mkdtempSync(join(process.env.QA_TMP ?? tmpdir(), "halfstop-hidden-tab-"));
  const prepared = await chromium.launchPersistentContext(profile, { executablePath: CHROME, baseURL: BASE_URL });
  const app = new Halfstop(prepared.pages()[0] ?? (await prepared.newPage()));
  await app.open("/people");
  await app.actAs("ana");
  await prepared.close();

  const chrome = spawn(CHROME, ["--headless=new", "--remote-debugging-port=0", "--no-first-run", "--no-default-browser-check", `--user-data-dir=${profile}`, `${BASE_URL}/`], { stdio: ["ignore", "ignore", "pipe"] });
  let socket: WebSocket | undefined;
  try {
    const port = await new Promise<string>((ok, no) => {
      let said = "";
      setTimeout(() => no(new Error("setup: Chrome opened no debugging port")), 15_000).unref();
      chrome.stderr!.on("data", (d) => {
        const found = (said += d).match(/127\.0\.0\.1:(\d+)/);
        if (found) ok(found[1]);
      });
    });
    const debug = `http://127.0.0.1:${port}/json`;
    const tab = await within(15, "the page is there", async () => ((await (await fetch(`${debug}/list`)).json()) as { type: string; url: string; id: string; webSocketDebuggerUrl: string }[]).find((t) => t.type === "page" && t.url.startsWith(BASE_URL)));
    socket = new WebSocket(tab.webSocketDebuggerUrl);
    await new Promise((ok, no) => [socket!.addEventListener("open", ok), socket!.addEventListener("error", no)]);
    let n = 0;
    const asks: number[] = []; // when the page asked about its feed
    const waiting = new Map<number, (value: any) => void>();
    socket.addEventListener("message", ({ data }) => {
      const message = JSON.parse(data);
      if (message.method === "Network.requestWillBeSent" && new URL(message.params.request.url).pathname.startsWith("/api/feed")) asks.push(Date.now());
      waiting.get(message.id)?.(message.result?.result?.value);
    });
    const tell = (method: string, params = {}) => new Promise<any>((ok) => {
      waiting.set(++n, ok);
      socket!.send(JSON.stringify({ id: n, method, params }));
    });
    const evaluate = (expression: string) => tell("Runtime.evaluate", { expression });
    await tell("Network.enable");
    await within(15, "setup: while it is seen it asks again and again", () => asks.length >= 3);
    await fetch(`${debug}/new?about:blank`, { method: "PUT" }); // a new tab in front
    await within(10, "setup: the tab is hidden", async () => (await evaluate("document.visibilityState")) === "hidden");

    await named(Date.now() + 1000); // what was asked just before is answered
    const hidden = asks.length;
    const { draft } = await scene.sends("ben", file, "while nobody looks");
    const id = await scene.posted("ben", draft, 60);
    await within(20, "it is in Ana's feed", async () => (await wholeFeed(ana))[0]?.id === id);
    await named(Date.now() + seconds * 1000);
    check(asks.length === hidden, `hidden for more than ${seconds} s, the page asks for nothing`, `${asks.length - hidden} questions`);

    /** Shows it again: how long until it asks. Its own timer alone would come round every 3 s. */
    const shows = async () => {
      const shown = Date.now();
      await fetch(`${debug}/activate/${tab.id}`);
      const first = await within(5, "", () => asks.find((at) => at >= shown), 20).catch(() => undefined);
      return { shown, after: first === undefined ? Infinity : first - shown };
    };
    const { shown, after } = await shows();
    const there = `document.querySelector('[data-testid="new-posts"]')?.checkVisibility() || !!document.querySelector('[data-testid="post-${id}"]')`;
    check(await within(4, "", async () => await evaluate(there), 50).then(() => true, () => false), "shown again, it has the new post", since(shown));
    const waits = [after];
    for (let i = 0; i < 3; i++) {
      await fetch(`${debug}/new?about:blank`, { method: "PUT" });
      await within(10, "setup: the tab is hidden", async () => (await evaluate("document.visibilityState")) === "hidden");
      // Longer than its timer, so that nothing it asked before is still on its way, and each time by another bit, or a timer that goes on could keep in step.
      await named(Date.now() + 3100 + i * 800);
      waits.push((await shows()).after);
    }
    check(waits.every((ms) => ms < 300), "and asks at once, each of four times", `after ${waits.join(", ")} ms`);
  } finally {
    socket?.close();
    chrome.kill();
  }
});
