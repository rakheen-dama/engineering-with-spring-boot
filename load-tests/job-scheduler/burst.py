"""Runs burst.js over a sweep, and asks the outside world when the calls arrived (see measure.sh)."""
import datetime, json, os, subprocess, time, urllib.request

GATEWAY, OUTSIDE = "http://localhost:7400", "http://localhost:7404"
COMPOSE = ["docker", "compose", "-f", "../../system-designs/job-scheduler/compose.yaml", "--profile", "app"]
TASK_MILLIS = 50
CREATED_PER_SECOND = 300            # allow this much time for creating them


def call(method, url, body=None):
    request = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode(),
                                     headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.loads(response.read() or b"null")


def workers(slots):
    environment = {**os.environ, "TRACE_SAMPLING": "0.01", "WORKER_FAST_SLOTS": str(slots)}
    subprocess.run([*COMPOSE, "up", "-d", "--no-deps", "worker-service"], env=environment, check=True, capture_output=True)
    time.sleep(6)


def burst(jobs, slots, window=0):
    call("DELETE", f"{OUTSIDE}/calls")
    due = datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(seconds=5 + jobs / CREATED_PER_SECOND)
    subprocess.run(["k6", "run", "--quiet", "-e", f"GATEWAY={GATEWAY}", "-e", f"JOBS={jobs}", "-e", f"WINDOW={window}",
                    "-e", f"DUE={due.isoformat(timespec='milliseconds').replace('+00:00', 'Z')}", "burst.js"],
                   check=True, stdout=subprocess.DEVNULL)
    spare = (due - datetime.datetime.now(datetime.timezone.utc)).total_seconds()
    if spare < 0:
        raise SystemExit(f"creating {jobs} jobs took {-spare:.0f} s longer than expected: lower CREATED_PER_SECOND")
    deadline = time.time() + 90 + 60 * window
    while (stats := call("GET", f"{OUTSIDE}/stats"))["calls"] < jobs and time.time() < deadline:
        time.sleep(0.5)
    drain = jobs * TASK_MILLIS / 1000 / slots
    when = f"within {window} min" if window else "at once"
    print(f"| {slots} | {jobs:,} | {when} | {drain:.1f} s | {stats['withinTwoSeconds'] / jobs:.0%} | {stats['p50LateMillis'] / 1000:.1f} s "
          f"| {stats['mostLateMillis'] / 1000:.1f} s | {stats['calls'] - jobs} |", flush=True)


call("PUT", f"{OUTSIDE}/rules/send-email", {"status": 200, "takesMillis": TASK_MILLIS})
print("| slots | jobs | due | predicted: jobs x 50 ms / slots | started within 2 s | half by | the last by | sent twice |")
print("|---|---|---|---|---|---|---|---|")
for slots in (16, 64):
    workers(slots)
    for jobs in (200, 1_000, 4_000):
        burst(jobs, slots)
    if slots == 16:
        burst(4_000, slots, window=1)
call("PUT", f"{OUTSIDE}/rules/send-email", {"status": 200, "takesMillis": 0})
workers(16)
