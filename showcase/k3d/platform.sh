#!/usr/bin/env bash
# showcase/k3d/platform.sh: the local Kubernetes platform every showcase app installs onto.
#
#   ./platform.sh up       create (or start) k3d cluster `showcase`, then install or upgrade the platform
#   ./platform.sh status   the cluster, the platform's releases and every pod
#   ./platform.sh down     stop the cluster (keeps it, and every app's data)
#   ./platform.sh delete   delete the cluster
#
# The platform is installed once per cluster; app charts never install operators or data stores' operators:
#   - Gateway API CRDs + Envoy Gateway (the Gateway implementation, showcase/CLAUDE.md), one shared Gateway `showcase`
#     on port 80 for *.localhost, reached at http://<host>.localhost:38080;
#   - CloudNativePG (PostgreSQL clusters), Strimzi (Kafka, KRaft, v1 API);
#   - Jaeger (OTLP at jaeger.observability:4318, UI at http://jaeger.localhost:38080).
# ECK is added here by the first app that needs it. Temporal isn't here: it holds an app's data, so each app that needs it has a server
# of its own in its own namespace, installed by temporal.sh. Never Bitnami, never ingress-nginx.
#
# Safety: every command names the context k3d-showcase; nothing is applied to any other cluster. Every chart comes
# from an OCI registry, so no Helm repository (and no local repository list) is involved.
#
# Versions, each checked against the project's own releases and docs on 2026-12-17:
#   k3s v1.36.8-k3s1 (cluster.yaml)
#   Envoy Gateway v1.10.1, chart oci://docker.io/envoyproxy/gateway-helm (bundles Gateway API v1.6.1 CRDs)
#   CloudNativePG 1.31.0, chart oci://ghcr.io/cloudnative-pg/charts/cloudnative-pg 0.30.0
#   Strimzi 1.4.0, chart oci://quay.io/strimzi-helm/strimzi-kafka-operator (Kafka 4.3.2 / 4.4.0)
#   Jaeger 2.23.0 (manifests/jaeger.yaml)
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLUSTER=showcase
CONTEXT=k3d-showcase

ENVOY_GATEWAY_VERSION=v1.10.1
CNPG_CHART_VERSION=0.30.0
STRIMZI_VERSION=1.4.0

say() { printf '\033[1m%s\033[0m\n' "$*"; }
die() { printf 'platform.sh: %s\n' "$*" >&2; exit 1; }
kc() { kubectl --context "$CONTEXT" "$@"; }
hm() { helm --kube-context "$CONTEXT" "$@"; }

require() {
    for tool in docker k3d kubectl helm; do
        command -v "$tool" >/dev/null || die "$tool is not installed"
    done
    docker info >/dev/null 2>&1 || die "Docker is not running"
}

cluster_exists() { k3d cluster list "$CLUSTER" >/dev/null 2>&1; }

cluster_up() {
    if cluster_exists; then
        say "Starting k3d cluster $CLUSTER"
        k3d cluster start "$CLUSTER"
    else
        say "Creating k3d cluster $CLUSTER ($HERE/cluster.yaml)"
        k3d cluster create --config "$HERE/cluster.yaml"
    fi
    kubectl config get-contexts "$CONTEXT" >/dev/null 2>&1 || die "context $CONTEXT is missing after k3d"
    kc wait --for=condition=Ready node --all --timeout=120s >/dev/null
}

platform_up() {
    say "Envoy Gateway $ENVOY_GATEWAY_VERSION (with the Gateway API CRDs)"
    hm upgrade --install eg oci://docker.io/envoyproxy/gateway-helm --version "$ENVOY_GATEWAY_VERSION" \
        --namespace envoy-gateway-system --create-namespace --wait --timeout 5m
    kc apply -f "$HERE/manifests/gateway.yaml"

    say "CloudNativePG (chart $CNPG_CHART_VERSION)"
    hm upgrade --install cnpg oci://ghcr.io/cloudnative-pg/charts/cloudnative-pg \
        --version "$CNPG_CHART_VERSION" --namespace cnpg-system --create-namespace --wait --timeout 5m

    say "Strimzi $STRIMZI_VERSION (watches every namespace)"
    hm upgrade --install strimzi oci://quay.io/strimzi-helm/strimzi-kafka-operator --version "$STRIMZI_VERSION" \
        --namespace strimzi-system --create-namespace --set watchAnyNamespace=true --wait --timeout 5m

    say "Jaeger"
    kc apply -f "$HERE/manifests/jaeger.yaml"

    kc -n envoy-gateway-system wait --for=condition=Programmed gateway/showcase --timeout=180s >/dev/null
    kc -n observability rollout status deployment/jaeger --timeout=180s >/dev/null
    say "Platform ready"
    printf '  %-10s %s\n' "Apps" "http://<id>.localhost:38080" "Jaeger" "http://jaeger.localhost:38080"
}

status() {
    k3d cluster list
    cluster_exists || return 0
    echo
    hm list -A
    echo
    kc get pods -A
}

main() {
    local command="${1:-}"
    case "$command" in
        up) require; cluster_up; platform_up ;;
        down) require; k3d cluster stop "$CLUSTER" ;;
        delete) require; k3d cluster delete "$CLUSTER" ;;
        status) require; status ;;
        *) echo "usage: ./platform.sh up | status | down | delete"; exit 2 ;;
    esac
}

main "$@"
