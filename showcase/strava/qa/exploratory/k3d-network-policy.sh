#!/usr/bin/env bash
# The NetworkPolicies on k3d, tried from inside the real pods with an ephemeral container (their images have no shell),
# and from a pod of nobody's. Every caller also tries something it must reach, so that a probe that doesn't work can't
# pass for a closed door. Addresses are the Services' own, looked up from outside: a name that doesn't resolve isn't proof.
#   exploratory/k3d-network-policy.sh        # afterwards the probes' ephemeral containers stay in the pods, ended
set -euo pipefail
kc() { kubectl --context k3d-showcase -n showcase-strava "$@"; }
image=$(kc get pod strava-pg-1 -o jsonpath='{.spec.containers[0].image}')      # on the node already, not root, has bash
ip() { kc get service "$1" -o jsonpath='{.spec.clusterIP}'; }
results=$(mktemp -d)

# try <caller> <open|blocked> <service>:<port>...   (a second "open" or "blocked" changes what is expected from there on)
try() {
    local caller=$1 want="" script="" pod name="netcheck-$RANDOM" host; shift
    for t in "$@"; do
        case $t in
            open | blocked) want=$t; continue ;;
            internet) host=1.1.1.1:443 ;;
            internet-odd-port) host=1.1.1.1:853 ;;
            *) host="$(ip "${t%:*}"):${t#*:}" ;;
        esac
        script+="if timeout 3 bash -c '</dev/tcp/${host%:*}/${host#*:}' 2>/dev/null; then r=open; else r=blocked; fi; echo \"\$r $want $caller -> $t\"; "
    done
    if [ "$caller" = nobody ]; then
        pod=$name
        kc run "$pod" --image="$image" --restart=Never --labels=app=netcheck --command -- bash -c "$script" >/dev/null
        kc wait "pod/$pod" --for=jsonpath='{.status.phase}'=Succeeded --timeout=90s >/dev/null
        kc logs "$pod" >"$results/$caller"
        kc delete pod "$pod" --wait=false >/dev/null
    else
        # not one that is on its way out, after a rollout or a scale-down
        pod=$(kc get pods -l "app.kubernetes.io/name=$caller" \
            -o go-template='{{range .items}}{{if not .metadata.deletionTimestamp}}{{.metadata.name}}{{"\n"}}{{end}}{{end}}' | head -1)
        kc debug "$pod" --image="$image" --profile=restricted -c "$name" -- bash -c "$script" >/dev/null 2>&1
        kc wait pod "$pod" --for=jsonpath="{.status.ephemeralContainerStatuses[?(@.name==\"$name\")].state.terminated.reason}"=Completed --timeout=90s >/dev/null
        kc logs "$pod" -c "$name" >"$results/$caller"
    fi
}

KAFKA=strava-kafka-bootstrap:9092 PG=strava-pg-rw:5432
# No service calls another: they meet in Kafka. The companions are like any phone: the gateway, and nothing behind it.
try gateway             open activity-service:8080 activity-service:8081 live-service:8080 leaderboard-service:8080 companions:8080 companions:8081 \
                        blocked $PG $KAFKA valkey:6379 rustfs:9000 internet &
try activity-service    open $PG $KAFKA rustfs:9000 \
                        blocked valkey:6379 live-service:8080 leaderboard-service:8080 gateway:8080 companions:8080 internet &
try live-service        open $KAFKA valkey:6379 \
                        blocked $PG rustfs:9000 activity-service:8080 leaderboard-service:8080 gateway:8080 internet &
try leaderboard-service open $PG $KAFKA valkey:6379 \
                        blocked rustfs:9000 activity-service:8080 live-service:8080 gateway:8080 internet &
try companions          open gateway:8080 \
                        blocked gateway:8081 activity-service:8080 live-service:8080 leaderboard-service:8080 $PG $KAFKA valkey:6379 rustfs:9000 internet &
try nobody              open internet \
                        blocked gateway:8080 activity-service:8080 live-service:8080 leaderboard-service:8080 companions:8080 $PG $KAFKA valkey:6379 rustfs:9000 &
broken=0
for job in $(jobs -p); do wait "$job" || broken=$((broken + 1)); done

fail=0 n=0
for caller in gateway activity-service live-service leaderboard-service companions nobody; do
    while read -r got want what; do
        n=$((n + 1))
        if [ "$got" = "$want" ]; then echo "ok   $what: $got"; else echo "FAIL $what: $got, expected $want"; fail=$((fail + 1)); fi
    done <"$results/$caller"
done
echo
echo "$n checks, $fail failed, $broken callers without a result (in $results)"
[ "$fail" = 0 ] && [ "$broken" = 0 ]
