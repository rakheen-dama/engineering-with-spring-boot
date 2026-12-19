"""The Strava design's load runs (see measure.sh)."""
import datetime
import json
import os
import pathlib
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
COMPOSE = ["docker", "compose", "-f", str(ROOT / "system-designs/strava/compose.yaml"), "--profile", "app"]
GATEWAY = "http://127.0.0.1:8300"
OUT = pathlib.Path(sys.argv[1])
VUS = [4, 16, 64]


def call(method, path, body=None, as_athlete="load-0"):
    """The status; any status, never an exception for 4xx/5xx."""
    request = urllib.request.Request(GATEWAY + path, method=method,
                                     data=None if body is None else json.dumps(body).encode(),
                                     headers={"Content-Type": "application/json", "X-Athlete-Id": as_athlete})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            response.read()
            return response.status
    except urllib.error.HTTPError as e:
        return e.code
    except (urllib.error.URLError, ConnectionError, TimeoutError):
        return 0


def up(service, path, **options):
    """Recreates a service with these options and waits until `path` answers through the gateway."""
    subprocess.run(COMPOSE + ["up", "-d", "--no-deps", "--force-recreate", service], env={**os.environ, **options},
                   check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    deadline = time.time() + 180
    while call("GET", path) not in (200, 404):
        if time.time() > deadline:
            raise SystemExit(f"{service} did not come up")
        time.sleep(0.5)


def k6(script, name, vus, duration, **env):
    summary = OUT / f"{name}-{vus}.json"
    args = ["k6", "run", "--quiet", "--summary-export", str(summary), "-e", f"VUS={vus}", "-e", f"DURATION={duration}s",
            "-e", f"GATEWAY={GATEWAY}"]
    for key, value in env.items():
        args += ["-e", f"{key}={value}"]
    with open(OUT / f"{name}-{vus}.log", "w") as log:                   # says why a request failed
        subprocess.run(args + [str(HERE / script)], check=True, stdout=log, stderr=subprocess.STDOUT)
    metrics = json.loads(summary.read_text())["metrics"]
    count = lambda m: metrics.get(m, {}).get("count", 0)
    return {"requests": count("http_reqs"), "saved": count("activities_saved"), "failed": count("requests_failed"),
            "received": count("data_received"), "p50": metrics["http_req_duration"]["p(50)"],
            "p99": metrics["http_req_duration"]["p(99)"]}


def system(**options):
    """Every service with these options, recreated where they differ from what is running."""
    subprocess.run(COMPOSE + ["up", "-d"], env={**os.environ, **options}, check=True, stdout=subprocess.DEVNULL,
                   stderr=subprocess.DEVNULL)
    for path in ("/v1/feed", "/v1/athletes/nobody/live", "/v1/leaderboards/RUN"):
        while call("GET", path) not in (200, 404):
            time.sleep(0.5)


def sql(database, statements):
    return subprocess.run(COMPOSE + ["exec", "-T", "postgres", "psql", "-U", "postgres", "-d", database, "-At", "-v",
                                     "ON_ERROR_STOP=1"], input=statements, text=True, check=True, capture_output=True).stdout


def sweeps():
    subprocess.run(["./gradlew", ":system-designs:strava:system-tests:measure", "-q"], cwd=ROOT, check=True,
                   stdout=subprocess.DEVNULL)
    for table in sorted((ROOT / "system-designs/strava/system-tests/build/measurements").glob("*.md")):
        print(f"\n## {table.stem}\n\n{table.read_text()}", flush=True)


def saves():
    for i in range(64):
        call("PUT", f"/v1/athletes/load-{i}", {"country": "ZA"}, f"load-{i}")
    print("\n## saves\n")
    print("| phones at once | mode | runs saved/s | requests/s | requests per run | p50 ms | p99 ms | failed |")
    print("|---:|---|---:|---:|---:|---:|---:|---:|")
    k6("saves.js", "warmup", 16, 15, MODE="per-point")
    k6("saves.js", "warmup", 16, 15, MODE="upload")
    for vus in VUS:
        for mode, per_run in (("per-point", 363), ("upload", 2)):
            seconds = 20
            r = k6("saves.js", f"saves-{mode}", vus, seconds, MODE=mode)
            # A run cut off at the end is not saved, but its requests were work: runs = requests / requests per run.
            print(f"| {vus} | {mode} | {r['requests'] / per_run / seconds:.1f} | {r['requests'] / seconds:.0f} | "
                  f"{per_run} | {r['p50']:.1f} | {r['p99']:.1f} | {r['failed']} |", flush=True)


def live():
    print("\n## live\n")
    print("| points so far | option | polls/s | KB per poll | p50 ms | p99 ms | failed |")
    print("|---:|---|---:|---:|---:|---:|---:|")
    call("PUT", "/v1/athletes/runner", {"country": "ZA"}, "runner")
    for option in ("full-route", "since-cursor"):
        up("live-service", "/v1/athletes/runner/live", LIVE_POLL=option)
        for n, points in enumerate((100, 1000, 4000)):
            now = int(time.time() * 1000) + n
            activity = f"{now:012x}"
            activity = f"{activity[:8]}-{activity[8:]}-7000-8000-00000000{n:04x}"
            stamp = lambda i: datetime.datetime.fromtimestamp(now / 1000 + i * 2, datetime.timezone.utc).isoformat().replace("+00:00", "Z")
            for first in range(0, points, 100):
                status = call("POST", "/v1/athletes/runner/live", {
                    "activityId": activity, "type": "RIDE", "state": "RECORDING", "distanceMeters": first,
                    "movingSeconds": first, "points": [{"seq": i, "lat": -33.9 + i * 1e-5, "lon": 18.4, "at": stamp(i)}
                                                       for i in range(first, first + 100)]}, "runner")
                assert status == 204, status
            # A friend who is up to date but for the last point.
            request = urllib.request.Request(f"{GATEWAY}/v1/athletes/runner/live", headers={"X-Athlete-Id": "runner"})
            newest = json.load(urllib.request.urlopen(request))["next"]
            url = f"{GATEWAY}/v1/athletes/runner/live?activity={activity}&since={newest - 1}"
            k6("gets.js", "warmup", 32, 5, URL=url, READER="runner")
            r = k6("gets.js", f"live-{option}-{points}", 32, 15, URL=url, READER="runner")
            print(f"| {points:,} | {option} | {r['requests'] / 15:.0f} | {r['received'] / r['requests'] / 1024:.1f} | "
                  f"{r['p50']:.1f} | {r['p99']:.1f} | {r['failed']} |", flush=True)


def boards():
    print("\n## boards\n")
    print("| activities | option | reads/s | p50 ms | p99 ms | failed |")
    print("|---:|---|---:|---:|---:|---:|")
    url = "/v1/leaderboards/RIDE?window=all-time&k=10"
    for activities in (1_000, 20_000, 100_000):
        sql("leaderboard", f"""
            DELETE FROM efforts WHERE type = 'RIDE';
            SELECT setseed(0.5);
            INSERT INTO efforts (activity_id, athlete_id, country, type, ended_at, day, metres, counts, version)
            SELECT gen_random_uuid(), 'rider-' || (random() * {activities} / 10)::int, 'ZA', 'RIDE', t, (t AT TIME ZONE 'UTC')::date,
                   5000 + (random() * 60000)::int, true, 2
            FROM (SELECT now() - random() * interval '300 days' AS t FROM generate_series(1, {activities})) s;
            VACUUM ANALYZE efforts;""")
        # Redis has no such boards: it forgets that it was built, and the service computes them from the efforts.
        subprocess.run(COMPOSE + ["exec", "-T", "redis", "redis-cli", "--user", "leaderboard", "--pass", "leaderboard",
                                  "--no-auth-warning", "DEL", "board:built", "board:total:RIDE:world", "board:total:RIDE:ZA"],
                       check=True, stdout=subprocess.DEVNULL)
        for option in ("query", "sorted-set"):
            up("leaderboard-service", url, LEADERBOARD_READ=option)
            k6("gets.js", "warmup", 32, 8, URL=GATEWAY + url, READER="load-0")
            r = k6("gets.js", f"boards-{option}-{activities}", 32, 15, URL=GATEWAY + url, READER="load-0")
            print(f"| {activities:,} | {option} | {r['requests'] / 15:.0f} | {r['p50']:.1f} | {r['p99']:.1f} | "
                  f"{r['failed']} |", flush=True)


if __name__ == "__main__":
    chosen = sys.argv[2:] or ["sweeps", "saves", "live", "boards"]
    loaded = set(chosen) - {"sweeps"}
    try:
        if loaded:
            os.environ["TRACE_SAMPLING"] = "0.01"                  # compose.yaml: a load run would fill Jaeger
            system()
        for name in chosen:
            {"sweeps": sweeps, "saves": saves, "live": live, "boards": boards}[name]()
    finally:
        if loaded:                                                 # back to the defaults
            del os.environ["TRACE_SAMPLING"]
            system()
