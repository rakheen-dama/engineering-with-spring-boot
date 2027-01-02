// Ten equal announcements in the same moment are one draft, and ten times finish is one post. Not a journey.
//   node exploratory/same-moment.ts [rounds=3]
import { createHash, randomUUID } from "node:crypto";
import { sameMoment } from "../support/api.ts";
import { photo } from "../support/files.ts";
import { sendParts } from "../support/posting.ts";
import { draftsWithCaption, postsWithCaption } from "../support/rows.ts";
import { check, main } from "./lib.ts";

const rounds = Number(process.argv[2] ?? 3);
const file = await photo("same-moment", { seed: 161 });
/** contracts/drafts.md, "The draft's id". */
function draftId(person: string, key: string): string {
  const bytes = createHash("sha256").update(`${person}\n${key}`).digest().subarray(0, 16);
  bytes[6] = 0x80 | (bytes[6] & 15);
  bytes[8] = 0x80 | (bytes[8] & 63);
  return bytes.toString("hex").replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, "$1-$2-$3-$4-$5");
}

await main({}, async (scene) => {
  const { ben } = scene.people;
  for (let round = 1; round <= rounds; round++) {
    const [key, caption] = [randomUUID(), scene.caption(`ten at once ${round}`)];
    const body = { kind: "photo", caption, sizeBytes: file.bytes, fingerprint: file.fingerprint };
    const answers = await sameMoment(Array.from({ length: 10 }, () => ({ as: "ben", method: "POST", path: "/api/drafts", body, headers: { "Idempotency-Key": key } })));
    const codes = answers.map((a) => a.status).sort().join(" ");
    check(codes === "200 200 200 200 200 200 200 200 200 201", `round ${round}: one 201 and nine 200`, codes);
    const ids = [...new Set(answers.map((a) => a.body?.id))];
    for (const id of ids) if (id) scene.remember(ben, id);
    check(ids.length === 1 && ids[0] === draftId("ben", key), "all with the id that comes from Ben and his key", ids.join(" "));
    const rows = await draftsWithCaption(caption);
    check(rows.length === 1, "one draft in the table", rows.length);
    if (rows.length !== 1) continue;
    await sendParts(ben, rows[0].id, file, [1]);
    const ends = await Promise.all(Array.from({ length: 10 }, () => ben.call("POST", `/api/drafts/${rows[0].id}/finish`)));
    check(ends.every((a) => a.status === 202), "finish, ten times at once: 202 each", ends.map((a) => a.status).join(" "));
    await scene.posted("ben", rows[0].id, 60);
    const posts = await postsWithCaption(caption);
    check(posts.length === 1, "and one post", posts.length);
  }
});
