import { setTimeout as sleep } from "node:timers/promises";
import { askBoard, desks, isReady, send, type BoardAnswer, type SheetsAnswer } from "../support/api";
import { expect, test } from "../support/fixtures";
import { plain } from "../support/screen";
import { offlineLine, stoppedLine, WINDOWS } from "../support/times";
import { by, named, within } from "../support/wait";

// ACCEPTANCE.md J8. The board never goes back in time. Triggered from outside.

/** The figures in an answer: everything but its own time, its state and its facts. */
const figures = (body: any): string => {
  const { serverTime, state, facts, ...rest } = body;
  return JSON.stringify(rest);
};
/** `busy` only means "ask again in a second" (contracts/README.md): this journey asks for forty things at once. Anything else is an answer. */
const patiently = async (path: string) => {
  let answer = await send({ path, seconds: 5 });
  for (let again = 0; answer.code === "busy" && again < 5; again++) {
    await sleep(1000);
    answer = await send({ path, seconds: 5 });
  }
  return answer;
};
const of = (path: string) => async () => {
  const answer = await patiently(path);
  return answer.status === 200 ? { revision: answer.body.revision as number, text: figures(answer.body), body: answer.body } : null;
};

test("J8 the board never goes back in time", async ({ journey }) => {
  const app = await journey.open("/?window=today");
  await desks.lend(200);
  await within(20, "setup: the board moves with the desks", async () => (await app.watch.pictures()).filter((p) => p.rows.length).length > 3);

  await test.step("1. top-titles is killed, and started when the page says `offline`", async () => {
    const killed = await journey.kill("top-titles");
    const offline = await app.watch.until(killed.from + 8000, "within 8 s the page says `offline`", (p) => p.state === "offline", killed.from);
    const started = await journey.start("top-titles");
    const last = (await app.watch.pictures()).filter((p) => p.at < offline.at && p.state !== "offline").at(-1)!;
    expect([offline.revision, offline.countedUpTo], "with the last figures").toEqual([last.revision, last.countedUpTo]);
    expect(offline.rows.map((r) => r.slice(0, 4)), "every row of them").toEqual(last.rows.map((r) => r.slice(0, 4)));
    expect(offline.rows.length, "setup: there were some").toBeGreaterThan(0);
    expect(plain(offline.line), "and their time").toContain(offlineLine(offline.countedUpTo, offline.at));

    const ready = by(started + 60_000, "top-titles is ready within 60 s of the start", async () => (await isReady("top-titles")) && Date.now());
    ready.catch(() => {}); // heard below
    // From its first answer on, every 100 ms for 20 s.
    const older: string[] = [];
    let [first, reads, highest] = [0, 0, offline.revision];
    while (!first || Date.now() < first + 20_000) {
      const asked = Date.now();
      if (!first && asked > started + 60_000) throw new Error("top-titles gave no answer within 60 s of its start");
      const answer = await askBoard("today", 1);
      if (answer.status === 200) {
        first ||= answer.got;
        reads++;
        const { revision } = answer.body as BoardAnswer;
        if (revision < highest) older.push(`${((answer.got - first) / 1000).toFixed(1)} s after its first answer: revision ${revision}, and the last one was ${highest}`);
        highest = Math.max(highest, revision);
      }
      await sleep(Math.max(0, asked + 100 - Date.now()));
    }
    expect(older.slice(0, 5), "no revision is lower than the last one the page saw").toEqual([]);
    expect(reads, "setup: read about every 100 ms").toBeGreaterThan(100);
    expect(highest, "and new ones came").toBeGreaterThan(offline.revision);
    const readyAt = await ready;
    await app.watch.until(readyAt + 15_000, "the page is `live` again within 15 s of ready", (p) => p.state === "live", offline.at + 1); // it fails if the page was loaded again
  });

  await test.step("2. loan-counter is stopped, Redis is killed, and started after 20 s", async () => {
    await journey.stop("loan-counter");
    // The last publication has arrived everywhere: nothing has changed for as long as one would take.
    const list = of("/v1/sheets");
    let was = "";
    let since = Date.now();
    await within(20, "setup: the last figures are there", async () => {
      const now = JSON.stringify([...(await Promise.all(WINDOWS.map((w) => of(`/v1/board/${w}?limit=1000`)()))), await list()].map((f) => f!.text));
      if (now !== was) [was, since] = [now, Date.now()];
      return Date.now() - since > 3000;
    });
    const sheets = ((await list())!.body as SheetsAnswer).sheets;
    expect(sheets.length, "setup: there are sheets").toBeGreaterThan(20);
    const everything = [...WINDOWS.map((w) => `/v1/board/${w}?limit=1000`), "/v1/sheets", ...sheets.map((s) => `/v1/sheets/${s.kind}/${s.id}?limit=1000`)].map((path) => ({ path, ask: of(path) }));
    const unread: string[] = [];
    const before = await Promise.all(everything.map(async (e) => {
      const answer = await patiently(e.path);
      if (answer.status !== 200) unread.push(`${e.path}: ${answer.status} ${answer.code}`);
      return { ...e, figures: { revision: answer.body?.revision as number, text: answer.status === 200 ? figures(answer.body) : "" } };
    }));
    expect(unread, "before Redis dies every board and sheet can be read").toEqual([]);

    const { from, to } = await journey.kill("redis");
    await app.watch.until(from + 20_000, "meanwhile the page says `offline`", (p) => p.state === "offline", from);
    await named(from + 20_000);
    const at = await journey.start("redis");
    const wrong: string[] = [];
    let missing = before;
    // Each of them comes back as it was: an answer with other figures is one too many, also in the first moments.
    const back = by(at + 20_000, "within 20 s of the start the last figures are back, sheets included", async () => {
      const still: typeof before = [];
      for (const e of missing) {
        const now = await e.ask();
        if (!now) still.push(e);
        else if (now.text !== e.figures.text) wrong.push(`${e.path}: revision ${now.revision}, and before Redis died ${e.figures.revision}`);
      }
      missing = still;
      return !missing.length;
    }).catch((e) => {
      throw new Error(`${e.message}: ${missing.slice(0, 5).map((m) => m.path).join(", ")}`);
    });
    const [, shown] = await Promise.all([back, app.watch.until(at + 20_000, "within 20 s of the start the line says `stopped`", (p) => p.state === "stopped", at)]);
    expect(wrong, "the last figures, with the same revision as before Redis died").toEqual([]);
    expect([shown.revision, shown.rows.length > 0], "the page shows them").toEqual([before[1].figures.revision, true]);
    expect(plain(shown.line)).toContain(stoppedLine(shown.countedUpTo, Date.now()));
    const meanwhile = (await app.watch.pictures()).filter((p) => p.at > to && p.at < at);
    expect(meanwhile.slice(meanwhile.findIndex((p) => p.state === "offline")).filter((p) => p.state !== "offline").length, "it said `offline` until then").toBe(0);
  });

  await test.step("3. loan-counter is started", async () => {
    const at = await journey.start("loan-counter");
    await Promise.all([
      app.watch.until(at + 60_000, "within 60 s of the start the page is `live`", (p) => p.state === "live", at),
      journey.watch.until(at + 60_000, "within 60 s of the start the board is `live`", (s) => s.state === "live", { from: at }),
    ]);
  });
});
