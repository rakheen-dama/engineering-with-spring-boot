#!/usr/bin/env bash
# Exploratory (QA 2026-12-18, k3d): the NetworkPolicies, tried from inside the real crowd and app pods with an ephemeral
# container (the pods' own images have no shell). Expected: crowd reaches app:8080 and nothing of Postgres, the app's
# actuator or the internet; app reaches Postgres (the control: the address and the probe work).
set -euo pipefail
kc() { kubectl --context k3d-showcase -n showcase-contention "$@"; }
image=$(kc get pod contention-pg-1 -o jsonpath='{.spec.containers[0].image}')     # on the node already, not root, has bash
pg=$(kc get svc contention-pg-rw -o jsonpath='{.spec.clusterIP}'); pgpod=$(kc get pod contention-pg-1 -o jsonpath='{.status.podIP}')
app=$(kc get pods -l app.kubernetes.io/name=app -o jsonpath='{.items[0].status.podIP}'); fail=0
try() {    # try <service> <name:expected:host:port>...
    local svc=$1 pod c="netcheck-$RANDOM" script="" out; shift
    pod=$(kc get pods -l "app.kubernetes.io/name=$svc" -o jsonpath='{.items[-1:].metadata.name}')
    for t in "$@"; do IFS=: read -r name want host port <<<"$t"
        script+="if timeout 3 bash -c '</dev/tcp/$host/$port' 2>/dev/null; then r=open; else r=blocked; fi; echo \"\$r $want $svc -> $name\"; "; done
    kc debug "$pod" --image="$image" --profile=restricted -c "$c" -- bash -c "$script" >/dev/null 2>&1
    kc wait pod "$pod" --for=jsonpath="{.status.ephemeralContainerStatuses[?(@.name==\"$c\")].state.terminated.reason}"=Completed --timeout=60s >/dev/null
    out=$(kc logs "$pod" -c "$c")
    while read -r got want what; do if [[ $got == "$want" ]]; then echo "ok   $what: $got"; else echo "FAIL $what: $got, expected $want"; fail=1; fi; done <<<"$out"
}
try crowd "app:open:$app:8080" "app's actuator:blocked:$app:8081" "Postgres (service):blocked:$pg:5432" "Postgres (pod):blocked:$pgpod:5432" "the internet:blocked:1.1.1.1:443"
try app "Postgres (service):open:$pg:5432" "the internet:blocked:1.1.1.1:443"
exit $fail
