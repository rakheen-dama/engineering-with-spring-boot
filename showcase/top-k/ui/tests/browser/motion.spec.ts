// Risk 5 of the plan: a hundred rows, a change every 2 s, on a phone and on a wall. Layout shift 0, and every row stays the
// element it was. Frame times are printed, not asserted: MOTION=<seconds> to watch for longer, in $K/quiet.sh.
import { TITLES, type Mock } from "../../dev/mock.ts";
import { expect, test } from "./fixtures.ts";

const seconds = Number(process.env.MOTION ?? 9);

/** Somebody new to the first place, others past the edge between the large and the small rows, some off the list. */
function stir(mock: Mock, turn: number) {
  const first = Math.max(...mock.loans["last-60-minutes"].values());
  const [a, b, c] = [150, 280, 410].map((n) => TITLES[n + turn].titleId);
  mock.loans["last-60-minutes"].set(a, first + 5);
  mock.loans["last-60-minutes"].set(b, Math.round(first * 0.4));
  mock.loans["last-60-minutes"].set(c, Math.round(first * 0.2));
  mock.loans["last-60-minutes"].delete(TITLES[turn * 2].titleId);
  mock.lendSome(120);
}

for (const [name, viewport, address, slower] of [
  ["a phone", { width: 390, height: 844 }, "/", 4],
  ["a desk", { width: 1280, height: 860 }, "/", 1],
  ["a wall", { width: 1920, height: 1080 }, "/?wall=1", 1],
  ["a large wall", { width: 3840, height: 2160 }, "/?wall=1", 1],
] as const)
  test(`the board moves without a jump on ${name}`, async ({ mock, open, page, by }) => {
    test.setTimeout(90_000 + seconds * 1000);
    mock.afternoon();
    mock.publishing = false;
    await page.setViewportSize(viewport);
    await page.addInitScript(() => {
      const seen = { shift: 0, shifts: [] as string[], long: 0, frames: [] as number[] };
      Object.assign(window, { seen });
      new PerformanceObserver((l) => l.getEntries().forEach((e) => {
        const s = e as PerformanceEntry & { value: number; sources: { node?: Element }[] };
        seen.shift += s.value;
        seen.shifts.push(s.sources.map((x) => x.node?.outerHTML?.slice(0, 120) ?? `text "${x.node?.textContent}" in ${x.node?.parentElement?.outerHTML.slice(0, 160)}`).join(" | "));
      })).observe({ type: "layout-shift", buffered: true });
      new PerformanceObserver((l) => l.getEntries().forEach((e) => (seen.long = Math.max(seen.long, e.duration)))).observe({ type: "longtask", buffered: true });
      let last = 0;
      const frame = (t: number) => {
        if (last) seen.frames.push(t - last);
        last = t;
        requestAnimationFrame(frame);
      };
      requestAnimationFrame(frame);
    });
    if (slower > 1) await (await page.context().newCDPSession(page)).send("Emulation.setCPUThrottlingRate", { rate: slower });
    await open(address);
    const rows = page.locator("[data-testid^=row-]");
    await expect(rows.first()).toBeVisible();
    const shown = await rows.count();
    await page.evaluate(() => {
      const seen = (window as any).seen;
      seen.frames.length = 0;
      seen.long = 0;
      seen.rows = new Map([...document.querySelectorAll<HTMLElement>("[data-testid^=row-]")].map((r) => [r.dataset.title, r]));
      seen.elsewhere = [];
      seen.moved = 0;
      seen.fewest = seen.rows.size;
      let ranks = new Map<string, string>();
      // After every change: a title that was listed has kept its element.
      new MutationObserver(() => {
        const now = new Map([...document.querySelectorAll<HTMLElement>("[data-testid^=row-]")].map((r) => [r.dataset.title!, r]));
        for (const [id, row] of now) {
          if (seen.rows.has(id) && seen.rows.get(id) !== row) seen.elsewhere.push(id);
          if (ranks.has(id) && ranks.get(id) !== row.dataset.rank) seen.moved++;
        }
        ranks = new Map([...now].map(([id, row]) => [id, row.dataset.rank!]));
        seen.rows = now;
        seen.fewest = Math.min(seen.fewest, now.size);
      }).observe(document.querySelector(".rows")!, { subtree: true, childList: true, attributes: true, attributeFilter: ["data-rank", "data-loans"] });
    });
    const turns = Math.floor(Math.max(seconds, address === "/" ? 0 : 18) / 2); // a wall changes its window after 15 s

    for (let turn = 0; turn < turns; turn++) {
      stir(mock, turn);
      mock.publish();
      await expect(by("board")).toHaveAttribute("data-revision", String(mock.revision));
      await page.waitForTimeout(600);
    }
    const seen = await page.evaluate(() => {
      const { shift, shifts, long, frames, elsewhere, moved, fewest } = (window as any).seen;
      const sorted = [...frames].sort((a: number, b: number) => a - b);
      const share = (p: number) => sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * p))];
      return { shift, shifts, long, frames: sorted.length, p50: share(0.5), p99: share(0.99), most: sorted.at(-1), over20: sorted.filter((f: number) => f > 20).length, over50: sorted.filter((f: number) => f > 50).length, elsewhere, moved, fewest };
    });
    console.log(name, `${shown} rows, ${turns} changes, CPU ${slower}x slower:`, JSON.stringify({ ...seen, shifts: seen.shifts.length, elsewhere: seen.elsewhere.length }));
    expect(seen.shifts).toEqual([]);
    expect(seen.shift).toBe(0);
    expect(seen.elsewhere).toEqual([]);
    expect(seen.moved).toBeGreaterThan(turns);
    expect(seen.fewest).toBe(shown);
  });
