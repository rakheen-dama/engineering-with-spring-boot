// Independent QA: the edge passes a file's query on to storage, but keeps the answer under the file's name alone. So whoever asks first, with a query, decides what everybody gets for a year.
// Posts photos of Ben's, asks once with a query, and looks at them as Ana in a Chrome. The last one is left alone, to compare. Not a journey. Leaves broken photos behind (their captions say so).
//   node exploratory/ind-edge-query.ts [rounds=3]
import { photo, video } from "../support/files.ts";
import { raw } from "../support/raw.ts";
import { within } from "../support/wait.ts";
import { check, main } from "./lib.ts";
import { chrome, context, sleep, tab } from "./ind-page.ts";

const rounds = Number(process.argv[2] ?? 3);
const QUERIES = ["response-content-encoding=gzip", "partNumber=1", "response-content-type=text/html", ""];
await main({ ana: ["ben"] }, async (scene) => chrome(async (browser) => {
  const { ben } = scene.people;
  const look = async (post: string) => {
    const w = await tab(await context(browser), "ana", `/posts/${post}`); // a new browser each time: nothing kept
    await sleep(2500);
    const seen = await w.page.getByTestId("picture").first().evaluate((i: HTMLImageElement) => ({ file: i.currentSrc.split("/").at(-1), shown: i.complete && i.naturalWidth > 0 })).catch(() => ({ file: "", shown: false }));
    return { w, seen };
  };
  for (let round = 1; round <= rounds; round++) for (const query of QUERIES) {
    const sent = await scene.sends("ben", await photo("ind-edge", { seed: 180 }), `edge, round ${round}, ${query || "left alone"}`);
    const post = await ben.json("GET", `/api/posts/${await scene.posted("ben", sent.draft, 40)}`);
    if (query) for (const p of post.pictures) await raw(`${p.webpUrl}?${query}`);
    const { w, seen } = await look(post.id);
    const plain = await raw(post.pictures[1].webpUrl);
    check(seen.shown, `round ${round}: after "${query || "nothing"}", Ana sees Ben's photo`, `${seen.file}; the plain address now answers ${plain.status}, ${plain.headers["content-type"]}, encoding ${plain.headers["content-encoding"] ?? "none"}, ${plain.headers["x-cache-status"]}; ${w.errors[0]?.slice(0, 120) ?? ""}`);
    if (round === 1) await w.shot(`edge-${query.split("=")[0] || "alone"}`);
    await w.page.context().close();
  }
  const sent = await scene.sends("ben", await video("ind-edge", 6, 181), "edge, a video with a broken playlist");
  const film = await ben.json("GET", `/api/posts/${await scene.posted("ben", sent.draft, 60)}`);
  await raw(`${film.video.playlistUrl}?response-content-encoding=gzip`);
  const { w } = await look(film.id);
  const plays = await within(12, "it plays", async () => (await w.by("video").first().getAttribute("data-playing")) === "true").then(() => true, () => false);
  check(plays, "a video whose playlist was asked for with a query still plays", (await w.reads()).slice(0, 160));
  await w.shot("edge-video");
}));
