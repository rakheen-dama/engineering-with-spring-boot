#!/usr/bin/env bash
# Measures the YouTube design (system-designs/youtube) and prints Markdown tables:
#   sweeps   the system-tests' measurement sweeps (in-JVM, Testcontainers): player stalls against bandwidth
#            (episode 3), time to READY against transcode slots (episode 4), bytes sent against where an upload
#            drops (episode 5); tables also in system-designs/youtube/system-tests/build/measurements/
#   views    k6: views of one popular video per video.cache.mode, with Postgres reads (episode 7)
#   viewers  k6: viewers of one new video per video.playback.mode, with origin requests (episode 8)
#   progress k6: viewers reporting their position per video.progress.store, with Postgres rows and WAL (episode 9)
#
# views and viewers need the whole system in compose, with its images built:
#   ./gradlew -p system-designs/youtube bootBuildImage bootJar
#   docker compose -f system-designs/youtube/compose.yaml --profile app up -d --build
#   load-tests/youtube/measure.sh                 # all four (about 20 minutes)
#   load-tests/youtube/measure.sh views viewers   # some
# Stop compose before `sweeps` if you care about its timings (the processing sweep times ffmpeg). Note the hardware
# in the README next to the numbers. Needs k6, ffmpeg and Docker.
set -euo pipefail
cd "$(dirname "$0")"
RUN="${OUT:-results}/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RUN"
which=("$@")
[ ${#which[@]} -eq 0 ] && which=(sweeps views viewers progress)
k6_runs=()
for w in "${which[@]}"; do
  case "$w" in
    sweeps) (cd ../.. && ./gradlew -q :system-designs:youtube:system-tests:measure >/dev/null)
            cat ../../system-designs/youtube/system-tests/build/measurements/*.md ;;
    views|viewers|progress) k6_runs+=("$w") ;;
    *) echo "unknown: $w (sweeps | views | viewers | progress)"; exit 2 ;;
  esac
done
if [ ${#k6_runs[@]} -gt 0 ]; then
  # A 30 s camcorder upload: 15 segments per rung.
  ffmpeg -hide_banner -loglevel error -y -f lavfi -i testsrc2=size=640x360:rate=25:duration=30 \
    -f lavfi -i sine=frequency=440:duration=30 -c:v mpeg4 -b:v 2000k -g 50 -c:a libmp3lame -shortest "$RUN/upload.avi"
  echo "k6 summaries: $RUN"
  python3 measure.py "$RUN" "${k6_runs[@]}"
fi
