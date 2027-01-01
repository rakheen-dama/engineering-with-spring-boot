# Postgres for Kubernetes (../deploy): CloudNativePG's own image, and TimescaleDB in the version that compose runs. Compose uses Timescale's image,
# which CloudNativePG can't run. Ours is needed until ghcr.io/cloudnative-pg/timescaledb-oss has 2.32.2 or newer: it had 2.32.0 on 2027-01-01,
# and that version's background jobs fail on Postgres 18.7 (fixed in 2.32.1).
# The tag must begin with Postgres' version: CloudNativePG reads it from there.
#   docker build -t showcase-top-k/postgres:18.7-timescaledb-2.32.2 postgres/
FROM ghcr.io/cloudnative-pg/postgresql:18.7-minimal-trixie

USER root
# The key that Timescale's repository is signed with, 1005 FB68 604C E9B8 F687 9CF7 59F1 8EDF 47F2 4417. It is kept here, so a
# build takes packages from nobody else. From https://packagecloud.io/timescale/timescaledb/gpgkey, 2027-01-01.
COPY timescaledb.asc /usr/share/keyrings/timescaledb.asc
RUN set -eu; \
    echo 'deb [signed-by=/usr/share/keyrings/timescaledb.asc] https://packagecloud.io/timescale/timescaledb/debian trixie main' \
        > /etc/apt/sources.list.d/timescaledb.list; \
    apt-get update; \
    apt-get install -y --no-install-recommends \
        timescaledb-2-postgresql-18=2.32.2~debian13-1807 \
        timescaledb-2-loader-postgresql-18=2.32.2~debian13-1807; \
    rm -rf /var/lib/apt/lists/*
USER 26
