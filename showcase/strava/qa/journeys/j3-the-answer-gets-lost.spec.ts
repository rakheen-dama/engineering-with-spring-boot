import type { BrowserContext } from "@playwright/test";
import { Athlete, madeUp } from "../support/api";
import { place } from "../support/boards";
import { expect, test } from "../support/fixtures";
import { lost } from "../support/rider";
import { rowsOf } from "../support/stack";
import { by, named } from "../support/wait";

// ACCEPTANCE.md J3. The answer gets lost.

/**
 * The server handles the request, and then the connection breaks, for the first try of each request that saves. The service worker
 * leaves /api alone, so Playwright sees these requests (tried with a page of its own; checks/worker.spec.ts).
 */
async function loseFirstAnswers(context: BrowserContext) {
  const lostAnswers: { what: string; status: number }[] = [];
  const tried = new Map<string, number>();
  await context.route(/\/api\/athletes\/[^/]+\/activities\//, async (route) => {
    const request = route.request();
    if (request.method() !== "PUT") return route.continue();
    const what = `PUT ${new URL(request.url()).pathname.replace(/^.*\/activities\/[^/]+/, "…")}`;
    tried.set(what, (tried.get(what) ?? 0) + 1);
    if (tried.get(what)! > 1) return route.continue();
    const answer = await route.fetch();
    lostAnswers.push({ what, status: answer.status() });
    await route.abort("connectionreset");
  });
  return { lostAnswers, tried };
}

test("J3 the answer gets lost", async ({ journey }) => {
  const { ada, ben } = journey;
  const board = { type: "RIDE", region: "world", window: "all-time" } as const;

  await test.step("1. a ride of 10 s, and the first answer to every request that saves it is lost", async () => {
    await journey.booksAreRight();
    const [before, had] = [await place(ada, board), (await ada.feed("me")).map((a) => a.activityId)];
    const phone = await journey.device("ada");
    const id = await phone.start({ type: "RIDE" });
    await phone.rider.ride(10);
    const { lostAnswers, tried } = await loseFirstAnswers(phone.context);
    await phone.press("finish");
    const finished = phone.rider.presses.at(-1)!.from;
    const saved = await journey.saved(phone, id, finished + 15_000);
    expect(lostAnswers, "setup: the server had handled both requests, and the phone heard of neither").toEqual([{ what: "PUT …/points/0", status: 204 }, { what: "PUT …", status: 200 }]);
    expect([...tried.values()].every((n) => n >= 2), "each was tried again").toBe(true);

    expect(lost(await ada.route("ada", id), phone.rider.recorded)).toBeNull();
    expect(saved).toMatchObject({ version: 1, points: phone.rider.recorded.length });
    expect((await ada.feed("me")).map((a) => a.activityId).filter((a) => !had.includes(a)), "one activity").toEqual([id]);
    expect(await rowsOf("ada", id)).toEqual({ activities: 1, chunks: 0 });
    await by(Date.now() + 15_000, "the board has it", async () => (await place(ada, board)) > before);
    await named(Date.now() + 5000); // a second event would come late
    expect((await place(ada, board)) - before, "counted once").toBe(saved.distanceMeters);
  });

  const ride = madeUp({ count: 2500 });
  const [one, two, three] = [0, 1000, 2000].map((first) => ({ first, points: ride.points.slice(first, first + 1000) }));
  const mine = async () => (await ada.feed("me")).filter((a) => a.activityId === ride.id);

  await test.step("2. 2,500 points without the second chunk", async () => {
    for (const { first, points } of [one, three]) expect((await ada.putPoints(ride, first, points)).status).toBe(204);
    expect(await ada.complete(ride)).toMatchObject({ status: 409, body: { code: "points-missing", missingFrom: 1000 } });
    expect(await mine(), "nothing in Ada's feed").toEqual([]);
    expect((await ben.feed()).filter((a) => a.activityId === ride.id), "nor in Ben's").toEqual([]);
    expect((await ada.call("GET", Athlete.path("ada", ride.id))).status).toBe(404);
  });

  await test.step("3. the missing chunk, and complete twice", async () => {
    expect((await ada.putPoints(ride, two.first, two.points)).status).toBe(204);
    const answers = [await ada.complete(ride), await ada.complete(ride)];
    expect(answers.map((a) => a.status)).toEqual([200, 200]);
    for (const { body } of answers) expect(body).toMatchObject({ activityId: ride.id, state: "COMPLETE", points: 2500 });
    expect(answers[1].body.version, "the same version both times").toBe(answers[0].body.version);
    expect(await mine(), "one activity").toHaveLength(1);
    expect(await ada.route("ada", ride.id)).toEqual(ride.points);
  });
});
