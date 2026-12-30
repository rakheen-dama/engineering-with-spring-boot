#!/bin/sh
# Makes the namespace the searches live in: a Temporal server of one's own has none. A finished search can be looked at for a day.
# Runs once per `up`; the server answers a moment before it can make a namespace, so it is tried for a minute.
set -eu
: "${TEMPORAL_ADDRESS:?}" "${NAMESPACE:?}"

for _ in $(seq 60); do
    if temporal operator namespace describe -n "$NAMESPACE" >/dev/null 2>&1 \
        || temporal operator namespace create -n "$NAMESPACE" --retention 24h; then
        exit 0
    fi
    sleep 1
done
echo "setup-namespace.sh: $NAMESPACE could not be made within a minute" >&2
exit 1
