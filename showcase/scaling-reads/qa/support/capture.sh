#!/usr/bin/env bash
# Captures a QA run's evidence for the observer: every container's log and the memory/CPU of every container,
# locally (compose project showcase-<app>) or on k3d (namespace showcase-<app>, context k3d-showcase).
#
#   support/capture.sh start <report-dir>     # in the background; returns at once
#   support/capture.sh stop  <report-dir>
#
# Env: APP_ID (required), QA_ENV=local|k3d (default local), CAPTURE_INTERVAL (seconds between stats, default 10).
#
# Logs follow containers, not pods: every new container (a new pod, or a restart after a kill) gets its own file,
# found within 2 s of starting: logs/<pod>.<container-id-prefix>.log on k3d, logs/<container>.<start-time>.log
# locally (docker start keeps the container's id, so each start is followed from its start time). On stop, any container that
# restarted also gets its previous instance's log (kubectl logs --previous) in case it died before being followed.
set -euo pipefail

cmd=${1:?usage: capture.sh start|stop <report-dir>}
dir=${2:?usage: capture.sh start|stop <report-dir>}
app=${APP_ID:?set APP_ID}
env=${QA_ENV:-local}
interval=${CAPTURE_INTERVAL:-10}
ns="showcase-$app"
kc() { kubectl --context k3d-showcase -n "$ns" "$@"; }

watch_logs() {
    mkdir -p "$dir/logs"
    local seen="$dir/.capture-seen"     # containers already followed (k3d: id; local: id@start; a file, not a map)
    : >"$seen"
    while true; do
        if [[ $env == k3d ]]; then
            # "pod container containerID" per line; running and terminated containers both have an id
            lines=$(kc get pods -o go-template='{{range .items}}{{$p := .metadata.name}}{{range .status.containerStatuses}}{{$p}} {{.name}} {{.containerID}}{{"\n"}}{{end}}{{end}}' 2>/dev/null || true)
        else
            # "name started-at id@started-at": docker start keeps a container's id, so a restart is a new start time
            ids=$(docker ps -aq --filter "label=com.docker.compose.project=$ns" 2>/dev/null || true)
            lines=$([[ -n $ids ]] && docker inspect -f '{{slice .Name 1}} {{.State.StartedAt}} {{.Id}}@{{.State.StartedAt}}' \
                $ids 2>/dev/null || true)
        fi
        while read -r pod container id; do
            [[ -z ${id:-} || $id == *"<no value>"* ]] && continue    # a container still being created has no id yet
            [[ $env != k3d && $container == 0001-* ]] && continue      # created but never started (docker's zero time)
            id=${id##*://}
            grep -qxF "$id" "$seen" && continue
            echo "$id" >>"$seen"
            if [[ $env == k3d ]]; then
                file="$dir/logs/$pod.${id:0:8}.log"
                (kc logs -f --timestamps "$pod" -c "$container" >"$file" 2>&1 || true) &
            else
                # $container is the start time here: one file per start of the container
                started=${container%%.*}
                file="$dir/logs/$pod.${started//[:T-]/}.log"
                (docker logs -f --timestamps --since "$container" "${id%@*}" >"$file" 2>&1 || true) &
            fi
        done <<<"$lines"
        sleep 2
    done
}

watch_stats() {
    while true; do
        echo "== $(date -u +%FT%TZ)"
        if [[ $env == k3d ]]; then
            kc top pods 2>&1 || true
        else
            # Without ids, docker stats would show every container on the machine.
            local ids
            ids="$(docker ps -q --filter "label=com.docker.compose.project=$ns" 2>/dev/null || true)"
            if [[ -n $ids ]]; then
                # shellcheck disable=SC2086
                docker stats --no-stream --format '{{.Name}} {{.MemUsage}} {{.MemPerc}} {{.CPUPerc}}' $ids 2>&1 || true
            else
                echo "(no container of $ns is running)"
            fi
        fi
        sleep "$interval"
    done >>"$dir/stats.txt"
}

case $cmd in
    start)
        mkdir -p "$dir"
        date -u +%FT%TZ >"$dir/capture-start.txt"
        set -m      # each background job gets its own process group, so stop can end it with all its followers
        (watch_logs) </dev/null >/dev/null 2>&1 &
        echo $! >"$dir/.capture-logs.pid"
        (watch_stats) </dev/null >/dev/null 2>&1 &
        echo $! >"$dir/.capture-stats.pid"
        echo "capturing $env logs and stats for $app into $dir"
        ;;
    stop)
        for f in "$dir"/.capture-*.pid; do
            [[ -f $f ]] || continue
            kill -- "-$(cat "$f")" 2>/dev/null || true     # the watcher's process group: it and every follower
            rm -f "$f"
        done
        if [[ $env == k3d ]]; then
            # A container that restarted: keep its previous instance's log as well.
            kc get pods -o go-template='{{range .items}}{{$p := .metadata.name}}{{range .status.containerStatuses}}{{if gt .restartCount 0}}{{$p}} {{.name}}{{"\n"}}{{end}}{{end}}{{end}}' 2>/dev/null |
                while read -r pod container; do
                    [[ -z ${container:-} ]] && continue
                    kc logs --previous --timestamps "$pod" -c "$container" >"$dir/logs/$pod.previous.log" 2>&1 || true
                done
        fi
        rm -f "$dir/.capture-seen"
        date -u +%FT%TZ >"$dir/capture-end.txt"
        echo "capture stopped; logs in $dir/logs, stats in $dir/stats.txt"
        ;;
    *) echo "usage: capture.sh start|stop <report-dir>"; exit 2 ;;
esac
