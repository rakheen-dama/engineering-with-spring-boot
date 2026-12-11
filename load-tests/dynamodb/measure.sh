#!/usr/bin/env bash
# Runs the three DynamoDB sweeps and prints one table each. Every cost number is what DynamoDB reported
# (ConsumedCapacity, ScannedCount), passed through by the app in response headers.
#
#   ./gradlew :key-technologies:dynamodb:bootRun      # in another terminal (starts compose project ewsb-dynamodb)
#   load-tests/dynamodb/measure.sh
#   DURATION=60s load-tests/dynamodb/measure.sh
#
# reads.js grows the messages table between runs, so start from a fresh DynamoDB Local (it keeps data in
# memory) for a clean sweep: stop bootRun, `docker compose -f key-technologies/dynamodb/compose.yaml down`,
# start bootRun again. Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-20s}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 20s, 2m or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "${OUT:?}"/*.json "${OUT:?}"/*.ndjson "${OUT:?}"/*.log   # never summarise an earlier run's files
RUN=$(date +%s)

run() { # name script k6-args...
  local name=$1 script=$2; shift 2
  echo "== $name"
  k6 run -q -e DURATION="$DURATION" -e RUN="$RUN" "$@" --summary-export "$OUT/$name.json" "$script" > "$OUT/$name.log" 2>&1
}

# Episode 2: the table grows to ~1,000, ~4,000 and ~16,000 messages (plus whatever the app already holds).
seeded=0
for size in 1000 4000 16000; do
  run "reads-$size-scan-filter" reads.js -e STRATEGY=scan-filter -e SEED=$((size - seeded))
  run "reads-$size-gsi-query" reads.js -e STRATEGY=gsi-query -e SEED=0
  seeded=$size
done

# Episode 4: a business with 10, 50 and 150 reviews of ~2 KB.
for reviews in 10 50 150; do
  for s in embedded-reviews separate-reviews; do run "reviews-$reviews-$s" reviews.js -e STRATEGY=$s -e REVIEWS=$reviews; done
done

# Episode 7: 2,000 views/s of one video.
for s in single-counter sharded-counter; do
  run "views-$s" views.js -e STRATEGY=$s --out "json=$OUT/views-$s.ndjson"
done

python3 - "$OUT" "$DURATION" <<'PY'
import collections, json, pathlib, re, sys
out = pathlib.Path(sys.argv[1])
unit = {'ms': 0.001, 's': 1, 'm': 60, 'h': 3600}
seconds = sum(int(n) * unit[u] for n, u in re.findall(r'(\d+)(ms|s|m|h)', sys.argv[2]))   # the scenario's own duration

def rate(m):
    # Requests completed inside the scenario's window. k6's own rate divides by the whole run, setup included
    # (seeding, adding reviews); and the scripts set gracefulStop: '0s', so nothing completes after the window.
    return m['iterations']['count'] / seconds

def summary(name):
    return json.loads((out / f'{name}.json').read_text())['metrics']

def latency(m, tag):
    d = m[f'http_req_duration{{name:{tag}}}']
    return d['med'], d['p(99)']

def by_size(p):   # reads-1000-scan-filter -> (1000, name)
    return (int(p.stem.split('-')[1]), p.stem)

print('\nEpisode 2: the messages one user sent (5 of them), as the table grows')
print(f"{'run':34} {'reads/s':>8} {'p50 ms':>8} {'p99 ms':>9} {'items read':>11} {'read units':>11}")
for f in sorted(out.glob('reads-*.json'), key=by_size):
    m = summary(f.stem); p50, p99 = latency(m, 'read')
    print(f"{f.stem:34} {rate(m):8.1f} {p50:8.1f} {p99:9.1f} {m['items_read']['avg']:11.0f} {m['read_units']['avg']:11.1f}")

print('\nEpisode 4: read a business header (name, city)')
print(f"{'run':34} {'reads/s':>8} {'p50 ms':>8} {'p99 ms':>9} {'read units':>11}")
for f in sorted(out.glob('reviews-*.json'), key=by_size):
    m = summary(f.stem); p50, p99 = latency(m, 'header')
    print(f"{f.stem:34} {rate(m):8.1f} {p50:8.1f} {p99:9.1f} {m['read_units']['avg']:11.1f}")

print('\nEpisode 7: views of one video; most write units on one partition key in any one second (limit 1,000)')
print(f"{'run':34} {'views/s':>8} {'p50 ms':>8} {'p99 ms':>9} {'keys':>5} {'max WCU/key/s':>14}  counted")
for f in sorted(out.glob('views-*.ndjson')):
    per = collections.Counter()
    with f.open() as lines:
        for line in lines:
            if '"write_units"' not in line: continue
            p = json.loads(line)
            if p.get('type') != 'Point': continue
            per[(p['data']['time'][:19], p['data']['tags']['pk'])] += p['data']['value']   # per wall-clock second
    m = summary(f.stem); p50, p99 = latency(m, 'view')
    keys = len({pk for _, pk in per})
    counted = re.search(r'views_counted=(\d+)', (out / f'{f.stem}.log').read_text())
    print(f"{f.stem:34} {rate(m):8.1f} {p50:8.1f} {p99:9.1f} {keys:5d} {max(per.values()):14.0f}  {counted.group(1) if counted else '?'}")
PY
