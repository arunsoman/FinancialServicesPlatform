-- Run only after stopping application writers and reverting V45+ changes.
-- The transaction aborts before moving anything if a table count differs from the V44 snapshot.
BEGIN;

DO $$
DECLARE
    move RECORD;
    expected_count BIGINT;
    actual_count BIGINT;
BEGIN
    FOR move IN
        SELECT table_name, target_schema, row_count
          FROM back_office.schema_split_table_counts
         ORDER BY target_schema, table_name
    LOOP
        IF to_regclass(format('%I.%I', move.target_schema, move.table_name)) IS NULL THEN
            RAISE EXCEPTION 'Expected table %.% is missing', move.target_schema, move.table_name;
        END IF;
        IF to_regclass(format('public.%I', move.table_name)) IS NOT NULL THEN
            RAISE EXCEPTION 'Refusing to overwrite public.%', move.table_name;
        END IF;
        EXECUTE format('SELECT count(*) FROM %I.%I', move.target_schema, move.table_name) INTO actual_count;
        expected_count := move.row_count;
        IF actual_count <> expected_count THEN
            RAISE EXCEPTION 'Row count mismatch for %.%: snapshot %, current %',
                move.target_schema, move.table_name, expected_count, actual_count;
        END IF;
        EXECUTE format('ALTER TABLE %I.%I SET SCHEMA public', move.target_schema, move.table_name);
    END LOOP;

    FOR move IN
        SELECT table_name
          FROM (VALUES ('spring_session'), ('spring_session_attributes')) AS optional_tables(table_name)
         WHERE NOT EXISTS (
             SELECT 1 FROM back_office.schema_split_table_counts c
              WHERE c.table_name = optional_tables.table_name
         )
    LOOP
        IF to_regclass(format('back_office.%I', move.table_name)) IS NOT NULL THEN
            IF to_regclass(format('public.%I', move.table_name)) IS NOT NULL THEN
                RAISE EXCEPTION 'Refusing to overwrite public.%', move.table_name;
            END IF;
            EXECUTE format('ALTER TABLE back_office.%I SET SCHEMA public', move.table_name);
        END IF;
    END LOOP;

    IF to_regclass('back_office.branch_code_seq') IS NOT NULL THEN
        ALTER SEQUENCE back_office.branch_code_seq SET SCHEMA public;
    END IF;
END $$;

DROP TABLE back_office.schema_split_table_counts;
DROP SCHEMA back_office;
DROP SCHEMA common_operations;
COMMIT;