// A well-filled shelf in a minute or two: copies of the ready clips, so that the edge's cache (512 MB) is too small for all of them. Not a journey.
//
//   node load/full-shelf.mjs [MiB of published files there should be, default 1600]
//
// The files are copied inside storage and the rows in the database, so nothing is transcoded. The copies have no uploaded file and no run in
// Temporal: good for watching, not for anything else. `../run.sh reset` takes them away, with everything else.
import { randomUUID } from "node:crypto";
import { docker, sql } from "./app.mjs";

const wanted = Number(process.argv[2] ?? 1600);
const inStorage = (script, ...args) => docker("exec", "showcase-youtube-rustfs-1", "sh", "-c", script, "sh", ...args);
const signed = `curl -sS --fail --max-time 30 --aws-sigv4 aws:amz:us-east-1:s3 --user "$RUSTFS_ACCESS_KEY:$RUSTFS_SECRET_KEY"`;

function published(clip) {
  const xml = inStorage(`${signed} "http://localhost:9000/clips?list-type=2&prefix=media/$1/"`, clip);
  if (xml.includes("<IsTruncated>true")) throw new Error(`${clip} has more than 1,000 files`);
  return [...xml.matchAll(/<Contents>.*?<Key>media\/[^/]+\/([^<]+)<.*?<Size>(\d+)</gs)].map(([, file, bytes]) => ({ file, bytes: Number(bytes) }));
}

const clips = sql("SELECT id FROM clips WHERE status = 'ready' ORDER BY ready_at").map(([id]) => ({ id, files: published(id) }));
if (!clips.length) throw new Error("there must be a ready clip");
const mib = (clip) => clip.files.reduce((sum, f) => sum + f.bytes, 0) / 2 ** 20;
let there = clips.reduce((sum, clip) => sum + mib(clip), 0);
console.log(`${clips.length} clips, ${there.toFixed(0)} MiB published`);
let copies = 0;
for (let i = 0; there < wanted; i++) {
  const from = clips[i % clips.length], to = randomUUID();
  inStorage(`from=$1; to=$2; shift 2; printf '%s\\n' "$@" | xargs -P 8 -I{} ${signed.replace("curl -sS", "curl -sS -o /dev/null -X PUT")} -H "x-amz-copy-source: /clips/media/$from/{}" "http://localhost:9000/clips/media/$to/{}"`,
    from.id, to, ...from.files.map((f) => f.file));
  const copied = published(to);
  if (JSON.stringify(copied) !== JSON.stringify(from.files)) throw new Error(`${copied.length} of ${from.files.length} files were copied`);
  sql(`INSERT INTO clips (id, maker, title, summary, status, version, size_bytes, fingerprint, created_at, uploaded_at, ready_at, length_seconds, published, processing)
    SELECT '${to}', maker, left('Copy: ' || title, 100), summary, status, version, size_bytes, fingerprint, now(), now(), now(), length_seconds,
      replace(published::text, id::text, '${to}')::jsonb, replace(processing::text, id::text, '${to}')::jsonb FROM clips WHERE id = '${from.id}'`);
  there += mib(from);
  copies++;
}
console.log(`${copies} copies made: ${clips.length + copies} clips, ${there.toFixed(0)} MiB published`);
