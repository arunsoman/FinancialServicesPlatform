#!/bin/sh
# Fresh dev volume only (docker-entrypoint-initdb.d): least-privilege roles (#21 Phase 1).
# Dev passwords equal the role names — local machine only; deployed environments get generated
# secrets from deploy/pipeline/scripts/deploy.sh.
set -eu
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
     -v core_owner_pw=fsp_core_owner -v core_app_pw=fsp_core_app -v idp_app_pw=fsp_idp_app -v bo_app_pw=fsp_bo_app -v idp_wf_app_pw=fsp_idp_wf_app \
     -f /opt/fsp/db/fsp-platform-roles.sql
