import { readFileSync } from "node:fs";
import { askedAgainAfterReset, Athlete, madeUp, type Ride } from "../support/api";
import { setClock } from "../support/clock";
import { expect, test } from "../support/fixtures";
import { columns, points as fromColumns } from "../support/geo";
import { written } from "../support/journal";
import { lost } from "../support/rider";
import { rowsOf } from "../support/stack";
import { by, named } from "../support/wait";

// ACCEPTANCE.md J8. Not yours, not possible.

const DAY = 86_400_000;
const withoutFacts = ({ facts, ...rest }: any) => rest;

/** contracts/README.md, "Error codes": the text of `invalid-request`. */
const NOT_RIGHT = "Something in the request is not right.";

test("J8 not yours, not possible", async ({ journey }) => {
  const { ada, ben } = journey;

  await test.step("1. Ben under Ada's path, with a forged header, and with her id", async () => {
    const hers = madeUp({ count: 30, end: Date.now() - 600_000 });
    await ada.save(hers);
    const [page, route] = [withoutFacts(await ada.activity("ada", hers.id)), await ada.route("ada", hers.id)];
    expect(route, "setup: as it was sent").toEqual(hers.points);
    const path = Athlete.path("ada", hers.id);
    const his = { ...madeUp({ count: 20, type: "RUN" }), id: hers.id };
    for (const answer of [await ben.putPoints(his, 0, his.points, "ada"), await ben.complete(his, "ada"), await ben.call("PATCH", path, { type: "RUN" }), await ben.call("DELETE", path)])
      expect(answer).toMatchObject({ status: 403, body: { code: "not-yours" } });
    expect(withoutFacts(await ada.activity("ada", hers.id)), "Ada's is unchanged").toEqual(page);
    expect(await ada.route("ada", hers.id)).toEqual(route);

    for (const of of ["me", "friends"]) {
      const [forged, own, adas] = [await ben.call("GET", `/api/feed?of=${of}`, undefined, { headers: { "X-Athlete-Id": "ada" } }), await ben.call("GET", `/api/feed?of=${of}`), await ada.call("GET", `/api/feed?of=${of}`)];
      expect(forged.status).toBe(200);
      const ids = (a: typeof own) => a.body.items.map((i: any) => `${i.athlete.athleteId}/${i.activityId}`);
      expect(ids(forged), `Ben's own feed (${of})`).toEqual(ids(own));
      expect(ids(own), "setup: which isn't Ada's").not.toEqual(ids(adas));
      expect(ids(own).length, "setup: nor empty").toBeGreaterThan(0);
    }

    await ben.save(his);
    const [a, b] = [await ada.activity("ada", hers.id), await ben.activity("ben", his.id)];
    expect([a.athlete.athleteId, a.type, a.points, b.athlete.athleteId, b.type, b.points], "two separate activities").toEqual(["ada", "RIDE", 30, "ben", "RUN", 20]);
    expect(await ada.route("ada", hers.id)).toEqual(route);
    expect(await ben.route("ben", his.id)).toEqual(his.points);
  });

  await test.step("2. what can't be, through the API", async () => {
    const tomorrow = madeUp({ count: 10, end: Date.now() + DAY });
    const base = () => madeUp({ count: 10 });
    const yearOne = base();
    yearOne.points = yearOne.points.map((p, i) => ({ ...p, at: Date.parse("0001-06-01T07:00:00Z") + i * 2000 }));
    expect(new Date(yearOne.points[0].at).getUTCFullYear(), "setup").toBe(1);
    const disorder = base();
    [disorder.points[4], disorder.points[5]] = [disorder.points[5], disorder.points[4]];
    const huge = base();
    const start = Date.parse(huge.states[0].at);
    const body = JSON.stringify(columns(Array.from({ length: 50_000 }, (_, i) => ({ lat: 54.601234, lon: -3.134567, at: start + i }))));
    expect(body.length, "setup: about 2 MB").toBeGreaterThan(1_700_000);

    const refused = { status: 400, body: { code: "invalid-request" } };
    expect(await ada.putPoints(tomorrow, 0, tomorrow.points)).toMatchObject(refused);
    expect(await ada.complete(tomorrow), "completing it as well").toMatchObject(refused);
    expect(await ada.putPoints(yearOne, 0, yearOne.points)).toMatchObject(refused);
    expect(await ada.putPoints(disorder, 0, disorder.points)).toMatchObject(refused);
    const tooMuch = `${body}${" ".repeat(Math.max(0, 2_000_000 - body.length))}`;
    const answer = await askedAgainAfterReset(() => ada.call("PUT", `${Athlete.path("ada", huge.id)}/points/0`, tooMuch));
    console.log(`  2 MB: ${answer.status}, after ${answer.resets} connections that were reset`);
    expect(answer).toMatchObject({ status: 413, body: { code: "body-too-large" } });
    for (const ride of [tomorrow, yearOne, disorder, huge] as Ride[]) expect(await rowsOf("ada", ride.id), "no row of it").toEqual({ activities: 0, chunks: 0 });
  });

  await test.step("3. the phone's clock is a day ahead", async () => {
    const phone = await journey.device("ada", { clock: true });
    const { app } = phone;
    await setClock(phone.page, DAY);
    const refusals: { status: number; body: any }[] = [];
    phone.page.on("response", (r) => {
      if (r.request().method() === "PUT" && r.status() >= 400) void r.json().then((body) => refusals.push({ status: r.status(), body }), () => {});
    });
    const id = await phone.start({ type: "RIDE" });
    await expect(app.by("refusal"), "nothing is refused yet").toHaveCount(0);
    await phone.rider.ride(10);
    await phone.press("finish");
    expect(parseInt(id.replace("-", "").slice(0, 12), 16), "setup: the phone believed that it was tomorrow").toBeGreaterThan(Date.now() + DAY / 2);
    await expect(app.onThisPhone(id)).toHaveAttribute("data-status", "refused", { timeout: 15_000 });

    const about = () => phone.asked.filter((a) => a.path.includes(id) && a.method !== "GET");
    const copy = async () => {
      const journal = await phone.journal();
      return { recording: journal.recordings.find((r) => r.activityId === id), ...written(journal, id) };
    };
    const kept = await copy();
    expect(kept.recording).toMatchObject({ status: "refused", refusal: { code: "invalid-request" } });
    const { status, body } = await by(Date.now() + 2000, "the server's answer", () => refusals[0]);
    expect({ status, code: body.code, detail: body.detail }, "what the server answered").toEqual({ status: 400, code: "invalid-request", detail: NOT_RIGHT });
    const reasons: string[] = (body.errors ?? []).map((e: any) => e.message);
    expect(reasons.length > 0 && reasons.every((r) => /\w/.test(r ?? "")), `it says what: ${JSON.stringify(body.errors)}`).toBe(true);
    const showsTheReason = async () => {
      for (const text of [NOT_RIGHT, ...reasons]) await expect(app.by("refusal"), "the server's reason").toContainText(text);
    };
    await showsTheReason();
    expect(lost(kept.points.map((p) => ({ ...p, at: p.at - DAY })), phone.rider.recorded), "the copy is whole").toBeNull();

    const sent = about().length;
    expect(sent, "setup: it had tried").toBeGreaterThan(0);
    await setClock(phone.page, 0);
    await named(Date.now() + 15_000);
    expect(about().slice(sent), "nothing more is sent for it").toEqual([]);
    expect(await copy(), "still in the journal").toEqual(kept);
    await phone.page.reload();
    await expect(app.onThisPhone(id)).toHaveAttribute("data-status", "refused");
    await showsTheReason();
    expect(await copy(), "also after a reload").toEqual(kept);

    const [download] = await Promise.all([phone.page.waitForEvent("download"), app.by("save-as-file").first().click()]);
    expect(download.suggestedFilename()).toBe(`fellmark-${id}.json`);
    const file = JSON.parse(readFileSync(await download.path(), "utf8"));
    expect(file).toMatchObject({ activityId: id, athleteId: "ada", type: "RIDE", states: kept.states });
    expect(fromColumns(file.points)).toEqual(kept.points);

    await phone.newRide();
    const next = await phone.start({ type: "RIDE" });
    await phone.rider.ride(10);
    await phone.press("finish");
    const finished = phone.rider.presses.at(-1)!.from;
    await by(finished + 10_000, "a new ride saves as usual", async () => (await ada.call("GET", Athlete.path("ada", next))).status === 200);
    expect(lost(await ada.route("ada", next), phone.rider.recorded)).toBeNull();
    expect(about().slice(sent), "and still nothing for the refused one").toEqual([]);
    expect(await copy()).toEqual(kept);
  });
});
