// Independent QA: a post twice, or never. Double press, two tabs, answers that get lost, reload, switching person and discarding in the middle, on the real page. Not a journey.
//   node exploratory/ind-upload.ts [only these numbers …]
import { fortyMegabytes, photo } from "../support/files.ts";
import { draftNow } from "../support/posting.ts";
import { postsWithCaption, draftsWithCaption } from "../support/rows.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, holdParts, sleep, tab } from "./ind-page.ts";

const only = process.argv.slice(2);
const small = await photo("ind-upload", { seed: 172 });
const big = await fortyMegabytes("ind-forty", 173);

await main({ ana: ["ben"] }, async (scene) => chrome(async (browser) => {
  const { ben } = scene.people;
  const step = async (n: string, what: string, work: () => Promise<void>) => {
    if (only.length && !only.includes(n)) return;
    console.log(`── ${n} ${what}`);
    await work().catch((e) => void check(false, `${n}: ${what}`, e.message.split("\n").slice(0, 3).join(" | ")));
  };
  /** In the end there is so much of it, and it stays so. */
  const ends = async (caption: string, posts: number, drafts = posts) => {
    await within(90, `${posts} posts`, async () => (await postsWithCaption(caption)).length >= posts && (await draftsWithCaption(caption)).every((d: any) => true), 300).catch((e) => check(false, e.message));
    await sleep(6000);
    const [p, d] = [await postsWithCaption(caption), await draftsWithCaption(caption)];
    for (const x of d as any[]) scene.remember(ben, x.id);
    check(p.length === posts, `${posts} post(s) with this caption`, `${p.length} (drafts ${d.length})`);
    check(d.length === drafts, `${drafts} draft(s)`, d.length);
  };
  const c = await context(browser);

  await step("1", "Post pressed five times at once", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("pressed five times");
    await w.choose(small.path); await w.by("new-caption").fill(caption);
    await w.by("new-post").evaluate((b: HTMLElement) => { for (let i = 0; i < 5; i++) b.click(); });
    await w.page.keyboard.press("Enter").catch(() => {});
    await ends(caption, 1); await w.page.close();
  });
  await step("2", "the answer to the announcement gets lost, and Post is pressed again", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("announced into nothing"); let n = 0;
    await w.page.route("**/api/drafts", async (r) => { if (r.request().method() !== "POST" || ++n > 1) return r.continue(); await r.fetch(); await r.abort(); });
    await w.choose(small.path); await w.by("new-caption").fill(caption); await w.by("new-post").click();
    await w.by("post-failed").waitFor(); console.log(`      the page says: ${await w.by("post-failed").innerText()}`);
    await w.by("new-post").click(); await ends(caption, 1); await w.page.close();
  });
  await step("3", "the same, but the page is loaded again and the post made again", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("announced, then reloaded"); let n = 0;
    await w.page.route("**/api/drafts", async (r) => { if (r.request().method() !== "POST" || ++n > 1) return r.continue(); await r.fetch(); await r.abort(); });
    await w.choose(small.path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await w.by("post-failed").waitFor();
    await w.open("/drafts"); await sleep(1500); console.log(`      My drafts: ${(await w.reads()).slice(0, 300)}`);
    await w.open("/new"); console.log(`      the caption after the reload: "${await w.by("new-caption").inputValue()}"`);
    await w.page.close();
  });
  for (const time of [1, 2, 3]) await step("4", `the answer to finish gets lost, ${time}`, async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption(`finish into nothing ${time}`); let n = 0;
    await w.page.route("**/finish", async (r) => { if (++n > 1) return r.continue(); await r.fetch(); await r.abort(); });
    await w.choose(small.path); await w.by("new-caption").fill(caption); await w.by("new-post").click();
    const id = await within(10, "a draft", async () => ((await draftsWithCaption(caption)) as any[])[0]?.id as string);
    await within(30, "the page says Posted", async () => (await w.status(id)) === "posted", 50); await sleep(300); // until run 2 it also said that nobody answered, until Try again was pressed
    const says = (await w.draft(id).innerText()).replace(/\s+/g, " "); check((await w.seen("upload-stopped").count()) + (await w.seen("still-asking").count()) === 0 && !/answer/.test(says), "Posted, and nothing else", `asked ${n} times: ${says}`);
    await ends(caption, 1); await w.page.close();
  });
  await step("5", "no network between the last part and finish, back after 20 s", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("offline before finish"); let cut = false;
    await w.page.route("**/finish", async (r) => { if (!cut) { cut = true; await c.setOffline(true); } await r.continue().catch(() => {}); });
    await w.choose(small.path); await w.by("new-caption").fill(caption); await w.by("new-post").click();
    await within(20, "cut", () => cut); await sleep(20_000); console.log(`      without a network: ${(await w.reads()).slice(0, 260)}`); await w.shot("5-offline");
    await c.setOffline(false); const at = Date.now();
    await within(40, "it goes on by itself", async () => (await postsWithCaption(caption)).length === 1, 300).then(() => check(true, `it goes on by itself ${((Date.now() - at) / 1000).toFixed(1)} s after the network is back`), (e) => check(false, e.message));
    if (await w.by("try-again").count()) await w.by("try-again").click(); await ends(caption, 1); await w.page.close();
  });
  await step("6", "no network in the middle of 8 parts, for 25 s", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("offline in the middle"); const h = await holdParts(w, 3);
    await w.choose(big.path); await w.by("new-caption").fill(caption); await w.by("new-post").click();
    await within(30, "parts are held", () => h.held.length >= 2); await c.setOffline(true); h.go(); await sleep(25_000); console.log(`      without a network: ${(await w.reads()).slice(0, 260)}`); await w.shot("6-offline");
    await c.setOffline(false); await within(40, "it goes on by itself", async () => (await w.by("upload-stopped").count()) === 0, 300).then(() => check(true, "it goes on by itself"), (e) => check(false, e.message));
    if (await w.by("try-again").count()) await w.by("try-again").click(); await ends(caption, 1); await w.page.close();
  });
  await step("7", "reload in the middle, then the same file in two tabs at the same moment", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("two tabs go on"); await holdParts(w, 3);
    await w.choose(big.path); await w.by("new-caption").fill(caption); await w.by("new-post").click();
    await within(30, "three parts are there", async () => (await w.page.locator('[data-testid^="part-"][data-state="sent"]').count()) >= 3);
    const id = (await draftsWithCaption(caption) as any[])[0].id; await w.page.unrouteAll({ behavior: "ignoreErrors" }); await w.page.reload(); console.log(`      asked before leaving: ${w.dialogs.join() || "no"}`);
    const x = await tab(c, "ben", "/drafts"); await Promise.all([w, x].map((t) => t.draft(id).waitFor()));
    await sleep(2500); console.log(`      the page says: ${(await w.draft(id).innerText()).replace(/\s+/g, " ")}`);
    await Promise.all([w, x].map((t) => t.goOnWith(id, big)));
    await ends(caption, 1); for (const [n, t] of [["one", w], ["two", x]] as const) { console.log(`      tab ${n} at the end: ${await t.status(id)}: ${(await t.reads()).slice(0, 220)}`); await t.page.close(); }
  });
  await step("8", "another file, and one that differs by a byte at its end", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("another file"); await holdParts(w, 2);
    await w.choose(big.path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await within(30, "two parts", async () => (await w.page.locator('[data-testid^="part-"][data-state="sent"]').count()) >= 2);
    const id = (await draftsWithCaption(caption) as any[])[0].id; scene.remember(ben, id); await w.page.unrouteAll({ behavior: "ignoreErrors" }); await w.page.reload(); await w.draft(id).waitFor();
    await w.goOnWith(id, small); await w.by("not-the-same-file").waitFor(); check(true, "another file is refused");
    await w.by("discard").first().click(); await sleep(700); await w.by("discard").first().click(); await within(5, "gone", async () => (await w.draft(id).count()) === 0); check(true, "discarded"); await w.page.close();
  });
  await step("9", "somebody else is chosen in the middle of an upload", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("switched away"); const h = await holdParts(w, 2);
    await w.choose(big.path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await within(30, "two parts", async () => (await w.page.locator('[data-testid^="part-"][data-state="sent"]').count()) >= 2);
    await w.by("switcher").selectOption("dan"); await w.by("switch-sure").waitFor(); await w.shot("9-sure"); await w.by("switch-go").click(); await sleep(500); h.go(); await sleep(3000);
    const id = (await draftsWithCaption(caption) as any[])[0].id; check((await w.draft(id).count()) === 0, "Dan doesn't see Ben's draft", await w.reads()); await w.go("/new"); check((await w.by("new-caption").inputValue()) === "", "nor his caption");
    check((await draftNow(ben, id)).status === "uploading", "Ben's upload has stopped, and is there"); await w.actAs("ben"); await w.go("/drafts"); await w.draft(id).waitFor(); await w.goOnWith(id, big); await ends(caption, 1); await w.page.close();
  });
  await step("10", "discarded in another tab while this one uploads", async () => {
    const w = await tab(c, "ben", "/new"); const caption = scene.caption("discarded elsewhere"); const h = await holdParts(w, 2);
    await w.choose(big.path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await within(30, "two parts", async () => (await w.page.locator('[data-testid^="part-"][data-state="sent"]').count()) >= 2);
    const id = (await draftsWithCaption(caption) as any[])[0].id; await ben.json("DELETE", `/api/drafts/${id}`); h.go(); await sleep(5000); console.log(`      the uploading tab says: ${(await w.reads()).slice(0, 250)}`); await w.shot("10-discarded-elsewhere"); await ends(caption, 0, 1); await w.page.close();
  });
  await step("11", "back in the middle of announcing, and a caption that isn't posted yet", async () => {
    const w = await tab(c, "ben", "/people"); const caption = scene.caption("back while announcing"); await w.go("/new");
    await w.page.route("**/api/drafts", async (r) => { if (r.request().method() === "POST") await sleep(1500); await r.continue().catch(() => {}); });
    await w.choose(small.path); await w.by("new-caption").fill(caption); await w.by("new-post").click(); await w.page.goBack(); await sleep(3000); console.log(`      now at ${new URL(w.page.url()).pathname}`); await w.page.goForward(); await sleep(300);
    console.log(`      the form again: "${await w.by("new-caption").inputValue()}"`); await ends(caption, 1); await w.page.close();
  });
  await c.close();
}));
