#!/usr/bin/env bash
# k3d only. The NetworkPolicies, tried from inside the real pods with an ephemeral container (their images have no shell), and from
# a pod of nobody's. Addresses are the Services' own, looked up from outside: a name that doesn't resolve isn't proof.
# A closed door proves something only if the address is right and somebody is behind it. So every caller also opens something, and
# every address that anybody is refused is opened by somebody who may (checked at the end). A cache may open nothing but itself.
#   exploratory/k3d-network-policy.sh        # afterwards the probes' ephemeral containers stay in the pods, ended
set -euo pipefail
kc() { kubectl --context k3d-showcase -n showcase-uber "$@"; }
image=$(kc get pod uber-pg-1 -o jsonpath='{.spec.containers[0].image}')      # on the node already, not root, has bash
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
            postgres-status) host="$(kc get pod uber-pg-1 -o jsonpath='{.status.podIP}'):8000" ;;   # no Service has it
            temporal-history) host="$(kc get pod -l app.kubernetes.io/name=temporal,app.kubernetes.io/component=history -o jsonpath='{.items[0].status.podIP}'):7234" ;;
            jaeger) host="$(kubectl --context k3d-showcase -n observability get service jaeger -o jsonpath='{.spec.clusterIP}'):4318" ;;
            *) host="$(ip "${t%:*}"):${t#*:}" ;;
        esac
        script+="if timeout 3 bash -c '</dev/tcp/${host%:*}/${host#*:}' 2>/dev/null; then r=open; else r=blocked; fi; echo \"\$r $want $caller -> $t\"; "
    done
    if [[ $caller = nobody* ]]; then           # a pod of its own: in this namespace, or in another one
        local ns=showcase-uber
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
            temporal-*) label="app.kubernetes.io/name=temporal,app.kubernetes.io/component=${caller#temporal-}" ;;
            valkey-*) label="app.kubernetes.io/instance=$caller" ;;
        esac
        pod=$(kc get pods -l "$label" \
            -o go-template='{{range .items}}{{if not .metadata.deletionTimestamp}}{{.metadata.name}}{{"\n"}}{{end}}{{end}}' | head -1)
        kc debug "$pod" --image="$image" --profile=restricted -c "$name" -- bash -c "$script" >/dev/null 2>&1
        kc wait pod "$pod" --for=jsonpath="{.status.ephemeralContainerStatuses[?(@.name==\"$name\")].state.terminated.reason}"=Completed --timeout=90s >/dev/null
        kc logs "$pod" -c "$name" >"$results/$caller"
    fi
}

PG=uber-pg-rw:5432 KAFKA=uber-kafka-bootstrap:9092 T=temporal-frontend:7233 UI=temporal-web:8080
R=ride-service L=location-service M=matching-service C=city
V1=valkey-1:6379 V2=valkey-2:6379 V3=valkey-3:6379
try gateway  open $R:8080 $R:8081 $L:8080 $L:8081 $M:8081 $C:8080 $C:8081 jaeger dns \
             blocked $PG $KAFKA $V1 $T $UI api-server internet &
try $R       open $L:8080 $C:8080 $PG $KAFKA jaeger dns \
             blocked gateway:8080 $L:8081 $M:8081 $V1 $T api-server internet &
try $L       open $KAFKA $V1 $V2 $V3 jaeger dns \
             blocked gateway:8080 $R:8080 $M:8081 $C:8080 $PG $T api-server internet &
try $M       open $R:8080 $L:8080 $C:8080 $KAFKA $T jaeger dns \
             blocked gateway:8080 $R:8081 $PG $V1 $V2 $V3 temporal-history $UI api-server internet &
# The stand-in calls the public API, as anybody's phone does. Nothing else of Kerbline, and no store.
try $C       open gateway:8080 jaeger dns \
             blocked gateway:8081 $R:8080 $L:8080 $M:8081 $PG $KAFKA $V1 $V2 $V3 $T api-server internet &
try temporal-frontend    open $PG temporal-history dns \
             blocked gateway:8080 $R:8080 $KAFKA $V1 $UI api-server internet &
try temporal-web         open $T dns \
             blocked $PG temporal-history gateway:8080 $R:8080 api-server internet &
try temporal-admintools  open $T dns \
             blocked $PG temporal-history gateway:8080 api-server internet &
# The stores call nobody, but for the Kubernetes API, which their operators' parts need. (postgresql, kafka: their pods' name labels)
try postgresql  open api-server \
             blocked gateway:8080 $R:8080 $KAFKA $V1 $T jaeger dns internet &
try kafka    open api-server dns \
             blocked gateway:8080 $R:8080 $PG $V1 $T jaeger internet &
try valkey-1 open itself blocked $V2 $PG gateway:8080 dns api-server internet &
try nobody   open internet jaeger dns api-server \
             blocked gateway:8080 gateway:8081 $R:8080 $R:8081 $L:8080 $L:8081 $M:8081 $C:8080 $C:8081 $PG postgres-status $KAFKA $V1 $V2 $V3 $T temporal-history $UI &
# From the operator's namespace: Postgres and its status only.
try nobody-in-cnpg-system   open $PG postgres-status \
             blocked gateway:8080 $R:8080 $KAFKA $V1 $T &
broken=0
for job in $(jobs -p); do wait "$job" || broken=$((broken + 1)); done

# The gateway's actuator is for nobody in the cluster but the node itself, whose API server passes this on.
pod=$(kc get pods -l app.kubernetes.io/name=gateway -o jsonpath='{.items[0].metadata.name}')
if kc get --raw "/api/v1/namespaces/showcase-uber/pods/$pod:8081/proxy/actuator/health/liveness" >/dev/null; then r=open; else r=blocked; fi
echo "$r open the API server -> gateway:8081" >"$results/node"
if curl -fsS --max-time 5 --resolve uber.localhost:38080:127.0.0.1 http://uber.localhost:38080/api/meta >/dev/null; then r=open; else r=blocked; fi
echo "$r open the Gateway -> gateway:8080" >>"$results/node"
if curl -fsS --max-time 5 --resolve temporal.localhost:38080:127.0.0.1 http://temporal.localhost:38080/healthz >/dev/null; then r=open; else r=blocked; fi
echo "$r open the Gateway -> $UI" >>"$results/node"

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
