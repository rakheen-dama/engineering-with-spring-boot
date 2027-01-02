import { exec } from "./infra.ts";

// What storage has, asked from inside its own container with its administrator's key: it publishes no port.

const uuid = (id: string) => {
  if (!/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(id)) throw new Error("not an id");
  return id;
};
const tag = (xml: string, name: string) => new RegExp(`<${name}>([^<]*)</${name}>`).exec(xml)?.[1] ?? "";

/** The names of every file below a prefix of the bucket. */
export async function files(prefix: string): Promise<string[]> {
  const ask = `curl -sS --fail-with-body --max-time 10 --aws-sigv4 aws:amz:us-east-1:s3 --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY" "http://localhost:9000/halfstop?list-type=2&prefix=$1"`;
  const xml = await exec("rustfs", ["sh", "-c", ask, "sh", prefix]);
  if (!xml.includes("<ListBucketResult")) throw new Error(`storage didn't list ${prefix}`);
  if (tag(xml, "IsTruncated") === "true") throw new Error(`more than one page below ${prefix}`);
  return [...xml.matchAll(/<Contents>(.*?)<\/Contents>/gs)].map(([, c]) => tag(c, "Key")).sort();
}
export const published = (draft: string) => files(`media/${uuid(draft)}/`);
/** Pieces of a video's picture that are made, in whichever of the two folders they are kept until it is published. */
export async function piecesMade(draft: string): Promise<number> {
  const all = await Promise.all([published(draft), files(`work/${uuid(draft)}/`)]);
  return Math.max(...all.map((names) => names.filter((name) => /\/\d{3}p\/\d{5}\.m4s$/.test(name)).length));
}
