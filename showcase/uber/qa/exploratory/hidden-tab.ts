// A driver's page in a hidden tab: is the driver still found, and asked? Not a journey.
//   node exploratory/hidden-tab.ts [seconds hidden=75]      CHROME=<a real Chrome, not the headless shell>
// Playwright makes every tab look focused, so the tab is hidden in a plain Chrome over its debugging port; Playwright only prepares the
// profile: Dee on duty, which the page remembers (contracts/phone.md). Chrome slows a hidden tab's timers down after 5 s here, not minutes.
import { spawn } from "node:child_process";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { chromium } from "@playwright/test";
import { BASE_URL } from "../support/env.ts";
import { area, away, typed } from "../support/geo.ts";
import { Kerbline } from "../support/screen.ts";
import { requests } from "../support/road.ts";
import { within } from "../support/wait.ts";
import { check, main, since } from "./lib.ts";

const CHROME = process.env.CHROME ?? "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const seconds = Number(process.argv[2] ?? 75);
const here = area("J4");

await main("J4", async ({ ada, gwen, offers }) => {
  const profile = mkdtempSync(join(process.env.QA_TMP ?? tmpdir(), "kerbline-hidden-tab-"));
  const prepared = await chromium.launchPersistentContext(profile, { executablePath: CHROME, baseURL: BASE_URL });
  const app = new Kerbline(prepared.pages()[0] ?? (await prepared.newPage()));
  await app.open("/drive");
  await app.actAs("dee");
  await app.standAt(away(here, 300));
  await app.by("on-duty").click();
  const dee = async () => {
    const { drivers, serverTime } = await gwen.free(here);
    const found = drivers.find((d) => d.driverId === "dee");
    return found && (Date.parse(serverTime) - Date.parse(found.position.seenAt)) / 1000;
  };
  await within(20, `Dee is on duty at ${typed(here)}`, async () => (await dee()) !== undefined);
  await prepared.close();

  const chrome = spawn(CHROME, ["--headless=new", "--remote-debugging-port=0", "--no-first-run", "--no-default-browser-check", "--disable-field-trial-config",
    `--user-data-dir=${profile}`, "--enable-features=IntensiveWakeUpThrottling:grace_period_seconds/5", `${BASE_URL}/drive`], { stdio: ["ignore", "ignore", "pipe"] });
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
    const evaluate = (expression: string) => new Promise<any>((ok) => {
      const id = ++n;
      const hear = ({ data }: MessageEvent) => {
        const message = JSON.parse(data);
        if (message.id !== id) return;
        socket!.removeEventListener("message", hear);
        ok(message.result?.result?.value);
      };
      socket!.addEventListener("message", hear);
      socket!.send(JSON.stringify({ id, method: "Runtime.evaluate", params: { expression } }));
    });
    await within(20, "opened again, the page is on duty by itself", async () => (await evaluate(`document.querySelector('[data-testid="duty"]')?.dataset.state`)) === "on");
    await fetch(`${debug}/new?about:blank`, { method: "PUT" }); // a new tab in front
    await within(10, "setup: the tab is hidden", async () => (await evaluate("document.visibilityState")) === "hidden");

    const hidden = Date.now();
    const ages: (number | undefined)[] = [];
    while (Date.now() < hidden + seconds * 1000) {
      ages.push(await dee());
      await new Promise((r) => setTimeout(r, 1000));
    }
    const missed = ages.filter((a) => a === undefined).length;
    check(missed === 0, `hidden for ${seconds} s, Dee is found all the time`, `${missed} of ${ages.length} looks missed; her last ping was ${Math.max(...ages.map((a) => a ?? 0)).toFixed(0)} s old at most, of 30`);

    const { id, at } = await requests(ada, here);
    const offer = await within(30, "Dee is asked", async () => (await offers(id)).find((o) => o.driver === "dee"));
    console.log(`      asked ${since(at)} after the request`);
    check((await evaluate("document.visibilityState")) === "hidden", "setup: still hidden");
    await fetch(`${debug}/activate/${tab.id}`);
    const card = await within(4, "", async () => (await evaluate(`document.querySelector('[data-testid="offer"]')?.dataset.offer`)) === offer.id, 200).catch(() => false);
    check(card !== false, "she comes back to the tab, and the offer is on the screen");
  } finally {
    socket?.close();
    chrome.kill();
  }
});
