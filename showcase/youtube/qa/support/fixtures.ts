import { readFileSync, writeFileSync } from "node:fs";
import { expect, test as base, type APIRequestContext, type Browser, type Page } from "@playwright/test";
import { health, Person, type Name } from "./api";
import { BASE_URL, invocation, K3D } from "./env";
import { clipA as clipAFile } from "./files";
import { service } from "./infra";
import { Benchreel } from "./screen";
import { isRunning } from "./stack";
import { Traffic } from "./traffic";
import { by, within } from "./wait";
import { writeDown } from "./watching";

// What a journey works with. Whatever it did, passed or not, it ends with everything running, nothing half uploaded
// and nothing in progress.

/** One device: a Google Chrome of its own, with somebody in front of it. */
export class Device {
  constructor(private readonly browser: Browser, readonly page: Page, readonly app: Benchreel, readonly traffic: Traffic, readonly name: string) {}

  get player() {
    return this.app.player;
  }

  get isOpen() {
    return this.browser.isConnected();
  }

  async close() {
    if (!this.isOpen) return;
    await this.page.context().close(); // writes the video
    await this.browser.close();
  }
}

export class Journey {
  readonly mara: Person;
  readonly tomas: Person;
  readonly ines: Person;
  readonly wil: Person;
  private readonly devices: Device[] = [];
  private readonly down = new Set<string>();
  private readonly uploaded: { by: Person; id: string }[] = [];

  constructor(private readonly request: APIRequestContext, private readonly launch: () => Promise<Browser>) {
    [this.mara, this.tomas, this.ines, this.wil] = (["Mara", "Tomas", "Ines", "Wil"] as const).map((n) => new Person(request, n));
  }

  // ── People and devices ──

  /** A new browser with this person on the shelf. */
  async device(name: Name): Promise<Device> {
    const info = base.info();
    const number = this.devices.length + 1;
    const browser = await this.launch();
    const size = { width: 1440, height: 900 };
    const context = await browser.newContext({ baseURL: BASE_URL, viewport: size, recordVideo: { dir: info.outputPath(`video-${number}-${name}`), size } });
    context.setDefaultTimeout(15_000); // for a click or a field; without it one that can't work waits for the journey's end
    await context.addInitScript(writeDown);
    const page = await context.newPage();
    const device = new Device(browser, page, new Benchreel(page), await Traffic.of(page), `${number}-${name}`);
    this.devices.push(device);
    await page.goto("/");
    await device.app.actAs(name);
    await device.app.go("shelf");
    return device;
  }

  /** Uploads on the page. What it makes is put in order after the journey. */
  async upload(device: Device, who: Person, ...[file, title, summary]: Parameters<Benchreel["upload"]>) {
    const upload = await device.app.upload(file, `QA ${title}`, summary);
    this.remember(who, upload.id);
    return upload;
  }

  remember(by: Person, id: string) {
    this.uploaded.push({ by, id });
  }

  // ── Breaking things from outside ──

  /** Stops or kills a container while `during` runs. `startAgain` is for the journey; afterwards it is done in any case. */
  async without(name: string, how: "stop" | "kill", during: (startAgain: () => number) => Promise<void>) {
    this.down.add(name);
    const startAgain = () => {
      const at = Date.now();
      if (this.down.delete(name)) service(name).start();
      return at;
    };
    try {
      service(name)[how]();
      expect(await isRunning(name), `${name} is down`).toBe(false);
      await during(startAgain);
    } finally {
      startAgain();
    }
  }

  health = async () => (await health(this.request)).services;
  ready = async (name: string) => (await this.health())[name] === "UP";

  // ── At the end ──

  async putBack() {
    for (const device of this.devices.filter((d) => d.isOpen)) {
      await device.page.screenshot({ path: base.info().outputPath(`at-the-end-${device.name}.png`), fullPage: true }).catch(() => {});
      await device.close().catch(() => {});
    }
    // Still down only when the journey ran out of time: then nobody waits for its `finally`.
    const stuck = [...this.down].filter((name) => {
      try {
        service(name).start();
        return false;
      } catch {
        return true;
      }
    });
    expect(stuck, "everything could be started again").toEqual([]);
    await within(120, "every service is ready again", async () => Object.values(await this.health()).every((s) => s === "UP"), 1000);
    for (const { by: maker, id } of this.uploaded) {
      const answer = await maker.call("GET", `/api/clips/${id}`);
      if (answer.ok() && (await answer.json()).status === "unfinished") await maker.call("DELETE", `/api/uploads/${id}`);
    }
    await by(Date.now() + 240_000, "nothing of the journey is in progress", async () => {
      const all = await Promise.all(this.uploaded.map(({ by: maker, id }) => maker.call("GET", `/api/clips/${id}`)));
      const states = await Promise.all(all.map(async (a) => (a.ok() ? (await a.json()).status : "gone")));
      return states.every((s) => ["ready", "refused", "gone"].includes(s));
    }, 1000);
  }

  // ── Clip A ──

  /** Uploaded once for each `npx playwright test`, by the first journey that wants it: nobody has watched it before then. */
  async clipA(): Promise<string> {
    const note = `${base.info().config.metadata.reports}/clip-a.json`;
    const known = (() => {
      try {
        return JSON.parse(readFileSync(note, "utf8"));
      } catch {
        return null;
      }
    })();
    if (known?.invocation === invocation()) return known.id;
    return base.step("clip A is uploaded, once", async () => {
      const id = await this.mara.upload(await clipAFile(), "QA clip A, 90 s of noise");
      await this.mara.becomes(id, "ready", Date.now() + 4 * 60_000);
      const { qualities } = await this.mara.watch(id);
      const needs = qualities.find((q) => q.name === "480p")!.bitsPerSecond;
      expect(needs, "clip A's 480p must not fit into 1.2 Mbit/s").toBeGreaterThan(1_200_000);
      writeFileSync(note, JSON.stringify({ invocation: invocation(), id }));
      return id;
    });
  }
}

/** On k3d the app only has to show that it deploys and works: what stops or kills a part of it is tried on compose, where nothing else runs. */
const COMPOSE_ONLY: Record<string, string> = {
  J4: "J4 kills Redis",
  J5: "J5 stops processing-service, and deletes a run in Temporal",
  J6: "J6 kills processing-service",
  J7: "J7 kills storage for two minutes",
};

export const test = base.extend<{ journey: Journey }>({
  journey: async ({ playwright }, use, info) => {
    const why = COMPOSE_ONLY[info.title.slice(0, 2)];
    info.skip(K3D && !!why, `${why}, which is tried on compose only (deploy/DEPLOYMENT.md)`);
    const request = await playwright.request.newContext({ baseURL: BASE_URL });
    const journey = new Journey(request, () =>
      playwright.chromium.launch({
        channel: "chrome", // Playwright's own Chromium has no H.264 and no AAC
        args: ["--disable-audio-output"], // sound is decoded and can be measured, but the laptop stays silent and its sound device out of it
      }));
    await use(journey);
    await test.step("at the end: everything runs, nothing is left half done", () => journey.putBack());
    await request.dispose();
  },
});

export { expect };
