#!/bin/sh
# Runs once, on first start with an empty data directory (docker-entrypoint-initdb.d).
# One database per service (database-per-service on a shared dev instance).
set -eu

for db in olympus_auth olympus_registry olympus_core; do
  echo "Creating database ${db} owned by ${POSTGRES_USER}"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -c "CREATE DATABASE ${db} OWNER \"${POSTGRES_USER}\";"
done
