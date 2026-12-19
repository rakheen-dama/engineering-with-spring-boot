import { expect, test } from "@playwright/test";
import { announcedAgain } from "../support/api";
import { Benchreel, fallsAndRises } from "../support/screen";
import { countOf401 } from "../support/stack";
import { isMedia, pieceOf } from "../support/traffic";
import { by } from "../support/wait";
import { Player, writeDown } from "../support/watching";

// How the support code reads what it is given: names, texts, test ids, the player's events. No app, no containers.

test("pieces are pieces of the picture; what is played is also the sound", () => {
  expect(pieceOf("720p/00007.m4s")).toEqual({ quality: "720p", index: 7 });
  for (const file of ["sound/00000.m4s", "720p/init.mp4", "720p/index.m3u8", "master.m3u8", "still.jpg"]) expect(pieceOf(file), file).toBeNull();
  expect(["720p/00007.m4s", "sound/00000.m4s", "720p/init.mp4", "master.m3u8"].map(isMedia)).toEqual([true, true, false, false]);
});

test("the trail falls and rises, or doesn't", () => {
  expect(fallsAndRises(["240p", "720p", "480p", "240p", "480p", "720p"])).toBe(true);
  expect(fallsAndRises(["720p", "240p", "480p"])).toBe(true);
  for (const trail of [["720p"], ["720p", "240p"], ["240p", "720p"], ["720p", "480p", "720p"], ["480p", "240p", "480p"]]) expect(fallsAndRises(trail), trail.join()).toBe(false);
});

test("the facts' numbers", () => {
  const fact = (text: string) => [{ key: "announced-again", text }];
  expect([announcedAgain([]), announcedAgain(fact("announced again 2 times: already under way, ignored")), announcedAgain(fact("announced again once: ignored"))]).toEqual([0, 2, 1]);
  expect(() => announcedAgain(fact("announced again: already processed, ignored"))).toThrow("no number");
});

test("only the 401s are counted, all of them", () => {
  expect(countOf401([
    "# TYPE http_server_requests_seconds summary",
    'http_server_requests_seconds_count{method="GET",outcome="CLIENT_ERROR",status="401",uri="UNKNOWN"} 3.0',
    'http_server_requests_seconds_count{method="POST",status="401",uri="/internal/clips/{id}/start"} 2',
    'http_server_requests_seconds_count{method="GET",status="200",uri="/api/shelf"} 4010',
    'http_server_requests_seconds_sum{method="GET",status="401",uri="UNKNOWN"} 0.4',
  ].join("\n"))).toBe(5);
});

test("waiting ends at its deadline and says what it waited for", async () => {
  const began = Date.now();
  await expect(by(began + 300, "the moon is full", () => { throw new Error("cloudy"); }, 50)).rejects.toThrow(/the moon is full \(last error: cloudy\)/);
  expect(Date.now() - began).toBeLessThan(1000);
  expect(await by(Date.now() + 500, "at once", () => "yes")).toBe("yes");
  await expect(by(Date.now() - 1, "the bus is there", () => true)).rejects.toThrow(/the bus is there \(last error: .*after the deadline/);
  const slow = async () => new Promise<boolean>((r) => setTimeout(() => r(true), 300));
  await expect(by(Date.now() + 100, "a slow yes", slow), "asked in time, answered too late").rejects.toThrow(/after the deadline/);
});

const ID = "6f1c9d3e-2b4a-4c8d-9e0f-1a2b3c4d5e6f";
test("the page object: switcher, offers, trail, map, statuses", async ({ page }) => {
  await page.setContent(`
    <nav><a href="#">Shelf</a><a href="#">Upload</a><a href="#">My bench</a>
      <button data-testid="switcher" onclick="document.getElementById('list').hidden = false">Choose who you are</button>
      <div id="list" hidden>${["Mara", "Tomas", "Ines", "Wil"].map((n) => `<div role="menuitem" tabindex="0" onclick="document.querySelector('[data-testid=switcher]').textContent = '${n}'; this.parentElement.hidden = true">${n} <small>maker</small></div>`).join("")}</div></nav>
    <section data-testid="shelf"><a data-testid="pick-up-${ID}">1:30 Bending a fork<br>Pick up at 0:48</a></section>
    <a data-testid="clip-${ID}">Bending a fork <b data-testid="clip-status" data-status="unfinished">unfinished</b></a>
    <div data-testid="quality-trail"><i data-quality="720p" data-from="0" data-to="12"></i><i data-quality="240p" data-from="12" data-to="20.5"></i></div>
    ${["720p", "480p"].map((q) => [0, 1].map((n) => `<i data-testid="piece-${q}-${n}" data-state="${n ? "running" : "done"}" data-tries="${n + 1}"></i>`).join("")).join("")}`);
  const app = new Benchreel(page);
  await app.actAs("Tomas");
  await app.actAs("Ines");
  await app.go("shelf");
  expect(await app.offered(ID), "the minute after 'at', not the clip's length").toBe(48);
  expect(await app.offered("00000000-0000-0000-0000-000000000000")).toBeNull();
  await expect(app.statusOnBench(ID)).toHaveAttribute("data-status", "unfinished");
  expect(await app.trail()).toEqual([{ quality: "720p", from: 0, to: 12 }, { quality: "240p", from: 12, to: 20.5 }]);
  expect(await app.map()).toEqual([
    { quality: "720p", n: 0, state: "done", tries: 1 }, { quality: "720p", n: 1, state: "running", tries: 2 },
    { quality: "480p", n: 0, state: "done", tries: 1 }, { quality: "480p", n: 1, state: "running", tries: 2 },
  ]);
});

test("stalls: every `waiting` after the first picture, and none before it", async ({ page }) => {
  await page.addInitScript(writeDown);
  await page.goto(`data:text/html,<video data-testid="player"></video>`); // not setContent: it takes the document's listeners away
  const player = new Player(page, page.getByTestId("player"));
  const happens = (...types: string[]) => player.video.evaluate((v, all) => all.forEach((t) => v.dispatchEvent(new Event(t))), types);
  await happens("play", "waiting");
  expect(await player.stalls()).toHaveLength(0);
  await happens("loadeddata", "playing", "waiting", "playing");
  expect(await player.stalls()).toHaveLength(1);
  const mark = await player.mark();
  await player.expectNoStalls("since the mark", mark);
  await happens("waiting");
  expect(await player.stalls(mark)).toHaveLength(1);
  await expect(player.expectNoStalls("since the mark", mark)).rejects.toThrow();
});
