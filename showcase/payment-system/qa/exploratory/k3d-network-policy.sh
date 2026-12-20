#!/usr/bin/env bash
# The NetworkPolicies on k3d, tried from inside the real pods with an ephemeral container (their images have no shell),
# and from a pod of nobody's. Every caller also tries something it must reach, so that a probe that doesn't work can't
# pass for a closed door. Addresses are the Services' own, looked up from outside: a name that doesn't resolve isn't proof.
#   exploratory/k3d-network-policy.sh        # afterwards the probes' ephemeral containers stay in the pods, ended
set -euo pipefail
kc() { kubectl --context k3d-showcase -n showcase-payment-system "$@"; }
image=$(kc get pod payments-pg-1 -o jsonpath='{.spec.containers[0].image}')      # on the node already, not root, has bash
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

KAFKA=payment-system-kafka-bootstrap:9092
try gateway                open payment-service:8080 card-vault:8080 card-vault:8081 valkey:6379 demo-shop:8080 \
                           blocked payments-pg-rw:5432 vault-pg-rw:5432 $KAFKA connect:8083 internet &
try payment-service        open card-vault:8080 connect:8083 payments-pg-rw:5432 $KAFKA \
                           blocked card-vault:8081 vault-pg-rw:5432 valkey:6379 card-network:8080 gateway:8080 internet &
try card-vault             open vault-pg-rw:5432 card-network:8080 \
                           blocked payments-pg-rw:5432 $KAFKA valkey:6379 gateway:8080 payment-service:8080 connect:8083 internet &
try reconciliation-service open payment-service:8080 card-network:8080 payments-pg-rw:5432 $KAFKA \
                           blocked card-vault:8080 vault-pg-rw:5432 valkey:6379 connect:8083 internet &
try webhook-service        open demo-shop:8080 payments-pg-rw:5432 $KAFKA internet internet-odd-port \
                           blocked demo-shop:8081 card-vault:8080 vault-pg-rw:5432 valkey:6379 connect:8083 payment-service:8080 &
try connect                open payments-pg-rw:5432 $KAFKA \
                           blocked card-vault:8080 vault-pg-rw:5432 valkey:6379 payment-service:8080 internet &
try card-network           open payments-pg-rw:5432 \
                           blocked card-vault:8080 vault-pg-rw:5432 $KAFKA valkey:6379 internet &
try demo-shop              open gateway:8080 payments-pg-rw:5432 \
                           blocked gateway:8081 card-vault:8080 vault-pg-rw:5432 payment-service:8080 $KAFKA valkey:6379 connect:8083 internet &
try nobody                 open internet \
                           blocked gateway:8080 card-vault:8080 payment-service:8080 payments-pg-rw:5432 vault-pg-rw:5432 $KAFKA valkey:6379 connect:8083 &
broken=0
for job in $(jobs -p); do wait "$job" || broken=$((broken + 1)); done

fail=0 n=0
for caller in gateway payment-service card-vault reconciliation-service webhook-service connect card-network demo-shop nobody; do
    while read -r got want what; do
        n=$((n + 1))
        if [ "$got" = "$want" ]; then echo "ok   $what: $got"; else echo "FAIL $what: $got, expected $want"; fail=$((fail + 1)); fi
    done <"$results/$caller"
done
echo
echo "$n checks, $fail failed, $broken callers without a result (in $results)"
[ "$fail" = 0 ] && [ "$broken" = 0 ]
