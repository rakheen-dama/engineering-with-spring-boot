#!/usr/bin/env bash
# showcase/templates/run.sh: the shared part of every showcase app's run.sh. An app's run.sh sets a few variables
# and sources this file, then calls showcase_main "$@" (see webhooks/run.sh for a complete example):
#
#   APP_ID          catalog id; the compose project is showcase-$APP_ID
#   APP_DIR         the app's folder (holds compose.yaml and .env.example)
#   IMAGES          Gradle projects under :$APP_ID: whose bootBuildImage `up` runs (e.g. gateway orders-service)
#   HEALTH_URL      answers {"status":"UP"} once every service is ready
#   INFRA           compose services that `infra` starts (for bootRun)
#   URLS            "label|url" lines printed when the app is up
#   SECRET_VARS     .env variables generated with random values on the first `up`
#
# Commands: up [--replace] [--no-build] | down | status | logs [service] | reset | infra
#
# One showcase app runs at a time (showcase/CLAUDE.md). `up` refuses while another one runs, locally (a compose
# project named showcase-*) or on the k3d cluster (a release in a namespace named showcase-*), and names it;
# `up --replace` stops that one first.

set -euo pipefail

: "${APP_ID:?}" "${APP_DIR:?}" "${HEALTH_URL:?}"
REPO_ROOT="$(cd "$APP_DIR/../.." && pwd)"
PROJECT="showcase-$APP_ID"
K3D_CONTEXT="${K3D_CONTEXT:-k3d-showcase}"
# .env holds this checkout's generated passwords; before the first `up` (down, reset, status in a new checkout)
# .env.example stands in, which is enough to name the project's containers and volumes.
compose() {
    local env_file="$APP_DIR/.env"
    [ -f "$env_file" ] || env_file="$APP_DIR/.env.example"
    docker compose -p "$PROJECT" -f "$APP_DIR/compose.yaml" --env-file "$env_file" "$@"
}

say() { printf '\033[1m%s\033[0m\n' "$*"; }
die() { printf 'run.sh: %s\n' "$*" >&2; exit 1; }

require() {
    command -v docker >/dev/null || die "docker is not installed"
    docker info >/dev/null 2>&1 || die "Docker is not running"
}

# Other showcase apps running, one per line: "local <project>" or "k3d <namespace>/<release>". A listing that fails,
# or answers something unreadable, stops the script: "can't tell" must never read as "nothing runs" (that is how two
# apps would end up running). Whether the k3d cluster `showcase` runs is asked of Docker, by the label k3d puts on its
# containers, so the answer doesn't depend on k3d being on the PATH; a running cluster must then be listed by helm.
others_running() {
    local projects nodes releases
    projects="$(docker compose ls --format json)" || die "can't tell which showcase app runs: docker compose ls failed"
    python3 -c 'import json,sys
for p in json.loads(sys.argv[2]):
    if p["Name"].startswith("showcase-") and p["Name"] != sys.argv[1] and "running" in p["Status"]:
        print("local", p["Name"])' "$PROJECT" "$projects" \
        || die "can't tell which showcase app runs: docker compose ls answered something unexpected"
    nodes="$(docker ps -q --filter label=k3d.cluster=showcase)" \
        || die "can't tell whether the k3d cluster runs: docker ps failed"
    [ -n "$nodes" ] || return 0
    command -v helm >/dev/null || die "the k3d cluster showcase runs, but helm is not installed: can't tell what runs on it"
    releases="$(helm list -A --kube-context "$K3D_CONTEXT" -o json)" \
        || die "can't tell which showcase app runs on $K3D_CONTEXT: helm list failed"
    python3 -c 'import json,sys
for r in json.loads(sys.argv[1]):
    if r["namespace"].startswith("showcase-"):
        print("k3d", r["namespace"] + "/" + r["name"])' "$releases" \
        || die "can't tell which showcase app runs on $K3D_CONTEXT: helm list answered something unexpected"
}

stop_other() {
    local where="$1" what="$2"
    case "$where" in
        local) say "Stopping $what"; docker compose -p "$what" down ;;
        # By the app's own script: it knows the order (Kafka's topics before Kafka). Called once per release; from the
        # second time on there is nothing left to do.
        k3d) say "Uninstalling $what from $K3D_CONTEXT"
             what="${what%%/*}"
             "$REPO_ROOT/showcase/${what#showcase-}/deploy/k3d.sh" down </dev/null || die "could not uninstall $what" ;;
    esac
}

ensure_env() {
    if [ ! -f "$APP_DIR/.env" ]; then
        # The project's volumes are named after it, not after this checkout: another checkout's (or a deleted .env's)
        # database would still hold the old passwords, and fresh ones would only lock the services out.
        local volumes
        volumes="$(docker volume ls -q --filter "label=com.docker.compose.project=$PROJECT")" \
            || die "can't tell whether volumes of $PROJECT exist: docker volume ls failed"
        if [ -n "$volumes" ]; then
            die "volumes of $PROJECT exist from an earlier run, but this checkout has no .env with their passwords.
  Either copy that .env here, or delete the old data first: ./run.sh reset"
        fi
        say "Creating .env with generated passwords (git-ignored)"
        cp "$APP_DIR/.env.example" "$APP_DIR/.env"
        for var in ${SECRET_VARS:-}; do
            local value
            value="$(od -An -tx1 -N16 /dev/urandom | tr -d ' \n')"   # 32 hex digits
            sed -i.bak "s|^$var=.*|$var=$value|" "$APP_DIR/.env" && rm -f "$APP_DIR/.env.bak"
        done
    fi
}

build_images() {
    local tasks=()
    for image in ${IMAGES:-}; do tasks+=(":$APP_ID:$image:bootBuildImage"); done
    [ ${#tasks[@]} -eq 0 ] && return
    say "Building images: ${IMAGES}"
    (cd "$REPO_ROOT" && ./gradlew -p showcase "${tasks[@]}" -q)
}

wait_healthy() {
    local deadline=$((SECONDS + ${HEALTH_TIMEOUT:-240})) body=""
    say "Waiting for every service to be ready ($HEALTH_URL)"
    while [ $SECONDS -lt $deadline ]; do
        body="$(curl -fsS --max-time 3 "$HEALTH_URL" 2>/dev/null || true)"
        case "$body" in *'"status":"UP"'*) echo; return 0 ;; esac
        printf '.'
        sleep 2
    done
    echo
    die "not ready after ${HEALTH_TIMEOUT:-240}s: ${body:-no answer}. See ./run.sh logs"
}

print_urls() {
    say "$APP_ID is up"
    while IFS='|' read -r label url; do
        [ -n "$label" ] && printf '  %-16s %s\n' "$label" "$url"
    done <<<"${URLS:-}"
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
    require
    local others
    others="$(others_running)" || exit 1
    if [ -n "$others" ]; then
        if ! $replace; then
            die "another showcase app is running: $(echo "$others" | tr '\n' ' ')- stop it, or run: ./run.sh up --replace"
        fi
        while read -r where what; do stop_other "$where" "$what"; done <<<"$others"
    fi
    ensure_env
    $build && build_images
    say "Starting $PROJECT"
    # The deploy marker, alone on its line: from here on this app's containers change. The dashboard reads it: a start
    # that fails before it leaves an app that was already running alone (showcase/CLAUDE.md, "templates/run.sh").
    echo "showcase:deploy-begins $APP_ID local"
    compose up -d --wait --wait-timeout 180
    wait_healthy
    print_urls
}

cmd_status() {
    require
    compose ps
    echo
    curl -fsS --max-time 3 "$HEALTH_URL" 2>/dev/null && echo || echo "not answering at $HEALTH_URL"
}

cmd_infra() {
    local services
    read -r -a services <<<"${INFRA:-}"     # a list of compose service names
    compose up -d --wait "${services[@]}"
}

showcase_main() {
    local command="${1:-}"
    shift || true
    case "$command" in
        up) cmd_up "$@" ;;
        down) require; compose down ;;
        reset) require; compose down -v --remove-orphans ;;
        status) cmd_status ;;
        logs) require; compose logs -f --tail 200 "$@" ;;
        infra) require; ensure_env; cmd_infra ;;
        *) echo "usage: ./run.sh up [--replace] [--no-build] | down | status | logs [service] | reset | infra"; exit 2 ;;
    esac
}
