// Every ready clip fetched whole through the edge, one file after another, until its cache (512 MB) has been filled more than once. The edge's
// memory and the kernel's count of what it killed are written down every second, and whether the container is still the same one.
//
//   node exploratory/edge-full.mjs [rounds, default 1] [files at once, default 1]
import { docker, dockerLater, inStorage, must, say, sleep, sql } from "./mischief-tools.mjs";

const [rounds, atOnce] = [Number(process.argv[2] ?? 1), Number(process.argv[3] ?? 1)];
const state = () => docker("inspect", "-f", "{{.RestartCount}} {{.State.StartedAt}} oom={{.State.OOMKilled}}", "showcase-youtube-edge-1");
const before = state();
say(`the edge: restarts, started ${before}`);
const limit = Number(docker("inspect", "-f", "{{.HostConfig.Memory}}", "showcase-youtube-edge-1")) / 2 ** 20;
let going = true, bytes = 0, files = 0, failed = 0;
const looks = (async () => {
  while (going) {
    const seen = await dockerLater("exec", "showcase-youtube-edge-1", "sh", "-c", "cat /sys/fs/cgroup/memory.current; grep -E '^(anon|file|slab|shmem) ' /sys/fs/cgroup/memory.stat | tr '\\n' ' '; echo; grep -E '^(max|oom|oom_kill) ' /sys/fs/cgroup/memory.events | tr '\\n' ' '; echo; du -sm /var/cache/nginx/media | cut -f1").catch((e) => `gone: ${e.message.slice(0, 80)}`);
    const [current, stat, events, cache] = seen.split("\n");
    if (cache === undefined) say(`     ${seen}`);
    else say(`     ${(bytes / 2 ** 20).toFixed(0)} MiB fetched, cache ${cache} MiB; memory ${(current / 2 ** 20).toFixed(1)} of ${limit} MiB: ${stat.replace(/(\d+)/g, (n) => (n / 2 ** 20).toFixed(1))}; ${events}`);
    await sleep(2000);
  }
})();
for (let round = 0; round < rounds; round++)
  for (const [id] of sql("SELECT id FROM clips WHERE status = 'ready' ORDER BY created_at")) {
    const base = (await must("ines", "GET", `/api/clips/${id}/watch`)).playlistUrl.replace(/[^/]*$/, "");
    const all = inStorage(`media/${id}/`).map((f) => f.key.split("/").slice(2).join("/"));
    await Promise.all(Array.from({ length: atOnce }, async () => {
      for (let f = all.pop(); f; f = all.pop()) {
        const r = await fetch(base + f, { signal: AbortSignal.timeout(30_000) }).catch((e) => ({ status: e.cause?.code ?? e.name, arrayBuffer: async () => new ArrayBuffer(0) }));
        const got = await r.arrayBuffer().catch(() => new ArrayBuffer(0));
        bytes += got.byteLength;
        files++;
        if (r.status !== 200 && failed++ < 5) say(`WRONG ${f}: ${r.status}`);
      }
    }));
  }
going = false;
await looks;
const after = state();
say(`${files} files, ${(bytes / 2 ** 20).toFixed(0)} MiB, ${failed} failed; the edge: ${after}${after === before ? "" : "  WRONG: it died"}`);
process.exit(after === before && !failed ? 0 : 1);
