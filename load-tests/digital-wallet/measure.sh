#!/usr/bin/env bash
# Sweeps the digital wallet and prints one table per sweep (measure.py):
#   1. hot:       transfers from many customers into one merchant (a hot account), 1/4/16/64 concurrent clients,
#                 wallet.hot-accounts locked ❌ / sub-accounts / async-balance (episode 10)
#   2. isolation: the same load into one ordinary account, wallet.isolation repeatable-read ❌ / read-committed
#                 (episode 4b): how many transfers Postgres refuses with 40001
#   3. deadlock:  transfers back and forth among four accounts, wallet.lock-order request ❌ / sorted (episode 4):
#                 how many are deadlock victims (40P01)
#
# Refusals are counted by what the wallet answered: 40001 / 40P01 / 55P03 (the SQL state of a 503), "no conn" (a 503
# database_busy: no pool connection free within 2 s), "other" (anything else).
#
# Needs the whole system in compose, with its images built:
#   ./gradlew -p system-designs/digital-wallet bootBuildImage
#   docker compose -f system-designs/digital-wallet/compose.yaml --profile app up -d
#   load-tests/digital-wallet/measure.sh                 # all three sweeps (about 15 minutes)
#   load-tests/digital-wallet/measure.sh hot             # one sweep: hot | isolation | deadlock
#
# It recreates wallet-service with each run's options (WALLET_* in compose.yaml) and leaves the defaults behind.
# wallet-service runs on one CPU with a pool of 20 connections (compose.yaml). Note the hardware in the README.
# Each run writes into a new folder under OUT (default results/); nothing already there is touched.
set -euo pipefail
cd "$(dirname "$0")"
RUN="${OUT:-results}/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RUN"
echo "k6 summaries: $RUN"
python3 measure.py "$RUN" "$@"
