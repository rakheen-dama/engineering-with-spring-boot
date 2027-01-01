#!/usr/bin/env bash
# Kerbline on the local k3d cluster (showcase/k3d). The documented commands, as one script:
#   ./k3d.sh up [--replace] [--no-build]   platform if missing, images, data stores, app chart, wait, print the URLs
#   ./k3d.sh down                          uninstall the charts (the cluster stays; the data goes with them)
#   ./k3d.sh reset                         down, then delete the namespace (volumes and Secrets too)
#   ./k3d.sh status                        releases, pods, health
#
# One showcase app runs at a time (showcase/CLAUDE.md): `up` refuses while another app runs, locally (a compose
# project showcase-*) or on k3d (a release in another showcase-* namespace); --replace stops it first.
# Every command names the context k3d-showcase. Nothing is deployed anywhere else.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$HERE/../../.." && pwd)"
APP=uber
NS=showcase-$APP
CONTEXT=k3d-showcase
SERVICES="gateway ride-service location-service matching-service city"
CACHES="valkey-1 valkey-2 valkey-3"       # the three shards, each a release of the same chart
# The official Valkey chart (valkey-io/valkey-helm), checked 2026-12-20. It isn't in an OCI registry, so it is downloaded
# once, into a folder git ignores, and used only if it is the archive whose digest is written here.
VALKEY_CHART_VERSION=1.1.1
VALKEY_CHART_SHA256=89b798eca9e9aac3a7cd5e168bd4c79131210fbcffb10a8548f8ac46665bf106
URL=http://$APP.localhost:38080

say() { printf '\033[1m%s\033[0m\n' "$*"; }
die() { printf 'k3d.sh: %s\n' "$*" >&2; exit 1; }
kc() { kubectl --context "$CONTEXT" "$@"; }
hm() { helm --kube-context "$CONTEXT" "$@"; }

platform_ready() {
    k3d cluster list showcase >/dev/null 2>&1 || return 1
    hm list -n envoy-gateway-system -q 2>/dev/null | grep -qx eg || return 1
    hm list -n cnpg-system -q 2>/dev/null | grep -qx cnpg || return 1
    hm list -n strimzi-system -q 2>/dev/null | grep -qx strimzi
}

valkey_chart() {
    local file="$HERE/.charts/valkey-$VALKEY_CHART_VERSION.tgz"
    if [ ! -f "$file" ]; then
        mkdir -p "$HERE/.charts"
        curl -fsSL --max-time 60 -o "$file.part" \
            "https://github.com/valkey-io/valkey-helm/releases/download/valkey-$VALKEY_CHART_VERSION/valkey-$VALKEY_CHART_VERSION.tgz" \
            || die "can't download the Valkey chart"
        mv "$file.part" "$file"
    fi
    echo "$VALKEY_CHART_SHA256  $file" | shasum -a 256 -c - >/dev/null 2>&1 || die "not the expected Valkey chart: $file"
    echo "$file"
}

# A listing that fails stops the script: "can't tell" must never read as "nothing runs".
others_local() {
    local projects
    projects="$(docker compose ls --format json)" || die "can't tell which showcase app runs: docker compose ls failed"
    python3 -c 'import json,sys
for p in json.loads(sys.argv[1]):
    if p["Name"].startswith("showcase-") and "running" in p["Status"]: print("local", p["Name"])' "$projects"
}
others_on_k3d() {                        # the cluster must be up
    local releases
    releases="$(hm list -A -o json)" || die "can't tell which showcase app runs on $CONTEXT: helm list failed"
    python3 -c 'import json,sys
for r in json.loads(sys.argv[1]):
    if r["namespace"].startswith("showcase-") and r["namespace"] != sys.argv[2]: print("k3d", r["namespace"] + "/" + r["name"])' \
        "$releases" "$NS"
}

# make_way <replace: true|false> <what one of the two above printed>
make_way() {
    local replace=$1 others=$2 where what ns stopped=""
    [ -n "$others" ] || return 0
    $replace || die "another showcase app is running: $(echo "$others" | tr '\n' ' ')- stop it, or run: ./k3d.sh up --replace"
    while read -r where what; do
        case "$where" in
            local) say "Stopping $what"; docker compose -p "$what" down </dev/null ;;
            k3d)                         # by the app's own script, once: it knows the order (Kafka's topics before Kafka)
                ns="${what%%/*}"
                [ "$ns" = "$stopped" ] && continue
                stopped="$ns"
                say "Uninstalling $ns"
                "$REPO_ROOT/showcase/${ns#showcase-}/deploy/k3d.sh" down </dev/null || die "could not uninstall $ns" ;;
        esac
    done <<<"$others"
}

# Pods can be Ready before the Gateway has programmed a new route (a few seconds): poll, like run.sh.
wait_healthy() {
    local deadline=$((SECONDS + 120)) body=""
    while [ $SECONDS -lt $deadline ]; do
        body="$(curl -fsS --max-time 3 "$URL/api/system/health" 2>/dev/null || true)"
        case "$body" in *'"status":"UP"'*) return 0 ;; esac
        sleep 2
    done
    die "not healthy at $URL/api/system/health after 120 s: ${body:-no answer}"
}

cmd_up() {
    local replace=false build=true
    for arg in "$@"; do
        case "$arg" in
            --replace) replace=true ;;
            --no-build) build=false ;;
            *) die "unknown option $arg" ;;
        esac
    done
    docker info >/dev/null 2>&1 || die "Docker is not running"

    # Compose first: starting a stopped cluster brings back whatever app is still installed on it, beside the local one.
    local others
    others="$(others_local)" || exit 1
    make_way $replace "$others"
    if ! platform_ready; then "$REPO_ROOT/showcase/k3d/platform.sh" up; else k3d cluster start showcase >/dev/null; fi
    others="$(others_on_k3d)" || exit 1
    make_way $replace "$others"

    local valkey
    valkey="$(valkey_chart)" || exit 1

    if $build; then
        local tasks=()
        for s in $SERVICES; do tasks+=(":$APP:$s:bootBuildImage"); done
        say "Building images"
        (cd "$REPO_ROOT" && ./gradlew -p showcase "${tasks[@]}" -q)
    fi
    say "Importing images into k3d"
    local images=()
    for s in $SERVICES; do images+=("showcase-$APP/$s:latest"); done
    k3d image import -c showcase "${images[@]}" >/dev/null

    # The deploy marker, alone on its line: from here on this app's releases change (showcase/CLAUDE.md,
    # "templates/run.sh"). The dashboard reads it: a start that fails before it leaves a running app alone.
    echo "showcase:deploy-begins $APP k3d"
    say "Data stores ($APP-data: CloudNativePG, Strimzi; $CACHES)"
    hm upgrade --install $APP-data "$HERE/helm/$APP-data" -n "$NS" --create-namespace >/dev/null
    for c in $CACHES; do hm upgrade --install "$c" "$valkey" -n "$NS" -f "$HERE/values-valkey.yaml" >/dev/null; done
    kc -n "$NS" wait --for=condition=Ready cluster.postgresql.cnpg.io --all --timeout=300s >/dev/null
    kc -n "$NS" wait --for=jsonpath='{.status.applied}'=true database.postgresql.cnpg.io --all --timeout=120s >/dev/null
    say "Temporal (showcase/k3d/temporal.sh)"
    "$REPO_ROOT/showcase/k3d/temporal.sh" up "$NS" "$HERE/values-temporal.yaml"
    kc -n "$NS" wait --for=condition=Ready kafka.kafka.strimzi.io/$APP --timeout=300s >/dev/null
    kc -n "$NS" wait --for=condition=Ready kafkatopic.kafka.strimzi.io --all --timeout=120s >/dev/null
    for c in $CACHES; do kc -n "$NS" rollout status "deployment/$c" --timeout=120s >/dev/null; done

    say "Kerbline ($APP chart, values-local.yaml)"
    local existed=false
    hm status $APP -n "$NS" >/dev/null 2>&1 && existed=true
    hm upgrade --install $APP "$HERE/helm/$APP" -n "$NS" -f "$HERE/values-local.yaml" --wait --timeout 8m >/dev/null
    if $existed; then                    # same tag (latest), maybe another image, built here or before: restart to pick it up
        for s in $SERVICES; do kc -n "$NS" rollout restart "deployment/$s" >/dev/null; done
        for s in $SERVICES; do kc -n "$NS" rollout status "deployment/$s" --timeout=300s >/dev/null; done
    fi
    wait_healthy
    say "$APP is up on k3d"
    printf '  %-12s %s\n' Kerbline "$URL" "API docs" "$URL/swagger-ui.html" \
        Temporal http://temporal.localhost:38080 Jaeger http://jaeger.localhost:38080
}

# Uninstalls a release; one that isn't installed counts as done. Any other failure (the cluster unreachable, say)
# is reported, so `down` never claims a stop it didn't make.
uninstall() {
    local out
    if out="$(hm uninstall "$1" -n "$NS" --wait 2>&1)"; then
        return 0
    fi
    case "$out" in *"release: not found"*) return 0 ;; esac     # helm's own "not installed", nothing else
    printf 'k3d.sh: helm uninstall %s failed: %s\n' "$1" "$out" >&2
    return 1
}

cmd_down() {
    local failed=false
    uninstall $APP || failed=true              # the others are tried whatever became of it
    "$REPO_ROOT/showcase/k3d/temporal.sh" down "$NS" || failed=true      # the searches go with Postgres, below
    for c in $CACHES; do uninstall "$c" || failed=true; done
    # Topics first, while Kafka still runs: Strimzi's topic operator finalizes a KafkaTopic by deleting the topic in
    # Kafka, so a topic deleted together with its cluster stays Terminating for good (and the uninstall times out).
    # If that fails, or kubectl can't say whether Kafka is there, $APP-data stays installed (Kafka with it), so
    # running down again can still finish the job. Absent means an answer that says so: --ignore-not-found exits 0 with
    # nothing printed for a missing Kafka, namespace or resource type (the Strimzi CRD, asked about first).
    local kept="$APP-data was kept so ./k3d.sh down can be run again" kafka
    kafka="$(kc get crd kafkas.kafka.strimzi.io --ignore-not-found -o name)" \
        || die "down did not finish: can't tell whether Kafka is installed (kubectl failed); $kept"
    if [ -n "$kafka" ]; then
        kafka="$(kc -n "$NS" get kafkas.kafka.strimzi.io $APP --ignore-not-found -o name)" \
            || die "down did not finish: can't tell whether Kafka is installed (kubectl failed); $kept"
    fi
    if [ -n "$kafka" ] && ! kc -n "$NS" delete kafkatopic --all --wait --timeout=120s >/dev/null; then
        die "down did not finish: the KafkaTopics are not deleted yet; $kept"
    fi
    uninstall $APP-data || failed=true
    $failed && die "down did not finish: the releases above are still installed"
    # The operators delete pods and volumes a little later. An `up` before that could start a new store on an old volume: a Temporal
    # with searches, or a Kafka with requests, for rides that are gone.
    kc -n "$NS" wait --for=delete pod,pvc --all --timeout=180s >/dev/null 2>&1 \
        || die "down did not finish: some pods or volumes in $NS are still there (kubectl -n $NS get pod,pvc)"
    return 0
}

cmd_status() {
    hm list -n "$NS"
    echo
    kc -n "$NS" get pods
    echo
    curl -fsS --max-time 5 "$URL/api/system/health" 2>/dev/null && echo || echo "not answering at $URL"
}

case "${1:-}" in
    up) shift; cmd_up "$@" ;;
    down) cmd_down ;;
    reset) cmd_down; kc delete namespace "$NS" --ignore-not-found --wait ;;
    status) cmd_status ;;
    *) echo "usage: ./k3d.sh up [--replace] [--no-build] | down | reset | status"; exit 2 ;;
esac
