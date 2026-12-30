#!/bin/sh
# Brings the tables of Temporal's two databases to the version that this admin-tools image has. The databases are there already
# (postgres/init.sh). Runs before every start of the server and changes nothing when they are up to date. temporal-sql-tool
# reads SQL_PASSWORD itself.
set -eu
: "${SQL_PASSWORD:?setup-schema.sh: SQL_PASSWORD is not set}"

VERSIONS=/etc/temporal/schema/postgresql/v12

schema() {   # database folder
    # Fails when the database has its table of versions already. If it fails for another reason, so does the update.
    temporal-sql-tool --plugin postgres12 --ep postgres -p 5432 -u temporal --db "$1" setup-schema -v 0.0 >/dev/null 2>&1 || true
    temporal-sql-tool --plugin postgres12 --ep postgres -p 5432 -u temporal --db "$1" update-schema -d "$VERSIONS/$2/versioned"
}

schema temporal temporal
schema temporal_visibility visibility
