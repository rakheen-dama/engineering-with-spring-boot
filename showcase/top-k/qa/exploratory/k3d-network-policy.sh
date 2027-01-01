#!/usr/bin/env bash
# k3d only. The NetworkPolicies, tried from inside the real pods with an ephemeral container (their images have no shell), and from
# a pod of nobody's. Addresses are the Services' own, looked up from outside: a name that doesn't resolve isn't proof.
# A closed door proves something only if the address is right and somebody is behind it. So every caller also opens something, and
# every address that anybody is refused is opened by somebody who may (checked at the end).
#   exploratory/k3d-network-policy.sh        # afterwards the probes' ephemeral containers stay in the pods, ended
set -euo pipefail
kc() { kubectl --context k3d-showcase -n showcase-top-k "$@"; }
image=$(kc get pod top-k-pg-1 -o jsonpath='{.spec.containers[0].image}')      # on the node already, not root, has bash
ip() { kc get service "$1" -o jsonpath='{.spec.clusterIP}'; }
results=$(mktemp -d)

# try <caller> <open|blocked> <service>:<port>...   (a second "open" or "blocked" changes what is expected from there on)
try() {
    local caller=$1 want="" script="" pod name="netcheck-$RANDOM" host; shift
    for t in "$@"; do
        case $t in
            open | blocked) want=$t; continue ;;
            internet) host=1.1.1.1:443 ;;
            api-server) host="$(kubectl --context k3d-showcase -n default get service kubernetes -o jsonpath='{.spec.clusterIP}'):443" ;;
            dns) host="$(kubectl --context k3d-showcase -n kube-system get service kube-dns -o jsonpath='{.spec.clusterIP}'):53" ;;
            postgres-status) host="$(kc get pod top-k-pg-1 -o jsonpath='{.status.podIP}'):8000" ;;   # no Service has it
            *-itself) host="127.0.0.1:$([ "$t" = kafka-itself ] && echo 9092 || echo 6379)" ;;     # the probe works in that pod
            jaeger) host="$(kubectl --context k3d-showcase -n observability get service jaeger -o jsonpath='{.spec.clusterIP}'):4318" ;;
            *) host="$(ip "${t%:*}"):${t#*:}" ;;
        esac
        script+="if timeout 3 bash -c '</dev/tcp/${host%:*}/${host#*:}' 2>/dev/null; then r=open; else r=blocked; fi; echo \"\$r $want $caller -> $t\"; "
    done
    if [[ $caller = nobody* ]]; then           # a pod of its own: in this namespace, or in another one
        local ns=showcase-top-k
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
        pod=$(kc get pods -l "app.kubernetes.io/name=$caller" \
            -o go-template='{{range .items}}{{if not .metadata.deletionTimestamp}}{{.metadata.name}}{{"\n"}}{{end}}{{end}}' | head -1)
        kc debug "$pod" --image="$image" --profile=restricted -c "$name" -- bash -c "$script" >/dev/null 2>&1
        kc wait pod "$pod" --for=jsonpath="{.status.ephemeralContainerStatuses[?(@.name==\"$name\")].state.terminated.reason}"=Completed --timeout=90s >/dev/null
        kc logs "$pod" -c "$name" >"$results/$caller"
    fi
}

PG=top-k-pg-rw:5432 KAFKA=kafka:9092 VALKEY=valkey:6379
I=loan-ingest C=loan-counter T=top-titles D=desks
try gateway  open $I:8080 $I:8081 $T:8080 $T:8081 $D:8080 $D:8081 $C:8081 jaeger dns \
             blocked $C:8080 $PG $KAFKA $VALKEY api-server internet &
try $I       open $KAFKA jaeger dns \
             blocked gateway:8080 $C:8081 $T:8080 $D:8080 $PG $VALKEY api-server internet &
try $C       open $PG $KAFKA jaeger dns \
             blocked gateway:8080 $I:8080 $T:8080 $D:8080 $VALKEY postgres-status api-server internet &
try $T       open $KAFKA $VALKEY jaeger dns \
             blocked gateway:8080 $I:8080 $C:8081 $D:8080 $PG api-server internet &
# The stand-in hands loans in as any desk does, and has a database of its own on the server. Nothing else of Dueslip.
try $D       open gateway:8080 $PG jaeger dns \
             blocked gateway:8081 $I:8080 $C:8081 $T:8080 $KAFKA $VALKEY api-server internet &
# The stores call nobody, but for the Kubernetes API, which CloudNativePG's part in Postgres' pod needs. (postgresql: that pod's name label)
try postgresql  open api-server \
             blocked gateway:8080 $I:8080 $KAFKA $VALKEY jaeger dns internet &
try kafka    open kafka-itself \
             blocked gateway:8080 $I:8080 $PG $VALKEY jaeger dns api-server internet &
try valkey   open valkey-itself \
             blocked gateway:8080 $T:8080 $PG $KAFKA jaeger dns api-server internet &
try nobody   open internet jaeger dns api-server \
             blocked gateway:8080 gateway:8081 $I:8080 $I:8081 $C:8080 $C:8081 $T:8080 $T:8081 $D:8080 $D:8081 $PG postgres-status $KAFKA $VALKEY &
# From the operator's namespace: Postgres and its status only.
try nobody-in-cnpg-system   open $PG postgres-status \
             blocked gateway:8080 $I:8080 $C:8081 $T:8080 $D:8080 $KAFKA $VALKEY &
broken=0
for job in $(jobs -p); do wait "$job" || broken=$((broken + 1)); done

# The gateway's actuator is for nobody in the cluster but the node itself, whose API server passes this on.
pod=$(kc get pods -l app.kubernetes.io/name=gateway -o jsonpath='{.items[0].metadata.name}')
if kc get --raw "/api/v1/namespaces/showcase-top-k/pods/$pod:8081/proxy/actuator/health/liveness" >/dev/null; then r=open; else r=blocked; fi
echo "$r open the API server -> gateway:8081" >"$results/node"
# Nor does anybody call loan-counter. It has no page there, so its own "not found" is the answer that shows somebody is behind that address.
said=$(kc get --raw "/api/v1/namespaces/showcase-top-k/services/loan-counter:8080/proxy/" 2>&1 || true)
case $said in *NotFound* | *"could not find the requested resource"*) r=open ;; *) r=blocked ;; esac
echo "$r open the API server -> loan-counter:8080" >>"$results/node"
if curl -fsS --max-time 5 --resolve top-k.localhost:38080:127.0.0.1 http://top-k.localhost:38080/api/meta >/dev/null; then r=open; else r=blocked; fi
echo "$r open the Gateway -> gateway:8080" >>"$results/node"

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
