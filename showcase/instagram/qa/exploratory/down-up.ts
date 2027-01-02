// `run.sh down` and `run.sh up` in the middle of a video: it goes on where it was, and nothing from before is lost. Not a journey.
//   node exploratory/down-up.ts
import { everyServiceIsReady } from "../support/api.ts";
import { photo, video } from "../support/files.ts";
import { draftNow, wholeFeed } from "../support/posting.ts";
import { within } from "../support/wait.ts";
import { attempt, check, main, runSh, since } from "./lib.ts";
import { SERVICES } from "../support/infra.ts";

await main({ ana: ["ben"] }, async (scene) => {
  const { ana, ben } = scene.people;
  const [before] = await scene.has("ben", await photo("down-up", { seed: 111 }), ["before"]);
  await within(20, "Ana has it", async () => (await wholeFeed(ana)).some((p) => p.id === before));
  const { draft } = await scene.sends("ben", await video("down-up", 60, 112), "a film with a night in it");
  const pieces = await within(120, "5 pieces are done", async () => {
    const now = (await ben.call("GET", `/api/drafts/${draft}/steps`)).body?.pieces;
    return now?.done >= 5 && now;
  }, 200);
  check(pieces.done < pieces.total, "setup: pieces are still being made when it goes down", `${pieces.done} of ${pieces.total}`);
  const down = Date.now();
  try {
    await runSh("down");
  } finally {
    await runSh("up", "--no-build"); // whatever happened: nobody is left without the app
  }
  await within(60, "every service is ready", everyServiceIsReady);
  console.log(`      down and up took ${since(down)}`);
  check(["processing", "posted"].includes((await draftNow(ben, draft)).status), "the draft is still there", (await draftNow(ben, draft)).status);
  const up = Date.now();
  await attempt("the video is posted within 3 minutes", () => scene.posted("ben", draft, 180));
  console.log(`      ${since(up)} after everything was ready`);
  await scene.reaches(draft, ["ana"], 30, "the video");
  check((await wholeFeed(ana)).some((p) => p.id === before), "the post from before is still in Ana's feed");
}, SERVICES);
