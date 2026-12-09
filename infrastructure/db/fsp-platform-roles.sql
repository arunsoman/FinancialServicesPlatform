-- FSP platform database roles — least privilege (issue #21 Phase 1, ADR-0001 §2 rule 5).
--
-- Run by the database SUPERUSER against the core database (`fsp`), BEFORE core starts.
-- Idempotent: safe on a fresh volume and on every deploy of an existing environment.
--
--   psql -v ON_ERROR_STOP=1 -U fsp -d fsp \
--        -v core_owner_pw=... -v core_app_pw=... -v idp_app_pw=... -v bo_app_pw=... -v idp_wf_app_pw=... -f fsp-platform-roles.sql
--
-- Roles (none is superuser, none can create roles or databases):
--   fsp_core_owner  owns every core object; used ONLY by core's Flyway at start-up
--   fsp_core_app    core's (Engagement plane) runtime connection: data access only, never DDL,
--                   audit is append-only, and NO access to the back_office schema (#21 Phase 3)
--   fsp_bo_app      core-backoffice's runtime connection: the back_office schema and nothing else
--   fsp_idp_app     IdP's runtime connection: identity tables only — no ledger, journal, bank,
--                   invoice or approval table is visible to it
--   fsp_idp_wf_app  idp-workforce's runtime connection (#21 Phase 4, staff sign-in): the
--                   idp_workforce schema and nothing else — staff password hashes and passkeys
--                   are invisible to core, the customer IdP and the Back Office
-- The BFF holds no database credential at all (it keeps no state in Postgres).
-- Table-level grants for fsp_core_app / fsp_idp_app are made by core's own migration
-- R__least_privilege_grants.sql (run as the owner), so new tables are covered when created.

-- 1 · Roles --------------------------------------------------------------------------------------
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', r.name, r.pw)
  FROM (VALUES ('fsp_core_owner', :'core_owner_pw'),
               ('fsp_core_app',   :'core_app_pw'),
               ('fsp_idp_app',    :'idp_app_pw'),
               ('fsp_bo_app',     :'bo_app_pw'),
               ('fsp_idp_wf_app', :'idp_wf_app_pw')) AS r(name, pw)
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r.name)\gexec

-- Whatever happened to these roles before, they are never privileged.
ALTER ROLE fsp_core_owner NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;
ALTER ROLE fsp_core_app   NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;
ALTER ROLE fsp_idp_app    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;
ALTER ROLE fsp_bo_app     NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;
ALTER ROLE fsp_idp_wf_app NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;

-- 2 · Database: only the core roles may connect; only the owner may create schemas --------------
SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC', current_database())\gexec
SELECT format('GRANT CONNECT, TEMPORARY ON DATABASE %I TO fsp_core_owner, fsp_core_app, fsp_idp_app, fsp_bo_app, fsp_idp_wf_app',
              current_database())\gexec
SELECT format('GRANT CREATE ON DATABASE %I TO fsp_core_owner', current_database())\gexec

-- 3 · Schema public: nobody but the owner creates objects ---------------------------------------
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO fsp_core_owner;
GRANT USAGE ON SCHEMA public TO fsp_core_app;

-- 4 · Hand every existing core object to fsp_core_owner -----------------------------------------
-- Existing environments were created by the superuser. Spring Session leftovers (BFF, never core)
-- and extension members stay where they are.
DO $$
DECLARE
    obj record;
BEGIN
    FOR obj IN
        SELECT n.nspname AS schema_name FROM pg_namespace n
         WHERE n.nspname IN ('fsp_notifications', 'back_office', 'engagement', 'idp_customer', 'idp_workforce')
           AND pg_get_userbyid(n.nspowner) <> 'fsp_core_owner'
    LOOP
        EXECUTE format('ALTER SCHEMA %I OWNER TO fsp_core_owner', obj.schema_name);
    END LOOP;

    -- tables, partitioned tables, views, materialized views (moves their owned sequences too)
    FOR obj IN
        SELECT n.nspname AS s, c.relname AS r, c.relkind AS k
          FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
         WHERE n.nspname IN ('public', 'fsp_notifications', 'back_office', 'engagement', 'idp_customer')
           AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
           AND c.relname NOT ILIKE 'spring_session%'
           AND pg_get_userbyid(c.relowner) <> 'fsp_core_owner'
           AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = c.oid AND d.deptype = 'e')
    LOOP
        EXECUTE format('ALTER %s %I.%I OWNER TO fsp_core_owner',
            CASE obj.k WHEN 'v' THEN 'VIEW' WHEN 'm' THEN 'MATERIALIZED VIEW'
                       WHEN 'f' THEN 'FOREIGN TABLE' ELSE 'TABLE' END, obj.s, obj.r);
    END LOOP;

    -- free-standing sequences (owned-by-column ones moved with their table above)
    FOR obj IN
        SELECT n.nspname AS s, c.relname AS r
          FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
         WHERE n.nspname IN ('public', 'fsp_notifications', 'back_office', 'engagement', 'idp_customer')
           AND c.relkind = 'S'
           AND c.relname NOT ILIKE 'spring_session%'
           AND pg_get_userbyid(c.relowner) <> 'fsp_core_owner'
           AND NOT EXISTS (SELECT 1 FROM pg_depend d
                            WHERE d.objid = c.oid AND d.deptype IN ('a', 'i', 'e'))
    LOOP
        EXECUTE format('ALTER SEQUENCE %I.%I OWNER TO fsp_core_owner', obj.s, obj.r);
    END LOOP;

    -- functions / procedures (trigger functions, guards), not extension members
    FOR obj IN
        SELECT p.oid::regprocedure AS sig, p.prokind AS k
          FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
         WHERE n.nspname IN ('public', 'fsp_notifications', 'back_office', 'engagement', 'idp_customer')
           AND pg_get_userbyid(p.proowner) <> 'fsp_core_owner'
           AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
    LOOP
        EXECUTE format('ALTER %s %s OWNER TO fsp_core_owner',
            CASE obj.k WHEN 'p' THEN 'PROCEDURE' ELSE 'FUNCTION' END, obj.sig);
    END LOOP;

    -- free-standing types (enums, domains); not row types or array types
    FOR obj IN
        SELECT n.nspname AS s, t.typname AS r, t.typtype AS k
          FROM pg_type t JOIN pg_namespace n ON n.oid = t.typnamespace
         WHERE n.nspname IN ('public', 'fsp_notifications', 'back_office', 'engagement', 'idp_customer')
           AND t.typtype IN ('e', 'd')
           AND pg_get_userbyid(t.typowner) <> 'fsp_core_owner'
           AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = t.oid AND d.deptype = 'e')
    LOOP
        EXECUTE format('ALTER %s %I.%I OWNER TO fsp_core_owner',
            CASE obj.k WHEN 'd' THEN 'DOMAIN' ELSE 'TYPE' END, obj.s, obj.r);
    END LOOP;
END $$;

-- 5 · Objects the owner creates later are readable/writable by the core app only ----------------
-- (R__least_privilege_grants.sql then takes back_office away from it, gives back_office to
--  fsp_bo_app, narrows audit_log to append-only and grants the IdP its tables.)
ALTER DEFAULT PRIVILEGES FOR ROLE fsp_core_owner REVOKE ALL ON TABLES FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE fsp_core_owner REVOKE ALL ON SEQUENCES FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE fsp_core_owner REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE fsp_core_owner
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO fsp_core_app;
ALTER DEFAULT PRIVILEGES FOR ROLE fsp_core_owner
    GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO fsp_core_app;
ALTER DEFAULT PRIVILEGES FOR ROLE fsp_core_owner GRANT EXECUTE ON FUNCTIONS TO fsp_core_app;
ALTER DEFAULT PRIVILEGES FOR ROLE fsp_core_owner GRANT USAGE ON SCHEMAS TO fsp_core_app;

-- 6 · Name resolution across the plane schemas (issue #21 Phase 2, ADR-0001 §5) -----------------------
-- Core's tables live in back_office / engagement / idp_customer since V45. Code uses unqualified
-- names, so each connection finds them through search_path. Set on the database too, so the
-- superuser, psql sessions and an OLDER core after a tag rollback resolve the same way. A schema
-- that does not exist yet (fresh database, before V45) is skipped by Postgres. Flyway pins its own
-- history table to `public` (spring.flyway.default-schema).
-- The IdP's path has no back_office: it has no USAGE there anyway.
SELECT format('ALTER DATABASE %I SET search_path = engagement, back_office, idp_customer, public',
              current_database())\gexec
SELECT format('ALTER ROLE fsp_core_owner IN DATABASE %I SET search_path = engagement, back_office, idp_customer, public',
              current_database())\gexec
SELECT format('ALTER ROLE fsp_core_app IN DATABASE %I SET search_path = engagement, back_office, idp_customer, public',
              current_database())\gexec
SELECT format('ALTER ROLE fsp_idp_app IN DATABASE %I SET search_path = idp_customer, engagement',
              current_database())\gexec
-- The Back Office sees its own schema only (#21 Phase 3).
SELECT format('ALTER ROLE fsp_bo_app IN DATABASE %I SET search_path = back_office',
              current_database())\gexec
-- The staff IdP sees its own schema only (#21 Phase 4).
SELECT format('ALTER ROLE fsp_idp_wf_app IN DATABASE %I SET search_path = idp_workforce',
              current_database())\gexec
