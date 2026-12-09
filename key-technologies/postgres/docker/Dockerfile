# The one image this module runs, for the primary, the replica and PgBouncer.
#
# Base: the Docker Official Image for PostgreSQL. It installs PostgreSQL from the PostgreSQL project's own
# apt repository (apt.postgresql.org) and keeps that repository configured, with its signing key. The two
# extra packages come from the same signed repository: PostGIS (episode 5) and PgBouncer (episode 7b).
# Neither project publishes a multi-arch image of its own, so this builds natively on amd64 and arm64.
FROM postgres:18.7-trixie

RUN apt-get update \
 && apt-get install -y --no-install-recommends postgresql-18-postgis-3 pgbouncer \
 && rm -rf /var/lib/apt/lists/*
