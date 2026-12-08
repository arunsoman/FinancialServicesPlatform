-- Least-privilege grants for the core database (issue #21 Phase 1, ADR-0001 §2 rule 5).
-- Runs as fsp_core_owner (core's Flyway user), after every versioned migration, whenever this
-- file changes. The roles themselves are created by infrastructure/db/fsp-platform-roles.sql
-- (superuser, before core starts). If they are missing this migration STOPS core from starting:
-- a repeatable migration only re-runs when this file changes, so a silent skip would leave the
-- grants missing for good once the roles appear.
--
-- Adding a table the IdP must read or write? Add it to the IdP list below in the same PR.
-- Tables live in plane schemas since V45 (ADR-0001 §5); every name here is schema-qualified.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_core_app')
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_idp_app') THEN
        RAISE EXCEPTION 'least-privilege roles missing: run infrastructure/db/fsp-platform-roles.sql '
                        'as the database superuser first (make db-init locally; deploy.sh on servers)';
    END IF;

    -- core runtime: data access on everything core owns, in every plane schema, never DDL.
    -- (Phase 3 gives the Back Office its own role; until then core still spans both planes.)
    GRANT USAGE ON SCHEMA public, engagement, back_office, idp_customer, fsp_notifications TO fsp_core_app;
    GRANT SELECT, INSERT, UPDATE, DELETE
       ON ALL TABLES IN SCHEMA public, engagement, back_office, idp_customer, fsp_notifications TO fsp_core_app;
    GRANT USAGE, SELECT, UPDATE
       ON ALL SEQUENCES IN SCHEMA public, engagement, back_office, idp_customer, fsp_notifications TO fsp_core_app;

    -- audit is append-only at the database, not just in code (AGENTS.md §2.5)
    REVOKE UPDATE, DELETE, TRUNCATE ON engagement.audit_log FROM fsp_core_app;
    -- the migration history belongs to the owner alone
    REVOKE ALL ON public.flyway_schema_history FROM fsp_core_app;

    -- IdP runtime: its own schema plus read access to people. The back_office schema is not even
    -- USAGE-granted, so no ledger, journal, bank account or invoice object is visible to the IdP.
    REVOKE ALL ON SCHEMA back_office FROM fsp_idp_app;
    REVOKE ALL ON ALL TABLES    IN SCHEMA public, engagement, back_office, idp_customer, fsp_notifications FROM fsp_idp_app;
    REVOKE ALL ON ALL SEQUENCES IN SCHEMA public, engagement, back_office, idp_customer, fsp_notifications FROM fsp_idp_app;
    REVOKE ALL ON SCHEMA public, fsp_notifications FROM fsp_idp_app;
    GRANT USAGE ON SCHEMA idp_customer, engagement TO fsp_idp_app;

    GRANT SELECT, INSERT, UPDATE, DELETE ON
        idp_customer.idp_configs, idp_customer.idp_identities, idp_customer.idp_refresh_tokens,
        idp_customer.oauth_clients, idp_customer.password_resets, idp_customer.user_mfa,
        idp_customer.mfa_challenges
      TO fsp_idp_app;
    -- persons: sign-in reads, password set/change writes; it never creates or deletes people
    GRANT SELECT, UPDATE ON engagement.persons TO fsp_idp_app;
    -- tenants, roles: read-only for token claims
    GRANT SELECT ON engagement.tenants, engagement.roles, engagement.user_roles TO fsp_idp_app;
    -- audit: append only
    GRANT INSERT ON engagement.audit_log TO fsp_idp_app;
    GRANT USAGE ON SEQUENCE engagement.audit_log_id_seq TO fsp_idp_app;
END $$;
