#!/usr/bin/env bash
# Runs the Cassandra sweeps and prints one table each. Latencies are what k6 saw through the app; the partition
# sizes are what Cassandra reports (nodetool tablestats). Everything runs on one machine: three nodes sharing its
# CPU and disk, so read ratios and where curves bend, not absolute numbers.
#
#   ./gradlew :key-technologies:cassandra:bootRun      # in another terminal (starts compose project ewsb-cassandra)
#   load-tests/cassandra/measure.sh
#   DURATION=60s load-tests/cassandra/measure.sh
#
# The episode 9 rows read nodetool from the compose containers, so run it against the compose cluster. Note the
# hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-20s}
OUT=${OUT:-results}
COMPOSE="docker compose -f ../../key-technologies/cassandra/compose.yaml"
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 20s, 2m or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "${OUT:?}"/*.json "${OUT:?}"/*.log "${OUT:?}"/*.txt   # never summarise an earlier run's files

run() { # name script k6-args...
  local name=$1 script=$2; shift 2
  echo "== $name"
  k6 run -q -e DURATION="$DURATION" "$@" --summary-export "$OUT/$name.json" "$script" > "$OUT/$name.log" 2>&1
}

# The largest partition of chat.<table> on any node, after a flush and a major compaction: tablestats sizes partitions
# per SSTable, so a partition split over several SSTables would show as fragments.
largest_partition() { # table
  local max=0 n
  for node in cassandra-1 cassandra-2 cassandra-3; do
    $COMPOSE exec -T "$node" nodetool flush chat "$1" > /dev/null
    $COMPOSE exec -T "$node" nodetool compact chat "$1" > /dev/null
    n=$($COMPOSE exec -T "$node" nodetool tablestats "chat.$1" | awk -F': ' '/Compacted partition maximum bytes/ {print $2}')
    (( n > max )) && max=$n
  done
  echo "$max"
}

# Episode 4: rename + read back, ONE/ONE vs QUORUM/QUORUM, 8 / 32 / 128 users.
for vus in 8 32 128; do
  for s in one quorum; do run "consistency-$vus-$s" consistency.js -e STRATEGY=$s -e VUS=$vus; done
done

# Episode 6: hold a fresh seat, LWT vs read-then-write, 8 / 32 / 128 users.
for vus in 8 32 128; do
  for s in read-then-write lwt; do run "seats-$vus-$s" seats.js -e STRATEGY=$s -e VUS=$vus; done
done

# Episode 7: one consumer takes 5,000 jobs.
for s in delete-and-scan cursor; do run "jobs-$s" jobs.js -e STRATEGY=$s -e JOBS=5000; done

# Episode 8b: load a 10,000-ticket venue, 1 and 4 loaders.
for vus in 1 4; do
  for s in unlogged-batch token-aware; do run "load-$vus-$s" load.js -e STRATEGY=$s -e VUS=$vus; done
done

# Episode 9: the latest page of a channel 10 / 40 / 160 days old (250 messages a day). Each run imports its own
# channel; the largest partition is read after each run, so it is the largest channel so far (the oldest).
for age in 10 40 160; do
  for s in channel-partition channel-bucket; do
    run "channels-$age-$s" channels.js -e STRATEGY=$s -e AGE=$age -e VUS=8
    table=$([[ $s == channel-partition ]] && echo channel_messages || echo channel_messages_by_bucket)
    largest_partition "$table" > "$OUT/channels-$age-$s.txt"
  done
done

# Throughput counts only work that finished inside DURATION (done_in_window, rows_loaded): k6 lets requests still in
# flight finish afterwards (gracefulStop), and those would otherwise be divided by a window they didn't fit in.
python3 - "$OUT" "$DURATION" <<'PY'
import json, pathlib, re, sys
out = pathlib.Path(sys.argv[1])
unit = {'ms': 0.001, 's': 1, 'm': 60, 'h': 3600}
seconds = sum(int(n) * unit[u] for n, u in re.findall(r'(\d+)(ms|s|m|h)', sys.argv[2]))

def summary(name):
    return json.loads((out / f'{name}.json').read_text())['metrics']

def done(m):
    # Requests that finished inside DURATION; k6 leaves the counter out when nothing did (e.g. a very short DURATION).
    return m.get('done_in_window', {}).get('count', 0)

def ratio(value, base):
    return f"{value / base:7.2f}" if base else '      -'

def lat(m, tag):
    d = m[f'http_req_duration{{name:{tag}}}']
    return d['med'], d['p(99)']

def table(title, header, rows):
    print(f'\n{title}')
    print(header)
    for r in rows: print(r)

rows = []
for vus in (8, 32, 128):
    base = None
    for s in ('one', 'quorum'):
        m = summary(f'consistency-{vus}-{s}'); w50, w99 = lat(m, 'rename'); r50, r99 = lat(m, 'read')
        rate = done(m) / seconds
        base = base if base is not None else rate
        stale = m.get('stale_reads', {'passes': 0, 'fails': 0})
        reads = stale['passes'] + stale['fails']
        rows.append(f"{vus:>5} {s:8} {rate:10.0f} {ratio(rate, base)} {w50:8.1f} {w99:8.1f} {r50:8.1f} {r99:8.1f}"
                    f" {stale['passes']:>7} " + (f"{stale['passes'] / reads:8.2%}" if reads else '       -'))
table('Episode 4: rename + read straight back, all nodes up (one cycle = one write and one read)',
      f"{'users':>5} {'strategy':8} {'cycles/s':>10} {'vs one':>7} {'w p50':>8} {'w p99':>8} {'r p50':>8} {'r p99':>8}"
      f" {'stale':>7} {'stale %':>8}", rows)

rows = []
for vus in (8, 32, 128):
    base = None
    for s in ('read-then-write', 'lwt'):
        m = summary(f'seats-{vus}-{s}'); p50, p99 = lat(m, 'hold')
        rate = done(m) / seconds
        base = base if base is not None else rate
        rows.append(f"{vus:>5} {s:16} {rate:9.0f} {ratio(rate, base):>9} {p50:8.1f} {p99:8.1f}")
table('Episode 6: hold a fresh seat (no contention)',
      f"{'users':>5} {'strategy':16} {'holds/s':>9} {'vs r-t-w':>9} {'p50 ms':>8} {'p99 ms':>8}", rows)

rows = []
for s in ('delete-and-scan', 'cursor'):
    m = summary(f'jobs-{s}')
    cells = []
    for k in range(5):
        key = f'http_req_duration{{name:take,taken:{k}k}}'
        cells.append(f"{m[key]['med']:7.1f}" if key in m else '      -')
    rows.append(f"{s:16} " + ' '.join(cells))
table('Episode 7: take p50 (ms), by jobs already taken (one consumer, 5,000 jobs)',
      f"{'strategy':16} " + ' '.join(f"{f'{k}k-{k+1}k':>7}" for k in range(5)), rows)

rows = []
for vus in (1, 4):
    for s in ('unlogged-batch', 'token-aware'):
        m = summary(f'load-{vus}-{s}'); p50, p99 = lat(m, 'load')
        loaded = m.get('rows_loaded', {}).get('count', 0)
        warned = m.get('requests_warned', {}).get('count', 0)
        rows.append(f"{vus:>7} {s:15} {loaded / seconds:9.0f} {p50:9.0f} {p99:9.0f} {warned:9.0f}")
table('Episode 8b: load a 10,000-ticket venue',
      f"{'loaders':>7} {'strategy':15} {'rows/s':>9} {'p50 ms':>9} {'p99 ms':>9} {'warnings':>9}", rows)

rows = []
for age in (10, 40, 160):
    for s in ('channel-partition', 'channel-bucket'):
        m = summary(f'channels-{age}-{s}'); p50, p99 = lat(m, 'latest')
        largest = int((out / f'channels-{age}-{s}.txt').read_text().strip() or 0)
        rows.append(f"{age:>5} {s:18} {done(m) / seconds:9.0f} {p50:8.1f} {p99:8.1f} {largest / 1024:14.0f}")
table('Episode 9: latest page of 50 (8 users); largest partition in the table so far',
      f"{'days':>5} {'strategy':18} {'pages/s':>9} {'p50 ms':>8} {'p99 ms':>8} {'largest KiB':>14}", rows)
PY
