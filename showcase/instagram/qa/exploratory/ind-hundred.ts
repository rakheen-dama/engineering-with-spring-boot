// Independent QA, run 2: unfinished uploads behind more than 100 later posts. Nine is the most there can be: with ten nobody can post any more. Then a tenth. Not a journey.
//   node exploratory/ind-hundred.ts
import { photo } from "../support/files.ts";
import { announce } from "../support/posting.ts";
import { draftsWithCaption } from "../support/rows.ts";
import { check, main } from "./lib.ts";
import { chrome, context, sleep, tab } from "./ind-page.ts";
const tiny = await photo("ind-hundred", { seed: 210, width: 200, height: 150 });
await main({}, async (scene) => {
  const { cleo } = scene.people; const ids: string[] = []; for (let i = 0; i < 9; i++) ids.push((await announce(cleo, tiny, scene.caption(`open ${i}`))).body.id); ids.forEach((id) => scene.remember(cleo, id));
  for (let i = 0; i < 108; i++) await scene.sends("cleo", tiny, `later ${i}`);
  const tenth = (await announce(cleo, tiny, scene.caption("open 9"))).body.id; ids.push(tenth); scene.remember(cleo, tenth); const no = await announce(cleo, tiny, scene.caption("open 10")); check(no.status === 409 && no.body.code === "too-many-drafts", "an eleventh is refused", no.status);
  const a = await cleo.call("GET", "/api/drafts"); const listed = a.body.items.map((d: any) => d.id); check(ids.every((id) => listed.includes(id)), "all ten are listed", `${ids.filter((id) => listed.includes(id)).length} of 10, in a list of ${listed.length}, twice: ${listed.length - new Set(listed).size}; trace ${a.trace}`);
  const order = a.body.items.map((d: any) => d.createdAt); check(JSON.stringify(order) === JSON.stringify([...order].sort().reverse()), "newest first");
  await chrome(async (browser) => { const w = await tab(await context(browser), "cleo", "/drafts"); await sleep(2500); for (const id of ids) { const row = w.draft(id); await row.getByTestId("discard").click(); await sleep(700); await row.getByTestId("discard").click(); await row.waitFor({ state: "detached", timeout: 5000 }).then(() => {}, () => check(false, `discard ${id}`)); } check((await w.page.locator('[data-status="uploading"]').count()) === 0, "each could be discarded on the page"); await w.page.reload(); await sleep(2500); check((await w.page.locator('[data-status="uploading"]').count()) === 0, "and is gone after a reload"); });
  const ok = await announce(cleo, tiny, scene.caption("afterwards")); check(ok.status === 201, "and Cleo can post again", ok.status); scene.remember(cleo, ok.body.id); void draftsWithCaption;
});
