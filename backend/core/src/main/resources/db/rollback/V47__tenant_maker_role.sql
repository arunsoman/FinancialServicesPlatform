DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM back_office.user_roles ur
        JOIN back_office.roles r ON r.id = ur.role_id
        WHERE r.key = 'TENANT_MAKER'
    ) THEN
        RAISE EXCEPTION 'Cannot remove TENANT_MAKER while users are assigned; revoke assignments first';
    END IF;
    DELETE FROM back_office.roles WHERE key = 'TENANT_MAKER';
END $$;