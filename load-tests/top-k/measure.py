"""Drives measure.sh's sweeps against the compose system and prints Markdown tables (see measure.sh)."""
import json
import os
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
DESIGN = os.path.join(HERE, "../../system-designs/top-k")
COMPOSE = ["docker", "compose", "-f", os.path.join(DESIGN, "compose.yaml"), "--profile", "app"]
GATEWAY = "http://localhost:8900"
SHARDS = [f"counter_{i}" for i in range(4)]
BATCH = 100

# Rows Postgres reports inserted or updated in the counting tables (as system-tests' PgStats reads them).
ROWS_WRITTEN = """
SELECT coalesce(sum(n_tup_ins + n_tup_upd), 0) FROM pg_stat_user_tables s
WHERE s.relname IN ('views_by_hour', 'views_by_minute', 'views_by_day', 'views_by_month', 'views_total',
                    'views_last_hour')
   OR (s.schemaname, s.relname) IN (SELECT chunk_schema, chunk_name FROM timescaledb_information.chunks
                                    WHERE hypertable_name IN ('views_by_hour', 'views_by_minute'))"""


def sh(args, env=None, check=True, inherit_options=True, stdin=None):
    """Runs a command. inherit_options=False drops COUNTER_*/TOPK_* from this shell, so compose's defaults apply."""
    base = os.environ if inherit_options else {
        k: v for k, v in os.environ.items() if not k.startswith(("COUNTER_", "TOPK_"))}
    return subprocess.run(args, env={**base, **(env or {})}, check=check, capture_output=True, text=True,
                          input=stdin).stdout


def psql(sql, db="postgres"):
    return sh(COMPOSE + ["exec", "-T", "postgres", "psql", "-U", "postgres", "-d", db, "-At", "-c", sql]).strip()


def redis(*args, user="counter"):
    """redis-cli as one of the services' ACL users (each may touch its own keys only)."""
    return sh(COMPOSE + ["exec", "-T", "redis", "redis-cli", "--user", user, "--pass", user,
                         "--no-auth-warning", *args]).strip()


def recreate(service, env):
    """Recreates one service with compose.yaml's defaults plus `env`: options exported in this shell don't leak in."""
    sh(COMPOSE + ["up", "-d", "--no-deps", "--force-recreate", service], env=env, inherit_options=False)


def restore_defaults():
    try:
        sh(COMPOSE + ["up", "-d", "--no-deps", "--force-recreate", "counter-service", "topk-service"],
           inherit_options=False)
    except subprocess.CalledProcessError as e:   # don't hide the sweep's own error behind this one
        print(f"could not restore the defaults: {e}", file=sys.stderr)


def wait_ready(window="all-time"):
    for _ in range(180):
        try:
            with urllib.request.urlopen(f"{GATEWAY}/v1/views/top-k?window={window}&k=1", timeout=2) as r:
                if r.status == 200:
                    return
        except Exception:
            pass
        time.sleep(1)
    raise SystemExit("top-k not answering through the gateway")


def k6(script, summary, **env):
    args = ["k6", "run", "-q", "-e", f"SUMMARY={summary}"]
    for k, v in env.items():
        args += ["-e", f"{k}={v}"]
    sh(args + [os.path.join(HERE, script)], check=False)
    return json.load(open(summary))["metrics"]


def shard_sum(sql):
    return sum(int(psql(sql, db) or 0) for db in SHARDS)


def rows_written():
    return shard_sum(ROWS_WRITTEN)


def transactions():
    """Transactions committed on the shards. Idle backends publish their counts within about 10 s (PostgreSQL 15+),
    so this waits 11 s first: every earlier transaction is counted."""
    time.sleep(11)
    return int(psql("SELECT sum(xact_commit) FROM pg_stat_database WHERE datname LIKE 'counter\\_%'"))


def wal():
    return int(psql("SELECT pg_current_wal_lsn() - '0/0'::pg_lsn"))


class LagUnknown(RuntimeError):
    """The group has no position on some partition yet (a counter-service just started)."""


def lag():
    """counter-service's lag on `views`, summed over the partitions. Fails, rather than answering 0, if the group
    can't be described or a partition has no committed position yet."""
    out = sh(COMPOSE + ["exec", "-T", "kafka", "/opt/kafka/bin/kafka-consumer-groups.sh", "--bootstrap-server",
                        "localhost:9092", "--describe", "--group", "counter-service"])
    partitions, total = 0, 0
    for line in out.splitlines():
        cols = line.split()
        if len(cols) > 5 and cols[1] == "views":
            if not cols[5].isdigit():
                raise LagUnknown(f"no lag for partition {cols[2]} yet: {line}")
            partitions += 1
            total += int(cols[5])
    if partitions == 0:
        raise LagUnknown(f"counter-service's group has no positions on views:\n{out}")
    return total


def drain(limit_s=600):
    """Waits until counter-service has caught up; returns how long that took. A run that doesn't catch up within the
    limit is not a measurement: it stops the sweep."""
    start = last = time.time()
    while True:
        try:
            behind = lag()
        except LagUnknown as e:
            behind = str(e)
        now = time.time()
        # Polls are ~2 s apart. A much longer gap means this machine (and Docker's VM) was paused, e.g. asleep: the
        # wall clock ran on while counter-service didn't, so the sample is not a throughput measurement.
        if now - last > 30:
            raise RuntimeError(f"the host paused for {now - last:.0f} s during the drain (asleep?); rerun")
        last = now
        if behind == 0:
            return now - start
        if now - start > limit_s:
            raise RuntimeError(f"counter-service did not catch up within {limit_s} s ({behind})")
        time.sleep(2)


# ── 1. writes ────────────────────────────────────────────────────────────────

def writes(run):
    print("\n### Writes (k6 players, batches of 100 views, 20 s per run, 10,000 videos; counter-service on 1 CPU)\n")
    print("| ingest | Zipf s | views/s offered | views taken | rows written / view | WAL bytes / view "
          "| lag at the end | drained in |")
    print("|---|---:|---:|---:|---:|---:|---:|---:|")
    costs = {}                                                       # (ingest, skew, rate) -> (rows, WAL) per view
    try:
        for ingest in ["per-view", "batched"]:
            recreate("counter-service", {"COUNTER_INGEST": ingest})
            wait_ready()
            for skew in [0.8, 1.2]:
                for rate in [1000, 4000, 16000]:
                    drain()
                    time.sleep(11)                                   # stats of earlier work published
                    rows0, wal0 = rows_written(), wal()
                    summary = os.path.join(run, f"writes-{ingest}-{skew}-{rate}.json")
                    m = k6("views.js", summary, RATE=rate // BATCH, BATCH=BATCH, SKEW=skew, DURATION="20s")
                    taken = int(m["checks"]["values"]["passes"]) * BATCH
                    try:
                        behind = f"{lag():,}"
                    except LagUnknown:
                        behind = "unknown"
                    drained = drain()
                    if taken == 0:   # a cost per view needs views: every request failed, so there is no sample
                        raise RuntimeError(f"no views accepted ({ingest}, Zipf s = {skew}, {rate:,} views/s); "
                                           f"see {summary}")
                    time.sleep(11)
                    rows, wal_bytes = rows_written() - rows0, wal() - wal0
                    costs[(ingest, skew, rate)] = (rows / taken, wal_bytes / taken)
                    print(f"| {ingest} | {skew} | {rate:,} | {taken:,} | {rows / taken:.3f} "
                          f"| {wal_bytes / taken:,.0f} | {behind} | {drained:.0f} s |", flush=True)
        print("\nPer-view over batched, for the same skew and rate:\n")
        print("| Zipf s | views/s offered | rows written / view | WAL bytes / view |")
        print("|---:|---:|---:|---:|")
        for (ingest, skew, rate), (rows, wal_bytes) in costs.items():
            batched = costs.get(("batched", skew, rate))
            if ingest == "per-view" and batched and batched[0] > 0 and batched[1] > 0:
                print(f"| {skew} | {rate:,} | {rows / batched[0]:.1f}× | {wal_bytes / batched[1]:.1f}× |")
    finally:
        restore_defaults()


# ── 2. reads ─────────────────────────────────────────────────────────────────

def reads(run):
    print("\n### Reads (k6, all-time top 10; each run from a new topk-service: a 5 s warm-up, then 20 s measured)\n")
    print("| reads | VUs | warm-up errors | warm-up p99 ms | req/s | p50 ms | p99 ms | errors "
          "| shard transactions beyond idle |")
    print("|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    try:
        recreate("counter-service", {})
        wait_ready()
        k6("views.js", os.path.join(run, "reads-seed.json"), RATE=20, BATCH=BATCH, DURATION="10s")
        drain()
        t0 = transactions()
        time.sleep(20)
        idle = transactions() - t0   # the same 20 s plus the 11 s wait, with no readers
        for option in ["on-demand", "cache-aside", "precomputed"]:
            for vus in [8, 64, 256]:
                # The same start for every run: a new topk-service (no open connections, cold JIT) and no cached
                # answers. The warm-up is the cold burst: every reader opens its connections at once.
                for key in redis("--scan", "--pattern", "topk:cache:*", user="topk").split():
                    redis("del", key, user="topk")
                recreate("topk-service", {"TOPK_READS": option})
                wait_ready()
                w = k6("reads.js", os.path.join(run, f"reads-{option}-{vus}-warmup.json"), VUS=vus, DURATION="5s",
                       WINDOW="all-time")
                t0 = transactions()
                m = k6("reads.js", os.path.join(run, f"reads-{option}-{vus}.json"), VUS=vus, DURATION="20s",
                       WINDOW="all-time")
                extra = transactions() - t0 - idle
                d = m["http_req_duration"]["values"]
                print(f"| {option} | {vus} | {w['http_req_failed']['values']['passes']} "
                      f"| {w['http_req_duration']['values']['p(99)']:.1f} | {m['http_reqs']['values']['rate']:.0f} "
                      f"| {d['p(50)']:.1f} | {d['p(99)']:.1f} | {m['http_req_failed']['values']['passes']} "
                      f"| {max(extra, 0):,} |", flush=True)
    finally:
        restore_defaults()


# ── 3. queries ───────────────────────────────────────────────────────────────

def rows_read(node):
    """The rows a plan's scans read (as counter-service's Explain counts them)."""
    rows = 0
    kind = node.get("Node Type", "")
    if kind.endswith("Scan") and kind != "Bitmap Index Scan":
        per_loop = node.get("Actual Rows", 0) + node.get("Rows Removed by Filter", 0) \
            + node.get("Rows Removed by Index Recheck", 0)
        rows += round(per_loop * node.get("Actual Loops", 1))
    for child in node.get("Plans", []):
        rows += rows_read(child)
    return rows


def explain(sql, db):
    plan = json.loads(psql("EXPLAIN (ANALYZE, FORMAT JSON) " + sql, db))[0]
    return rows_read(plan["Plan"]), plan["Execution Time"]


def queries():
    db = "topk_bench"
    print("\n### A month's top 10 (EXPLAIN ANALYZE; each video viewed in about 2% of the month's 720 hours; "
          "Postgres on 1 CPU)\n")
    print("| videos | (video, hour) rows in the month | hour rows: rows read | ms | rollups: rows read | ms "
          "| continuous aggregates: rows read | ms |")
    print("|---:|---:|---:|---:|---:|---:|---:|---:|")
    queries_by_layout = {
        "hour rows": "SELECT video_id, sum(views) AS views FROM views_by_hour WHERE hour >= '2026-11-01' "
                     "AND hour < '2026-12-01' GROUP BY video_id ORDER BY views DESC, video_id LIMIT 10",
        "rollups": "SELECT video_id, views FROM views_by_month WHERE month = '2026-11-01' "
                   "ORDER BY views DESC, video_id LIMIT 10",
        "caggs": "SELECT video_id, views FROM cagg_views_by_month WHERE month = '2026-11-01' "
                 "ORDER BY views DESC, video_id LIMIT 10",
    }
    for videos in [10_000, 50_000, 200_000]:
        psql(f"DROP DATABASE IF EXISTS {db}")
        psql(f"CREATE DATABASE {db}")
        for migration in ["V1__counts.sql", "V2__continuous_aggregates.sql", "V3__aggregate_indexes.sql"]:
            path = os.path.join(DESIGN, "counter-service/src/main/resources/db/counter", migration)
            sh(COMPOSE + ["exec", "-T", "postgres", "psql", "-U", "postgres", "-d", db, "-q", "-v",
                          "ON_ERROR_STOP=1"], stdin=open(path).read())
        psql(f"""
            INSERT INTO views_by_hour (hour, video_id, views)
            SELECT '2026-11-01'::timestamptz + make_interval(hours => h), 'v' || v, 1 + (100000 / v)
            FROM generate_series(1, {videos}) v, generate_series(0, 719) h
            WHERE hashint4(v * 1000 + h) % 50 = 0""", db)
        psql("""
            INSERT INTO views_by_month (month, video_id, views)
            SELECT '2026-11-01', video_id, sum(views) FROM views_by_hour GROUP BY video_id""", db)
        psql("CALL refresh_continuous_aggregate('cagg_views_by_day', '2026-11-01', '2026-12-01')", db)
        psql("CALL refresh_continuous_aggregate('cagg_views_by_month', '2026-11-01', '2026-12-01')", db)
        psql("VACUUM ANALYZE", db)
        rows = int(psql("SELECT count(*) FROM views_by_hour", db))
        cells = []
        for sql in queries_by_layout.values():
            read, ms = explain(sql, db)
            cells += [f"{read:,}", f"{ms:.1f}"]
        print(f"| {videos:,} | {rows:,} | " + " | ".join(cells) + " |", flush=True)
    psql(f"DROP DATABASE IF EXISTS {db}")


# ── 4. sketch ────────────────────────────────────────────────────────────────

# Runs inside Redis: VIEWS views of VIDEOS videos (Zipf, exponent S) into a Count-Min Sketch, each followed by
# ZADD of its estimate to a candidate set trimmed to 1,000 (counter-service's sketch-add.lua, one view at a time);
# exact counts kept alongside. Returns width, depth, sketch bytes, recall of the true top 10, the largest
# overestimate among the true top 1,000, and the views counted. Recall: of the true top 10 (and 100), how many are in
# the sketch's top 10 (100).
SKETCH = """
local views, videos, s = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
local sketch, candidates = KEYS[1], KEYS[2]
redis.call('DEL', sketch, candidates)
redis.call('CMS.INITBYPROB', sketch, ARGV[4], ARGV[5], 'CELL_SIZE', 8)   -- 8-byte counters, as counter-service's
local cumulative, total = {}, 0
for i = 1, videos do total = total + 1 / i ^ s; cumulative[i] = total end
local exact = {}
for n = 1, views do
  local u, lo, hi = math.random() * total, 1, videos
  while lo < hi do local mid = math.floor((lo + hi) / 2); if cumulative[mid] < u then lo = mid + 1 else hi = mid end end
  local video = 'v' .. lo
  exact[video] = (exact[video] or 0) + 1
  local estimate = redis.call('CMS.INCRBY', sketch, video, 1)[1]
  redis.call('ZADD', candidates, estimate, video)
  if n % 1000 == 0 then redis.call('ZREMRANGEBYRANK', candidates, 0, -1001) end
end
redis.call('ZREMRANGEBYRANK', candidates, 0, -1001)
local ranked = {}
for video, count in pairs(exact) do ranked[#ranked + 1] = {video, count} end
table.sort(ranked, function(a, b) return a[2] > b[2] or (a[2] == b[2] and a[1] < b[1]) end)
local function found(k)
  local top, n = {}, 0
  for i = 1, k do top[ranked[i][1]] = true end
  for _, video in ipairs(redis.call('ZREVRANGE', candidates, 0, k - 1)) do if top[video] then n = n + 1 end end
  return n
end
local worst = 0
for i = 1, math.min(1000, #ranked) do
  local over = redis.call('CMS.QUERY', sketch, ranked[i][1])[1] - ranked[i][2]
  if over > worst then worst = over end
end
local info = redis.call('CMS.INFO', sketch)
local bytes = redis.call('MEMORY', 'USAGE', sketch)
local result = {info[2], info[4], bytes, found(10), found(100), worst, views}   -- before the keys go
redis.call('DEL', sketch, candidates)
return result
"""


def sketch():
    views, videos, s, probability = 200_000, 50_000, 1.0, 0.001
    print(f"\n### Count-Min Sketch in Redis ({views:,} views of {videos:,} videos, Zipf s = {s}, "
          f"probability {probability})\n")
    print("| error | width x depth | sketch bytes | true top 10 found | true top 100 found "
          "| largest overestimate (top 1,000) | bound: error x views |")
    print("|---:|---|---:|---:|---:|---:|---:|")
    for error in [0.01, 0.001, 0.0001]:
        out = redis("EVAL", SKETCH, "2", "approx:bench:cms", "approx:bench:top", str(views), str(videos), str(s),
                    str(error), str(probability)).split()
        width, depth, size, found10, found100, worst, n = (int(x) for x in out)
        print(f"| {error:.2%} | {width:,} x {depth} | {size:,} | {found10}/10 | {found100}/100 | {worst:,} "
              f"| {error * n:,.0f} |", flush=True)


if __name__ == "__main__":
    run_dir = sys.argv[1]
    which = sys.argv[2:] or ["writes", "reads", "queries", "sketch"]
    if "writes" in which:
        writes(run_dir)
    if "reads" in which:
        reads(run_dir)
    if "queries" in which:
        queries()
    if "sketch" in which:
        sketch()
