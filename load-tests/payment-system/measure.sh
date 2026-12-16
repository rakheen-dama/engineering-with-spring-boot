#!/usr/bin/env bash
# Sweeps the payment system and prints one table per sweep (measure.py):
#   1. latency:  the network's latency 0/100/250/500/1000 ms, charges at a constant rate plus status reads, with
#                the network call in-transaction ❌ vs record-then-call (episode 5)
#   2. timeouts: 1% and 5% of the network's answers lost, 300 purchases by customers who pay again when told it
#                failed, on-timeout fail ❌ / inquire / reverse (episode 7)
#   3. cdc:      the change stream's lag (WAL bytes behind, from pg_replication_slots) at 25/50/100 charges/s, and
#                Kafka Connect stopped for 60 s under load (episode 6)
#
# Needs the whole system in compose, with its images built:
#   ./gradlew -p system-designs/payment-system bootBuildImage
#   docker compose -f system-designs/payment-system/compose.yaml --profile app up -d
#   load-tests/payment-system/measure.sh                 # all three sweeps (about 25 minutes)
#   load-tests/payment-system/measure.sh latency         # one sweep: latency | timeouts | cdc
#
# It recreates payment-service with each run's options (PAYMENTS_* in compose.yaml) and leaves the defaults behind.
# payment-service runs on one CPU with a pool of 10 connections (compose.yaml). Note the hardware in the README.
# Each run writes into a new folder under OUT (default results/); nothing already there is touched.
set -euo pipefail
cd "$(dirname "$0")"
RUN="${OUT:-results}/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RUN"
echo "k6 summaries and logs: $RUN"
python3 measure.py "$RUN" "$@"
