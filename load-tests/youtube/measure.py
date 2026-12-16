#!/usr/bin/env python3
"""Episodes 7 and 8 against the whole system in compose (measure.sh). Prints Markdown tables.

views:   k6 at 100 / 500 / 1,000 views a second for 10 s on one READY video, per video.cache.mode: views served,
         p50 / p99, and Postgres scans of the videos table (the metadata reads), from pg_stat_user_tables.
viewers: 1 / 10 / 50 / 100 people watching one new video from its start, per video.playback.mode: requests for
         media, and those that reached the origin.
progress: 100 / 500 / 1,000 viewers reporting their position every second for 30 s, per video.progress.store: Postgres
         rows written (pg_stat_user_tables) and WAL bytes (pg_current_wal_lsn); and write-behind's flush interval swept.

It recreates video-service with each run's options (VIDEO_* in compose.yaml) and leaves the defaults behind.
"""
import json
import os
import subprocess
import sys
import time
import urllib.request
import uuid

HERE = os.path.dirname(os.path.abspath(__file__))
COMPOSE = ["docker", "compose", "-f", os.path.join(HERE, "../../system-designs/youtube/compose.yaml"), "--profile", "app"]
GATEWAY = "http://localhost:8800"
RUN = sys.argv[1]
VIDEO_FILE = os.path.join(RUN, "upload.avi")


def sh(*args, env=None, capture=False):
    return subprocess.run(args, check=True, text=True, env={**os.environ, **(env or {})},
                          capture_output=capture).stdout


def call(method, path, body=None, url=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url or GATEWAY + path, data=data, method=method,
                                     headers={"Content-Type": "application/json"} if data else {})
    with urllib.request.urlopen(request, timeout=30) as response:
        text = response.read()
        return response, (json.loads(text) if text and response.headers.get_content_type() == "application/json" else None)


def upload():
    """Uploads the test video in parts, the way a client does; returns its id once READY."""
    size = os.path.getsize(VIDEO_FILE)
    _, created = call("POST", "/videos", {"title": "Measure", "sizeBytes": size, "contentType": "video/x-msvideo"})
    video, plan = created["id"], created["upload"]
    with open(VIDEO_FILE, "rb") as f:
        for part in plan["missing"]:
            f.seek((part["partNumber"] - 1) * plan["partSize"])
            request = urllib.request.Request(part["url"], data=f.read(plan["partSize"]), method="PUT")
            with urllib.request.urlopen(request, timeout=60) as r:
                etag = r.headers["ETag"]
            call("PUT", f"/videos/{video}/upload/parts/{part['partNumber']}", {"etag": etag})
    call("POST", f"/videos/{video}/upload/complete")
    for _ in range(180):
        if call("GET", f"/videos/{video}")[1]["status"] == "READY":
            return video
        time.sleep(1)
    raise SystemExit(f"video {video} not READY")


def restart_video_service(**options):
    sh(*COMPOSE, "up", "-d", "--wait", "video-service", env=options, capture=True)
    for _ in range(60):
        try:
            urllib.request.urlopen(GATEWAY + "/videos/00000000-0000-0000-0000-000000000000", timeout=2)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return
        except Exception:
            pass
        time.sleep(1)
    raise SystemExit("video-service didn't come back")


def metadata_reads():
    # Scans of the videos table: one per lookup by id (an index scan, or a sequential scan while the table is a
    # few pages: the planner's choice). Idle backends publish their counts late; wait.
    time.sleep(11)
    out = sh(*COMPOSE, "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "videos", "-tAc",
             "SELECT seq_scan + coalesce(idx_scan, 0) FROM pg_stat_user_tables WHERE relname = 'videos'",
             capture=True)
    return int(out.strip())


def k6(script, name, **env):
    summary = os.path.join(RUN, name + ".json")
    args = ["k6", "run", "--quiet", "--summary-export", summary]
    for k, v in env.items():
        args += ["-e", f"{k}={v}"]
    sh(*args, os.path.join(HERE, script), capture=True)
    with open(summary) as f:
        return json.load(f)["metrics"]


def views():
    print("### Episode 7: views of one popular video (10 s at each rate)\n")
    print("| video.cache.mode | views/s | views served | p50 ms | p99 ms | Postgres reads | reads per 1,000 views |")
    print("|---|---|---|---|---|---|---|")
    for mode in ("none", "ttl", "evict-on-update"):
        restart_video_service(VIDEO_CACHE_MODE=mode)
        video = upload()
        for rate in (100, 500, 1000):
            before = metadata_reads()
            m = k6("views.js", f"views-{mode}-{rate}", VIDEO=video, RATE=rate, DURATION="10s")
            reads = metadata_reads() - before
            served = int(m["http_reqs"]["count"])
            d = m["http_req_duration"]
            print(f"| {mode} | {rate} | {served} | {d['p(50)']:.1f} | {d['p(99)']:.1f} | {reads} | "
                  f"{1000 * reads / served:.1f} |", flush=True)
    restart_video_service()


def viewers():
    print("\n### Episode 8: people watching one new video from its start (the top rung, every segment)\n")
    print("| video.playback.mode | viewers | media requests | reached the origin | origin requests per viewer |")
    print("|---|---|---|---|---|")
    for mode in ("origin", "cdn"):
        restart_video_service(VIDEO_PLAYBACK_MODE=mode)
        for n in (1, 10, 50, 100):
            video = upload()                         # a new video each time: a cold edge cache
            m = k6("viewers.js", f"viewers-{mode}-{n}", VIDEO=video, VIEWERS=n)
            total, origin = int(m["media_requests"]["count"]), int(m["origin_requests"]["count"])
            print(f"| {mode} | {n} | {total} | {origin} | {origin / n:.2f} |", flush=True)
    restart_video_service()


def progress_writes():
    """Rows of watch_progress inserted or updated, and the server's WAL position (its bytes since are all writes)."""
    time.sleep(11)
    out = sh(*COMPOSE, "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "videos", "-tAc",
             "SELECT coalesce(n_tup_ins + n_tup_upd, 0) || ' ' || pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint "
             "FROM pg_stat_user_tables WHERE relname = 'watch_progress'", capture=True)
    rows, wal = out.split()
    return int(rows), int(wal)


def progress():
    print("\n### Episode 9: viewers reporting their position every second for 30 s\n")
    print("| video.progress.store | flush every | viewers | reports | failed | Postgres rows written | per 1,000 reports | WAL bytes | WAL bytes per report |")
    print("|---|---|---|---|---|---|---|---|---|")
    runs = [("per-report", "5s", n) for n in (100, 500, 1000)] + \
           [("write-behind", "5s", n) for n in (100, 500, 1000)] + \
           [("write-behind", f, 500) for f in ("1s", "15s")]
    for store, flush, n in runs:
        restart_video_service(VIDEO_PROGRESS_STORE=store, VIDEO_PROGRESS_FLUSH_EVERY=flush)
        rows_before, wal_before = progress_writes()
        m = k6("progress.js", f"progress-{store}-{flush}-{n}", VIDEO=str(uuid.uuid4()),
               VIEWERS=n, REPORTS=30, INTERVAL=1, RUN=f"{store}-{flush}-{n}-{int(time.time())}")
        time.sleep(16)                                    # the last flush (at most 15 s), then the stats
        rows_after, wal_after = progress_writes()
        reports = int(m["reports_sent"]["count"])
        failed = int(m["checks"].get("fails", 0))
        rows, wal = rows_after - rows_before, wal_after - wal_before
        print(f"| {store} | {flush if store == 'write-behind' else '–'} | {n} | {reports} | {failed} | {rows} | "
              f"{1000 * rows / reports:.0f} | {wal} | {wal / reports:.0f} |", flush=True)
    restart_video_service()


if __name__ == "__main__":
    which = sys.argv[2:] or ["views", "viewers", "progress"]
    for name in which:
        {"views": views, "viewers": viewers, "progress": progress}[name]()
