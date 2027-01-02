// Independent QA: discard so many ms after finish, so that now one wins and now the other. Exactly one of them may. Not a journey.
//   node exploratory/ind-discard.ts
import { photo } from "../support/files.ts";
import { announce, sendParts } from "../support/posting.ts";
import { postsOfDraft } from "../support/rows.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { sleep } from "./ind-page.ts";
const file = await photo("ind-api", { seed: 171 });
await main({}, async (scene) => {
  const { ben } = scene.people;
  const wins = { finish: 0, discard: 0 };
  let wrong = 0;
  await Promise.all([0, 1, 2].map(async (lane) => {
    for (let i = lane; i < 42; i += 3) {
      const wait = (i % 14) * 2;
      const d = (await announce(ben, file, scene.caption(`discard ${wait} ms after finish ${i}`))).body.id;
      await sendParts(ben, d, file, [1]);
      const [fin, del] = await Promise.all([ben.call("POST", `/api/drafts/${d}/finish`), sleep(wait).then(() => ben.call("DELETE", `/api/drafts/${d}`))]);
      const won = fin.status === 202 ? "finish" : "discard"; wins[won]++;
      const end = await within(60, "it ends", async () => { const r = await ben.call("GET", `/api/drafts/${d}`); return r.status === 404 ? "404" : r.body.status === "posted" ? "posted" : null; }, 300);
      const n = (await postsOfDraft(d)).length;
      const right = won === "finish" ? del.status === 409 && end === "posted" && n === 1 : del.status === 204 && fin.status === 404 && end === "404" && n === 0;
      if (!right) wrong++, check(false, `after ${wait} ms`, `finish ${fin.status} ${fin.body?.code ?? ""}, discard ${del.status} ${del.body?.code ?? ""}, then ${end}, ${n} posts`);
    }
  }));
  check(!wrong, "exactly one won, each time", JSON.stringify(wins)); // how often which one is chance
});
