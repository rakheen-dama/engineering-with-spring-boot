import { createHash, createHmac } from "node:crypto";
import { DYNAMODB_URL } from "./env.ts";
import { raw } from "./raw.ts";

// Rows of DynamoDB, as contracts/dynamodb.md names them. Each service has its own key, and with it its own tables.

type Value = { S?: string; N?: string; BOOL?: boolean; NS?: string[] };
type Row = Record<string, Value>;
type Key = "postservice" | "followservice" | "feedservice";

const sha = (text: string) => createHash("sha256").update(text).digest("hex");
const mac = (key: string | Buffer, text: string) => createHmac("sha256", key).update(text).digest();

/** One call, signed as AWS wants it (Signature Version 4). */
async function dynamodb(key: Key, operation: string, body: object): Promise<any> {
  const text = JSON.stringify(body);
  const time = new Date().toISOString().replace(/[-:]|\.\d+/g, "");
  const [day, host, target] = [time.slice(0, 8), new URL(DYNAMODB_URL).host, `DynamoDB_20120810.${operation}`];
  const names = "content-type;host;x-amz-date;x-amz-target";
  const asked = ["POST", "/", "", "content-type:application/x-amz-json-1.0", `host:${host}`, `x-amz-date:${time}`, `x-amz-target:${target}`, "", names, sha(text)].join("\n");
  const scope = `${day}/eu-west-1/dynamodb/aws4_request`;
  const signing = ["eu-west-1", "dynamodb", "aws4_request"].reduce<Buffer>((k, part) => mac(k, part), mac("AWS4local", day));
  const signature = mac(signing, ["AWS4-HMAC-SHA256", time, scope, sha(asked)].join("\n")).toString("hex");
  const answer = await raw(DYNAMODB_URL, {
    method: "POST", body: text, seconds: 10,
    headers: { "Content-Type": "application/x-amz-json-1.0", "X-Amz-Date": time, "X-Amz-Target": target, Authorization: `AWS4-HMAC-SHA256 Credential=${key}/${scope}, SignedHeaders=${names}, Signature=${signature}` },
  });
  if (answer.status !== 200) throw new Error(`DynamoDB ${operation} ${(body as any).TableName}: ${answer.status} ${answer.body.toString().slice(0, 300)}`);
  return JSON.parse(answer.body.toString());
}
/** Every page of a query or a scan. A filter works on a page at a time, so an empty one isn't the end. */
export async function all(key: Key, operation: "Query" | "Scan", body: object): Promise<Row[]> {
  const rows: Row[] = [];
  for (let from: unknown; ; ) {
    const page = await dynamodb(key, operation, { ...body, ...(from ? { ExclusiveStartKey: from } : {}) });
    rows.push(...page.Items);
    if (!(from = page.LastEvaluatedKey)) return rows;
  }
}

// ── feed-service ──

export interface Entry {
  reader: string;
  post: string;
  author: string;
}
const entry = (r: Row): Entry => ({ reader: r.user_id.S!, post: r.post_id.S!, author: r.author_id.S! });
/** Who has a copy of this post. */
export const copiesOf = async (post: string) =>
  (await all("feedservice", "Scan", { TableName: "feed-entries", ConsistentRead: true, FilterExpression: "post_id = :p", ExpressionAttributeValues: { ":p": { S: post } } })).map(entry).sort((a, b) => (a.reader < b.reader ? -1 : 1));
/** What is stored in this person's feed, newest first. */
export const storedFeed = async (reader: string) =>
  (await all("feedservice", "Query", { TableName: "feed-entries", ConsistentRead: true, ScanIndexForward: false, KeyConditionExpression: "user_id = :u", ExpressionAttributeValues: { ":u": { S: reader } } })).map(entry);

// ── post-service ──

export interface PostRow {
  id: string;
  author: string;
  caption: string;
  draft: string;
}
const post = (r: Row): PostRow => ({ id: r.post_id.S!, author: r.author_id.S!, caption: r.caption?.S ?? "", draft: r.draft_id.S! });
/** Every post whose attribute has this value, newest first. Read from the table itself: an index may be behind. */
const postsWhere = async (attribute: "draft_id" | "caption" | "author_id", value: string) =>
  (await all("postservice", "Scan", { TableName: "posts", ConsistentRead: true, FilterExpression: "#a = :v", ExpressionAttributeNames: { "#a": attribute }, ExpressionAttributeValues: { ":v": { S: value } } })).map(post).sort(newestFirst);
export const newestFirst = (a: { id: string }, b: { id: string }) => (a.id > b.id ? -1 : a.id < b.id ? 1 : 0);
export const postsOfDraft = (draft: string) => postsWhere("draft_id", draft);
export const postsWithCaption = (caption: string) => postsWhere("caption", caption);
export const postsBy = (author: string) => postsWhere("author_id", author);
/** The drafts of this person that were announced with this caption, whatever became of them. */
export const draftsWithCaption = async (caption: string) =>
  (await all("postservice", "Scan", { TableName: "drafts", ConsistentRead: true, FilterExpression: "caption = :c", ExpressionAttributeValues: { ":c": { S: caption } } })).map((r) => ({ id: r.draft_id.S!, status: r.draft_status.S!, owner: r.owner_id.S! }));
