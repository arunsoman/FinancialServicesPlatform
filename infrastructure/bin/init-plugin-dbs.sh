#!/usr/bin/env bash
# Creates the least-privilege platform roles and the service + plugin databases idempotently (dev). The compose file only
# creates `fsp` (core / idp / bff); every other service owns its own database:
#   fsp_psp, fsp_emi                        (psp / emi services)
#   fsp_plugin_kyc, fsp_plugin_inventory    (plugins — isolated, AGENTS §2.6)
# Usage: ./infrastructure/bin/init-plugin-dbs.sh
set -euo pipefail

CONTAINER="${FSP_PG_CONTAINER:-fsp-postgres}"

sql_for() {
  local db="$1" user="$2"
  cat <<SQL
DO \$\$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '${user}') THEN
    CREATE ROLE ${user} LOGIN PASSWORD '${user}';
  END IF;
END \$\$;
SELECT 'CREATE DATABASE ${db} OWNER ${user}'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = '${db}')\gexec
SQL
}

# Least-privilege platform roles on the core database (#21 Phase 1): core's Flyway runs as
# fsp_core_owner, core as fsp_core_app, the IdP as fsp_idp_app. Idempotent — on an existing
# dev volume it also hands the superuser-created tables to fsp_core_owner.
ROLES_SQL="$(cd "$(dirname "$0")/.." && pwd)/db/fsp-platform-roles.sql"
docker exec -i "$CONTAINER" psql -U fsp -d fsp -v ON_ERROR_STOP=1 -q \
  -v core_owner_pw=fsp_core_owner -v core_app_pw=fsp_core_app -v idp_app_pw=fsp_idp_app -v bo_app_pw=fsp_bo_app -v idp_wf_app_pw=fsp_idp_wf_app \
  <"$ROLES_SQL"
echo "platform roles ready: fsp_core_owner, fsp_core_app, fsp_idp_app"

docker exec -i "$CONTAINER" psql -U fsp -d fsp -v ON_ERROR_STOP=1 <<SQL
$(sql_for fsp_psp fsp_psp)
$(sql_for fsp_emi fsp_emi)
$(sql_for fsp_plugin_kyc fsp_plugin_kyc)
$(sql_for fsp_plugin_inventory fsp_plugin_inventory)
SQL

echo "databases ready: fsp_psp, fsp_emi, fsp_plugin_kyc, fsp_plugin_inventory"
