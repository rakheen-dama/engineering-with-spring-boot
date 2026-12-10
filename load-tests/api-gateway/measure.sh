#!/usr/bin/env bash
# Runs every k6 script against its strategies and keeps the summaries under results/.
#
#   ./gradlew :key-technologies:api-gateway:bootRun      # in another terminal: gateway on 8080, compose up
#   load-tests/api-gateway/measure.sh
#   DURATION=60s load-tests/api-gateway/measure.sh
#
# The rate-limit runs and the TARGET=lb cache runs need a second gateway behind nginx: this script starts
# one from the boot jar on 8081 (in front of the backends bootRun started) and stops it at the end.
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-30s}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 30s, 2m, 1h or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log

# The second gateway runs from the jar, so it needs a Java 25 runtime (Gradle may run on an older one).
JAVA=${JAVA:-java}
java_version=$("$JAVA" -XshowSettings:properties -version 2>&1 | awk -F'= ' '/java.specification.version/ {print $2}' || true)
(( ${java_version%%.*} >= 25 )) 2>/dev/null || { echo "Set JAVA to a Java 25+ executable ('$JAVA' is ${java_version:-unknown})" >&2; exit 1; }

JAR=../../key-technologies/api-gateway/build/libs/api-gateway.jar
../../gradlew -q -p ../.. :key-technologies:api-gateway:bootJar
uris=$(curl -sf http://localhost:8080/backends | python3 -c '
import json, sys
print(" ".join("--ewsb.backends.uris.%s=%s" % (k, v["uri"]) for k, v in json.load(sys.stdin).items()))')
# shellcheck disable=SC2086
"$JAVA" -jar "$JAR" --server.port=8081 --ewsb.backends.start=false $uris > "$OUT/second-gateway.out" 2>&1 &
SECOND=$!
trap 'kill $SECOND 2>/dev/null || true' EXIT
until curl -sf -o /dev/null http://localhost:8081/backends; do sleep 0.5; done

run() { # script strategy [extra k6 args...]
  local script=$1 strategy=$2; shift 2
  local name="${script%.js}-$strategy${BYPASS:+-bypass}${TARGET:+-$TARGET}"
  echo "== $name"
  k6 run -q -e STRATEGY="$strategy" -e DURATION="$DURATION" "$@" --summary-export "$OUT/$name.json" "$script" > "$OUT/$name.log" 2>&1
  grep -E "$strategy.*received" "$OUT/$name.log" | sed 's/.*msg="\(.*\)".*/   \1/' || true
}

for s in direct gateway; do run hop.js "$s"; done
for s in local-bucket redis-per-client; do run rate-limit.js "$s"; done
run cache.js cache-public
BYPASS=1 run cache.js cache-public -e BYPASS=1
for s in local-cache shared-cache coalesced; do TARGET=lb run cache.js "$s" -e TARGET=lb; done

python3 - "$OUT" <<'PY'
import json, pathlib, sys
out = pathlib.Path(sys.argv[1])
print(f"{'run':30} {'req/s':>8} {'p50 ms':>8} {'p99 ms':>8}  extra")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    extra = ''
    if 'allowed' in m:
        extra = f"allowed: {m['allowed']['count']}, refused: {m.get('refused', {}).get('count', 0)}"
    print(f"{f.stem:30} {m['http_reqs']['rate']:8.1f} {d['med']:8.2f} {d['p(99)']:8.2f}  {extra}")
PY
