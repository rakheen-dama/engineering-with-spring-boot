#!/usr/bin/env bash
# k3d only. The NetworkPolicies, tried from inside the real pods with an ephemeral container (their images have no shell), and from
# a pod of nobody's. Addresses are the Services' own, looked up from outside: a name that doesn't resolve isn't proof.
# A closed door proves something only if the address is right and somebody is behind it. So every caller also opens something, and
# every address that anybody is refused is opened by somebody who may (checked at the end). The cache may open nothing but itself; the relay
# is open to storage alone, by the address of the pod that both are in.
#   exploratory/k3d-network-policy.sh        # afterwards the probes' ephemeral containers stay in the pods, ended
set -euo pipefail
kc() { kubectl --context k3d-showcase -n showcase-youtube "$@"; }
image=$(kc get pod youtube-pg-1 -o jsonpath='{.spec.containers[0].image}')      # on the node already, not root, has bash
ip() { kc get service "$1" -o jsonpath='{.spec.clusterIP}'; }
results=$(mktemp -d)

# try <caller> <open|blocked> <service>:<port>...   (a second "open" or "blocked" changes what is expected from there on)
try() {
    local caller=$1 want="" script="" pod name="netcheck-$RANDOM" host; shift
    for t in "$@"; do
        case $t in
            open | blocked) want=$t; continue ;;
            internet) host=1.1.1.1:443 ;;
            itself) host=127.0.0.1:6379 ;;
            api-server) host="$(kubectl --context k3d-showcase -n default get service kubernetes -o jsonpath='{.spec.clusterIP}'):443" ;;
            dns) host="$(kubectl --context k3d-showcase -n kube-system get service kube-dns -o jsonpath='{.spec.clusterIP}'):53" ;;
            postgres-status) host="$(kc get pod youtube-pg-1 -o jsonpath='{.status.podIP}'):8000" ;;   # no Service has it
            relay) host="$(kc get pod -l app.kubernetes.io/name=rustfs -o jsonpath='{.items[0].status.podIP}'):8080" ;;
            temporal-history) host="$(kc get pod -l app.kubernetes.io/name=temporal,app.kubernetes.io/component=history -o jsonpath='{.items[0].status.podIP}'):7234" ;;
            jaeger) host="$(kubectl --context k3d-showcase -n observability get service jaeger -o jsonpath='{.spec.clusterIP}'):4318" ;;
            *) host="$(ip "${t%:*}"):${t#*:}" ;;
        esac
        script+="if timeout 3 bash -c '</dev/tcp/${host%:*}/${host#*:}' 2>/dev/null; then r=open; else r=blocked; fi; echo \"\$r $want $caller -> $t\"; "
    done
    if [[ $caller = nobody* ]]; then           # a pod of its own: in this namespace, or in another one
        local ns=showcase-youtube
        [ "$caller" = nobody-in-cnpg-system ] && ns=cnpg-system
        pod=$name
        local there=(kubectl --context k3d-showcase -n "$ns")
        "${there[@]}" run "$pod" --image="$image" --restart=Never --labels=app=netcheck --override-type=strategic \
            --overrides="{\"spec\":{\"containers\":[{\"name\":\"$pod\",\"resources\":{\"limits\":{\"memory\":\"64Mi\"}}}]}}" --command -- bash -c "$script" >/dev/null
        "${there[@]}" wait "pod/$pod" --for=jsonpath='{.status.phase}'=Succeeded --timeout=90s >/dev/null
        "${there[@]}" logs "$pod" >"$results/$caller"
        "${there[@]}" delete pod "$pod" --wait=false >/dev/null
    else
        # not one that is on its way out, after a rollout or a scale-down
        local label="app.kubernetes.io/name=$caller"
        case $caller in
            *-pg) label="cnpg.io/cluster=$caller" ;;
            temporal-*) label="app.kubernetes.io/name=temporal,app.kubernetes.io/component=${caller#temporal-}" ;;
        esac
        pod=$(kc get pods -l "$label" \
            -o go-template='{{range .items}}{{if not .metadata.deletionTimestamp}}{{.metadata.name}}{{"\n"}}{{end}}{{end}}' | head -1)
        kc debug "$pod" --image="$image" --profile=restricted -c "$name" -- bash -c "$script" >/dev/null 2>&1
        kc wait pod "$pod" --for=jsonpath="{.status.ephemeralContainerStatuses[?(@.name==\"$name\")].state.terminated.reason}"=Completed --timeout=90s >/dev/null
        kc logs "$pod" -c "$name" >"$results/$caller"
    fi
}

PG=youtube-pg-rw:5432 TPG=temporal-pg-rw:5432 C=valkey:6379 S=rustfs:9000 T=temporal-frontend:7233 UI=temporal-web:8080
G=gateway V=video-service P=processing-service E=edge
try $G       open $V:8080 $V:8081 $P:8080 $P:8081 jaeger dns \
             blocked $PG $TPG $C $S relay $T $UI $E:8080 $E:8081 api-server internet &
try $V       open $PG $C $S jaeger dns \
             blocked $G:8080 $G:8081 $P:8080 $P:8081 $TPG relay $T $UI $E:8080 api-server internet &
# Where ffmpeg opens strangers' files: storage, Temporal, video-service's API, and nothing else.
try $P       open $S $T $V:8080 jaeger dns \
             blocked $PG $TPG $C $G:8080 $G:8081 $V:8081 $E:8080 $E:8081 relay temporal-history $UI api-server internet &
try $E       open $S dns \
             blocked $PG $C $G:8080 $V:8080 $P:8080 relay $T jaeger api-server internet &
# The stores call nobody, but for the Kubernetes API (CloudNativePG's part in Postgres' pod) and processing-service (the event relay in
# storage's pod).
try rustfs   open relay $P:8080 dns \
             blocked $P:8081 $V:8080 $G:8080 $PG $C $T jaeger api-server internet &
try youtube-pg   open api-server blocked $TPG $S $C $V:8080 $G:8080 $T jaeger dns internet &
try temporal-pg  open api-server blocked $PG $S $C $V:8080 $G:8080 $T jaeger dns internet &
try valkey       open itself blocked $PG $S $V:8080 $G:8080 dns api-server internet &
try temporal-frontend    open $TPG temporal-history dns blocked $PG $S $C $V:8080 $P:8080 $UI api-server internet &
try temporal-history     open $TPG dns blocked $PG $S $C $V:8080 $P:8080 $UI api-server internet &
try temporal-admintools  open $T dns blocked $TPG temporal-history $P:8080 api-server internet &
try nobody   open internet jaeger dns api-server \
             blocked $G:8080 $G:8081 $V:8080 $V:8081 $P:8080 $P:8081 $E:8080 $E:8081 $PG postgres-status $TPG $C $S relay $T temporal-history $UI &
# From the operator's namespace: Postgres and its status only.
try nobody-in-cnpg-system   open $PG $TPG postgres-status \
             blocked $G:8080 $V:8080 $P:8080 $C $S $T &
broken=0
for job in $(jobs -p); do wait "$job" || broken=$((broken + 1)); done

# The node itself may reach every pod; its API server passes this on. Then the three ways in, through the Gateway.
asked() {    # <what> <command>...
    local what=$1 r=blocked; shift
    if "$@" >/dev/null 2>&1; then r=open; fi
    echo "$r open $what" >>"$results/node"
}
pod() { kc get pods -l "app.kubernetes.io/name=$1" -o jsonpath='{.items[0].metadata.name}'; }
through() { [ "$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 --resolve "$1:38080:127.0.0.1" "http://$1:38080$2")" = "$3" ]; }
asked "the API server -> $G:8081" kc get --raw "/api/v1/namespaces/showcase-youtube/pods/$(pod gateway):8081/proxy/actuator/health/liveness"
asked "the Gateway -> $G:8080" through youtube.localhost /api/meta 200
# A well-formed address with a wrong token: 403 is the edge's own "no". (A 404 would also be Envoy's, if the route weren't there.)
asked "the Gateway -> $E:8080" through watch.youtube.localhost /v/AAAAAAAAAAAAAAAAAAAAAA/9999999999/00000000-0000-0000-0000-000000000000/master.m3u8 403
asked "the Gateway -> $E:8081" through upload.youtube.localhost /nothing 403
asked "the Gateway -> $UI" through temporal.localhost /healthz 200
fail=0 n=0
while read -r got want what; do
    n=$((n + 1))
    if [ "$got" = "$want" ]; then echo "ok   $what: $got"; else echo "FAIL $what: $got, expected $want"; fail=$((fail + 1)); fi
done < <(cat "$results"/*)
while read -r target; do
    grep -qE "^open open .* -> $target\$" <(cat "$results"/*) || { echo "FAIL nobody reached $target: that it is closed proves nothing"; fail=$((fail + 1)); }
done < <(cat "$results"/* | awk '$2 == "blocked" { print $NF }' | sort -u)
echo
echo "$n checks, $fail failed, $broken callers without a result (in $results)"
[ "$fail" = 0 ] && [ "$broken" = 0 ]
