#!/usr/bin/env bash
# k3d only: two pods of each of Fellmark's services, as production runs them, and one of each pair is killed (SIGKILL) while phones save, share
# and follow. load/crowd.ts then holds every ride, point by point, and every board against what was saved. Afterwards one pod each again.
#   exploratory/k3d-two-pods.sh [phones=20] [seconds=45]
# The gateway is apart: without it the cluster's own Gateway answers, or nobody. Fails if either run does. A 503 without a code would be the cluster's
# Gateway's: look at the books in the output then.
set -uo pipefail
cd "$(dirname "$0")/.."
export QA_ENV=k3d QA_LOGS=no
kc() { kubectl --context k3d-showcase -n showcase-strava "$@"; }
all="gateway activity-service live-service leaderboard-service"
scale() {
    local bad=0            # all of them are tried, also when it puts them back
    for s in $all; do kc scale "deployment/$s" --replicas="$1" >/dev/null || bad=1; done
    for s in $all; do kc rollout status "deployment/$s" --timeout=180s >/dev/null || bad=1; done
    return $bad
}
answered() {   # requests each pod has answered, by its own metrics
    for s in $all; do
        for p in $(kc get pods -l "app.kubernetes.io/name=$s" -o name); do
            echo "$s ${p##*-}: $(kc get --raw "/api/v1/namespaces/showcase-strava/pods/${p#pod/}:8081/proxy/actuator/prometheus" | awk '/^http_server_requests_seconds_count/ { n += $NF } END { print n + 0 }') requests"
        done
    done
}
trap 'scale 1' EXIT
scale 2 || { echo "not two pods of every service: nothing tested" >&2; exit 2; }
node load/crowd.ts "${1:-20}" "${2:-45}" activity-service:2,live-service:2,leaderboard-service:2 10; three=$?
answered
echo "── the gateway"
node load/crowd.ts "${1:-20}" "${2:-45}" gateway:2 10; gateway=$?
echo "three services: exit $three, the gateway: exit $gateway"
[ $three = 0 ] && [ $gateway = 0 ]
