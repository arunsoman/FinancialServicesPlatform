-- Least-privilege grants for the core database (issue #21 Phase 1, ADR-0001 §2 rule 5).
-- Runs as fsp_core_owner (core's Flyway user), after every versioned migration, whenever this
-- file changes. The roles themselves are created by infrastructure/db/fsp-platform-roles.sql
-- (superuser, before core starts). If they are missing this migration STOPS core from starting:
-- a repeatable migration only re-runs when this file changes, so a silent skip would leave the
-- grants missing for good once the roles appear.
--
-- Adding a table the IdP must read or write? Add it to the IdP list below in the same PR.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_core_app')
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_idp_app') THEN
        RAISE EXCEPTION 'least-privilege roles missing: run infrastructure/db/fsp-platform-roles.sql '
                        'as the database superuser first (make db-init locally; deploy.sh on servers)';
    END IF;

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_core_app') THEN
        -- core runtime: data access on everything core owns, never DDL
        GRANT USAGE ON SCHEMA public TO fsp_core_app;
        IF EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'fsp_notifications') THEN
            GRANT USAGE ON SCHEMA fsp_notifications TO fsp_core_app;
            GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA fsp_notifications TO fsp_core_app;
            GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA fsp_notifications TO fsp_core_app;
        END IF;
        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO fsp_core_app;
        GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO fsp_core_app;

        -- audit is append-only at the database, not just in code (AGENTS.md §2.5)
        REVOKE UPDATE, DELETE, TRUNCATE ON audit_log FROM fsp_core_app;
        -- the migration history belongs to the owner alone
        REVOKE ALL ON flyway_schema_history FROM fsp_core_app;
    END IF;

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_idp_app') THEN
        -- IdP runtime: identity tables only. Nothing from the money side (ledger, journal,
        -- books, bank accounts, invoices, approvals) is granted, so it is invisible to the IdP.
        REVOKE ALL ON ALL TABLES IN SCHEMA public FROM fsp_idp_app;
        REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM fsp_idp_app;
        GRANT USAGE ON SCHEMA public TO fsp_idp_app;

        GRANT SELECT, INSERT, UPDATE, DELETE ON
            idp_configs, idp_identities, idp_refresh_tokens, oauth_clients,
            password_resets, user_mfa, mfa_challenges
          TO fsp_idp_app;
        -- persons: sign-in reads, password set/change writes; it never creates or deletes people
        GRANT SELECT, UPDATE ON persons TO fsp_idp_app;
        -- tenants, roles: read-only for token claims
        GRANT SELECT ON tenants, roles, user_roles TO fsp_idp_app;
        -- audit: append only
        GRANT INSERT ON audit_log TO fsp_idp_app;
        GRANT USAGE ON SEQUENCE audit_log_id_seq TO fsp_idp_app;
    END IF;
END $$;
