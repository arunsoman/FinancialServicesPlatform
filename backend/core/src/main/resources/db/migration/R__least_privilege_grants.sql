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
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_idp_app')
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_bo_app')
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fsp_idp_wf_app') THEN
        RAISE EXCEPTION 'least-privilege roles missing: run infrastructure/db/fsp-platform-roles.sql '
                        'as the database superuser first (make db-init locally; deploy.sh on servers)';
    END IF;

    -- core runtime (Engagement plane): data access on its own schemas, never DDL, and nothing at
    -- all in back_office (#21 Phase 3 — the money tables belong to core-backoffice alone).
    GRANT USAGE ON SCHEMA public, engagement, idp_customer, fsp_notifications TO fsp_core_app;
    GRANT SELECT, INSERT, UPDATE, DELETE
       ON ALL TABLES IN SCHEMA public, engagement, idp_customer, fsp_notifications TO fsp_core_app;
    GRANT USAGE, SELECT, UPDATE
       ON ALL SEQUENCES IN SCHEMA public, engagement, idp_customer, fsp_notifications TO fsp_core_app;
    REVOKE ALL ON ALL TABLES    IN SCHEMA back_office FROM fsp_core_app;
    REVOKE ALL ON ALL SEQUENCES IN SCHEMA back_office FROM fsp_core_app;
    REVOKE ALL ON ALL FUNCTIONS IN SCHEMA back_office FROM fsp_core_app;
    REVOKE ALL ON SCHEMA back_office FROM fsp_core_app;

    -- audit is append-only at the database, not just in code (AGENTS.md §2.5)
    REVOKE UPDATE, DELETE, TRUNCATE ON engagement.audit_log FROM fsp_core_app;
    -- the migration history belongs to the owner alone
    REVOKE ALL ON public.flyway_schema_history FROM fsp_core_app;

    -- core-backoffice runtime (Back Office plane): its own schema, nothing else. It learns about
    -- tenants and people only from events (tenant_registry, person_directory).
    REVOKE ALL ON ALL TABLES    IN SCHEMA public, engagement, idp_customer, fsp_notifications FROM fsp_bo_app;
    REVOKE ALL ON ALL SEQUENCES IN SCHEMA public, engagement, idp_customer, fsp_notifications FROM fsp_bo_app;
    REVOKE ALL ON SCHEMA public, engagement, idp_customer, fsp_notifications FROM fsp_bo_app;
    GRANT USAGE ON SCHEMA back_office TO fsp_bo_app;
    GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA back_office TO fsp_bo_app;
    GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA back_office TO fsp_bo_app;
    REVOKE UPDATE, DELETE, TRUNCATE ON back_office.audit_log FROM fsp_bo_app;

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

    -- Staff IdP, idp-workforce (#21 Phase 4a): the idp_workforce schema and nothing else, and no
    -- other role may use idp_workforce at all. The owner's default privileges grant every new
    -- table to fsp_core_app, so they are taken back here explicitly.
    IF EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'idp_workforce') THEN
        REVOKE ALL ON ALL TABLES    IN SCHEMA idp_workforce FROM fsp_core_app, fsp_idp_app, fsp_bo_app;
        REVOKE ALL ON ALL SEQUENCES IN SCHEMA idp_workforce FROM fsp_core_app, fsp_idp_app, fsp_bo_app;
        REVOKE ALL ON SCHEMA idp_workforce FROM fsp_core_app, fsp_idp_app, fsp_bo_app;

        REVOKE ALL ON ALL TABLES    IN SCHEMA public, engagement, back_office, idp_customer, fsp_notifications FROM fsp_idp_wf_app;
        REVOKE ALL ON ALL SEQUENCES IN SCHEMA public, engagement, back_office, idp_customer, fsp_notifications FROM fsp_idp_wf_app;
        REVOKE ALL ON SCHEMA public, engagement, back_office, idp_customer, fsp_notifications FROM fsp_idp_wf_app;
        GRANT USAGE ON SCHEMA idp_workforce TO fsp_idp_wf_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON
            idp_workforce.idp_configs, idp_workforce.idp_identities, idp_workforce.idp_refresh_tokens,
            idp_workforce.oauth_clients, idp_workforce.client_grants, idp_workforce.password_resets,
            idp_workforce.user_mfa, idp_workforce.mfa_challenges, idp_workforce.passkeys
          TO fsp_idp_wf_app;
        -- staff directory: sign-in reads, password and enrolment writes; people are not created here
        GRANT SELECT, UPDATE ON idp_workforce.persons TO fsp_idp_wf_app;
        GRANT SELECT ON idp_workforce.tenants TO fsp_idp_wf_app;
        -- audit: append only
        GRANT INSERT ON idp_workforce.audit_log TO fsp_idp_wf_app;
        GRANT USAGE ON SEQUENCE idp_workforce.audit_log_id_seq TO fsp_idp_wf_app;
    END IF;
END $$;
