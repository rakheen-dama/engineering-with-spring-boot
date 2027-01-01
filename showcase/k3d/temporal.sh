#!/usr/bin/env bash
# showcase/k3d/temporal.sh: a Temporal server for one app, in the app's own namespace, with Temporal's official chart.
#
#   ./temporal.sh up <namespace> <the app's values>    install or upgrade the release `temporal`, and wait until it is ready
#   ./temporal.sh down <namespace>                     uninstall it. What it knew is in the app's Postgres, and goes with that
#
# One for each app that needs it, not one in the platform: it holds an app's data (its workflows), so it goes and comes with the
# app; the apps without it don't pay its memory; and only one app runs at a time. Shared is how it is installed: this script and
# temporal-values.yaml. An app's deploy/values-temporal.yaml has what is its own: where its Postgres is, its Temporal namespace, who
# may call. Before `up` the app's data chart must have made, in the namespace:
#   - the databases temporal and temporal_visibility, both owned by the role `temporal`, and a Secret with that role's password;
#   - the ServiceAccount `temporal`, without a token (the chart can't switch the token off).
# Called by an app's deploy/k3d.sh.
#
# Chart 1.9.0 (2026-12-08) is the one for server 1.32.3, which Compose runs; checked against its releases on 2027-01-01. It isn't in
# an OCI registry, so it is downloaded once, into a folder git ignores, and used only if it is the archive whose digest is here.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONTEXT=k3d-showcase
CHART_VERSION=1.9.0
CHART_SHA256=040c3128f023ec1c9c81aa18cceed00a6ca039a74c0b7112a451b041905d0f0d

die() { printf 'temporal.sh: %s\n' "$*" >&2; exit 1; }
usage() { echo "usage: ./temporal.sh up <namespace> <values file> | down <namespace>"; exit 2; }
hm() { helm --kube-context "$CONTEXT" "$@"; }

chart() {
    local file="$HERE/.charts/temporal-$CHART_VERSION.tgz"
    if [ ! -f "$file" ]; then
        mkdir -p "$HERE/.charts"
        curl -fsSL --max-time 60 -o "$file.part" \
            "https://github.com/temporalio/helm-charts/releases/download/temporal-$CHART_VERSION/temporal-$CHART_VERSION.tgz" \
            || die "can't download Temporal's chart"
        mv "$file.part" "$file"
    fi
    echo "$CHART_SHA256  $file" | shasum -a 256 -c - >/dev/null 2>&1 || die "not the expected chart: $file"
    echo "$file"
}

up() {
    local ns=$1 values=$2 file
    [ -f "$values" ] || die "no such file: $values"
    file="$(chart)" || exit 1
    # Two Jobs belong to it: before the server the tables (changes nothing when they are there), after it the Temporal namespace.
    hm upgrade --install temporal "$file" -n "$ns" -f "$HERE/temporal-values.yaml" -f "$values" --wait --timeout 5m >/dev/null
}

down() {
    local out
    if ! out="$(hm uninstall temporal -n "$1" --wait 2>&1)"; then
        case "$out" in
            *"release: not found"*) ;;                          # helm's own "not installed", nothing else
            *) die "helm uninstall temporal failed: $out" ;;
        esac
    fi
    # Helm leaves a Job that failed (they are hooks), and its pod would keep an app's `down` waiting.
    kubectl --context "$CONTEXT" -n "$1" delete job -l app.kubernetes.io/instance=temporal --ignore-not-found --wait --timeout=60s >/dev/null \
        || die "the Jobs of Temporal's chart are still there"
}

case "${1:-}" in
    up) [ $# = 3 ] || usage; up "$2" "$3" ;;
    down) [ $# = 2 ] || usage; down "$2" ;;
    *) usage ;;
esac
