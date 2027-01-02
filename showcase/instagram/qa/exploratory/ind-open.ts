// Independent QA: who has an upload that isn't finished, and how many posts each person has by the table and by the API. Not a journey.
//   node exploratory/ind-open.ts
import { Person } from "../support/api.ts";
import { all, postsBy, storedFeed } from "../support/rows.ts";
for (const d of await all("postservice", "Scan", { TableName: "drafts" })) if (!["posted", "refused", "discarded"].includes(d.draft_status?.S ?? "")) console.log(d.draft_id?.S, d.owner_id?.S ?? JSON.stringify(d).slice(0, 300), d.draft_status?.S, d.caption?.S?.slice(0, 80), d.changed_at?.S ?? d.changed_at?.N);
for (const who of ["ana", "ben", "cleo", "dan", "the-gallery"]) console.log(who, "table", (await postsBy(who)).length, "API", (await new Person(who).json("GET", `/api/people/${who}/posts?limit=1`)).total, "stored feed", (await storedFeed(who)).length);
