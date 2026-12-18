import type { Request } from "@playwright/test";
import { fortyMegabytes } from "../support/files";
import { expect, test } from "../support/fixtures";
import { by, within } from "../support/wait";

// Somebody else sits down at the same page: nothing of the first person goes on, or reaches the second.

const actingAs = (r: Request) => r.headers()["x-acting-as"];

test("switching person in the middle of an upload", async ({ journey }) => {
  const { mara, tomas } = journey;
  const laptop = await journey.device("Mara");
  const { page, app, traffic } = laptop;
  await traffic.limit(8); // 40 MB take 40 s
  const { id } = await journey.upload(laptop, mara, (await fortyMegabytes()).right, "handed over");
  await within(30, "the first parts have arrived", async () => (await mara.get(`/api/uploads/${id}`)).stored.length >= 1);

  await test.step("thought better of it: the upload goes on", async () => {
    const before = (await mara.get(`/api/uploads/${id}`)).stored.length;
    page.once("dialog", (d) => void d.dismiss());
    await page.getByTestId("switcher").click();
    await page.locator("[role=menuitem], [role=menuitemradio], [role=option]").filter({ hasText: /^\s*Tomas/ }).click();
    await expect(page.getByTestId("switcher")).toContainText("Mara");
    await within(30, "more parts arrive", async () => (await mara.get(`/api/uploads/${id}`)).stored.length > before);
  });

  await test.step("switched: it stops, and Tomas sees nothing of it", async () => {
    const asked: Request[] = [];
    let warned = "";
    page.once("dialog", (d) => ((warned = d.message()), void d.accept()));
    await app.actAs("Tomas");
    expect(warned, "the page asks first").toMatch(/upload/i);
    const switched = Date.now();
    page.on("request", (r) => asked.push(r));
    const { stored } = await mara.get(`/api/uploads/${id}`);
    expect(stored.length, "it was in the middle").toBeLessThan(8);
    await app.go("upload");
    await expect(page.getByText("handed over"), "nothing of Mara's upload").toHaveCount(0);
    await expect(app.unfinished(id)).toHaveCount(0);
    await app.go("bench");
    await expect(app.card(id)).toHaveCount(0);
    await traffic.limit(null); // whatever were still being sent would be there in a moment
    await app.go("shelf");
    await by(switched + 20_000, "the shelf has asked a few times", () => asked.filter((r) => r.url().endsWith("/api/positions")).length >= 3);
    expect([...new Set(asked.filter((r) => r.url().includes("/api/")).map(actingAs))], "every call is Tomas's").toEqual(["tomas"]);
    expect(traffic.parts(id).filter((p) => p.at > switched), "no part is sent any more").toEqual([]);
    expect((await mara.get(`/api/uploads/${id}`)).stored, "and none arrived").toEqual(stored);
    expect((await mara.clip(id)).status, "Mara can go on with it").toBe("unfinished");
    expect((await tomas.call("GET", `/api/uploads/${id}`)).status()).toBe(404);
  });
});

test("switching person while a clip plays", async ({ journey }) => {
  const { ines, wil } = journey;
  const clip = await journey.clipA();
  const { page, app, player } = await journey.device("Ines");
  await app.play(clip);
  await player.jump(50);
  await player.reaches(56, Date.now() + 20_000);
  const before = (await wil.leftOff(clip)).position;

  const reports: { who: string; viewing: number; position: number }[] = [];
  page.on("request", (r) => {
    if (r.method() === "PUT" && r.url().endsWith(`/api/clips/${clip}/position`)) reports.push({ who: actingAs(r), ...r.postDataJSON() });
  });
  const mark = await player.mark();
  await app.actAs("Wil");
  await expect(player.video, "the clip is still what the page shows").toBeVisible();
  const at = await player.startedAt(mark, Date.now() + 15_000).catch(async () => {
    await player.press("play"); // the browser may want a click of his
    return player.startedAt(mark, Date.now() + 15_000);
  });
  console.log(`  Ines stopped at about 56 s, Wil begins at ${at.toFixed(1)} s`);
  expect(Math.abs(at - (before ?? 0)), "Wil begins where he was, not where Ines was").toBeLessThan(1);
  await player.watch(7);

  const [hers, his] = ["ines", "wil"].map((who) => reports.filter((r) => r.who === who));
  expect(his.length, "Wil's position is reported").toBeGreaterThan(0);
  expect(his.every((r) => r.position < at + 10), "and it is his").toBe(true);
  expect(new Set(his.map((r) => r.viewing)).size, "in a viewing of his own").toBe(1);
  expect(hers.some((r) => r.viewing === his[0].viewing)).toBe(false);
  expect(Math.abs((await ines.leftOff(clip)).position! - 56.5), "Ines's is where she stopped").toBeLessThan(2);
});
