#!/bin/sh
# Creates Temporal's two databases (`temporal`, `temporal_visibility`) and brings their schemas
# to the version this admin-tools image ships. Safe to run again: `create` fails if the database
# exists, so each step is allowed to fail and the schema update is idempotent.
# Runs once in compose (service `temporal-schema`) and once per test JVM (Testcontainers).
set -eu
TOOL="temporal-sql-tool --plugin postgres12 --ep ${POSTGRES_SEEDS} -u ${POSTGRES_USER} -p ${DB_PORT:-5432}"
SCHEMA=/etc/temporal/schema/postgresql/v12

until nc -z -w 2 "${POSTGRES_SEEDS}" "${DB_PORT:-5432}"; do sleep 1; done

for db in temporal temporal_visibility; do
  $TOOL --db "$db" create || true
done
$TOOL --db temporal setup-schema -v 0.0 2>/dev/null || true
$TOOL --db temporal update-schema -d "$SCHEMA/temporal/versioned"
$TOOL --db temporal_visibility setup-schema -v 0.0 2>/dev/null || true
$TOOL --db temporal_visibility update-schema -d "$SCHEMA/visibility/versioned"
echo "temporal schema ready"
