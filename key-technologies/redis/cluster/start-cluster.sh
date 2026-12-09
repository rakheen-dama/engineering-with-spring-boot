#!/bin/sh
# Three Redis Cluster primaries in one container, for episode 10. No replicas.
#
# Every node announces 127.0.0.1 and its own port. The nodes reach each other over the
# container's loopback, and a client on the host reaches them through ports published 1:1
# (compose.yaml), so MOVED replies point somewhere the client can connect to.
# Tests publish random host ports instead and translate the announced address (see
# clusterNatClientResources in TestcontainersConfiguration).
#
# Since 8.12 a cluster node refuses to start with an unauthenticated cluster bus unless told the bus
# port is reachable by trusted hosts only. Here the bus ports (port + 10000) are never published:
# only the three nodes, over this container's loopback, can reach them. So protected mode is off.
set -e
PORTS="${CLUSTER_PORTS:-7101 7102 7103}"
mkdir -p /data/cluster && cd /data/cluster
rm -f nodes-*.conf    # a fresh cluster on every start: nothing here is meant to survive a restart

for port in $PORTS; do
  redis-server --port "$port" --cluster-enabled yes --cluster-config-file "nodes-$port.conf" \
    --cluster-announce-ip 127.0.0.1 --cluster-bus-port-protected-mode no \
    --save "" --appendonly no --daemonize yes \
    --logfile "/data/cluster/$port.log"
done
for port in $PORTS; do
  until redis-cli -p "$port" ping >/dev/null 2>&1; do sleep 0.1; done
done

# Splits the 16,384 slots evenly: 0-5460, 5461-10922, 10923-16383.
nodes=""
for port in $PORTS; do nodes="$nodes 127.0.0.1:$port"; done
redis-cli --cluster create $nodes --cluster-replicas 0 --cluster-yes

first="${PORTS%% *}"
until redis-cli -p "$first" cluster info | grep -q 'cluster_state:ok'; do sleep 0.1; done
echo "cluster ready"
exec tail -f /dev/null
