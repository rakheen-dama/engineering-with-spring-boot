#!/usr/bin/env bash
# The showcase dashboard, on this machine (not in a container: it drives docker, helm, kubectl, k3d and the apps'
# scripts, which need the host's tools, kubeconfig and Docker socket).
#
#   ./run.sh up [--build]   build the jar if it is missing (or with --build), start it, wait until healthy, print the URL
#   ./run.sh down           stop it (only the java process this script started)
#   ./run.sh status | logs
#
# It listens on 127.0.0.1:31000 only (actuator on 127.0.0.1:31001). Every command it runs inherits this shell's
# environment (PATH, KUBECONFIG, DOCKER_HOST, DOCKER_CONFIG), so start it from the shell you'd run the apps from.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$HERE/../.." && pwd)"
BUILD="$HERE/app/build"
JAR="$BUILD/libs/dashboard.jar"
PIDFILE="$BUILD/dashboard.pid"
LOG="$BUILD/dashboard.log"
URL=http://127.0.0.1:31000
HEALTH=http://127.0.0.1:31001/actuator/health

say() { printf '\033[1m%s\033[0m\n' "$*"; }
die() { printf 'run.sh: %s\n' "$*" >&2; exit 1; }

java_bin() {
    if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then echo "$JAVA_HOME/bin/java"; else command -v java || true; fi
}

# The pid of the dashboard this script started, if that process is still it (a reused pid is not ours).
our_pid() {
    [ -f "$PIDFILE" ] || return 1
    local pid
    pid="$(cat "$PIDFILE")"
    ps -p "$pid" -o command= 2>/dev/null | grep -qF -- "$JAR" || return 1
    echo "$pid"
}

cmd_up() {
    local build=false
    for arg in "$@"; do
        case "$arg" in
            --build) build=true ;;
            *) die "unknown option $arg" ;;
        esac
    done
    if pid="$(our_pid)"; then
        say "The dashboard is already running (pid $pid): $URL"
        return
    fi
    if lsof -nP -iTCP:31000 -sTCP:LISTEN >/dev/null 2>&1; then
        die "port 31000 is taken: $(lsof -nP -iTCP:31000 -sTCP:LISTEN | tail -n +2 | awk '{print $1" (pid "$2")"}' | head -1)"
    fi
    local java
    java="$(java_bin)"
    [ -n "$java" ] || die "java is not installed (Java 25 or newer; set JAVA_HOME)"
    local version
    version="$("$java" -XshowSettings:properties -version 2>&1 | awk -F'= ' '/java.specification.version/ {print $2}')"
    [ "${version%%.*}" -ge 25 ] 2>/dev/null || die "Java 25 or newer is needed ($java is $version); set JAVA_HOME"
    if $build || [ ! -f "$JAR" ]; then
        say "Building the dashboard (./gradlew -p showcase :dashboard:app:bootJar)"
        (cd "$REPO_ROOT" && ./gradlew -p showcase :dashboard:app:bootJar -q)
    fi
    mkdir -p "$BUILD"
    say "Starting the dashboard (log: ${LOG#"$REPO_ROOT"/})"
    SHOWCASE_ROOT="$REPO_ROOT" nohup "$java" -Xmx128m -XX:+ExitOnOutOfMemoryError \
        -Djdk.httpclient.allowRestrictedHeaders=host -jar "$JAR" >>"$LOG" 2>&1 &
    echo $! >"$PIDFILE"
    local deadline=$((SECONDS + 60))
    while [ $SECONDS -lt $deadline ]; do
        if curl -fsS --max-time 2 "$HEALTH" 2>/dev/null | grep -q '"status":"UP"'; then
            say "The dashboard is up: $URL"
            return
        fi
        our_pid >/dev/null || die "it stopped while starting; see ${LOG#"$REPO_ROOT"/}"
        sleep 1
    done
    die "not healthy after 60 s; see ${LOG#"$REPO_ROOT"/}"
}

cmd_down() {
    local pid
    if ! pid="$(our_pid)"; then
        rm -f "$PIDFILE"
        say "The dashboard is not running"
        return
    fi
    kill "$pid"
    for _ in $(seq 1 30); do
        kill -0 "$pid" 2>/dev/null || break
        sleep 0.5
    done
    kill -0 "$pid" 2>/dev/null && kill -9 "$pid"
    rm -f "$PIDFILE"
    say "The dashboard is stopped"
}

cmd_status() {
    if pid="$(our_pid)"; then
        echo "running (pid $pid): $URL"
        curl -fsS --max-time 2 "$HEALTH" && echo || echo "not answering at $HEALTH"
    else
        echo "not running"
    fi
}

case "${1:-}" in
    up) shift; cmd_up "$@" ;;
    down) cmd_down ;;
    status) cmd_status ;;
    logs) touch "$LOG"; tail -n 200 -f "$LOG" ;;
    *) echo "usage: ./run.sh up [--build] | down | status | logs"; exit 2 ;;
esac
