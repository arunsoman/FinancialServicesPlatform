INSERT INTO back_office.roles (id, tenant_id, key, name, scope, version, created_at)
SELECT md5(t.id::text || ':TENANT_MAKER')::uuid, t.id, 'TENANT_MAKER', 'Tenant Maker', 'TENANT', 0, now()
  FROM back_office.tenants t
 WHERE t.type IN ('PSP','TENANT')
   AND NOT EXISTS (
       SELECT 1 FROM back_office.roles existing
        WHERE existing.tenant_id = t.id AND existing.key = 'TENANT_MAKER'
   )
ON CONFLICT (tenant_id, key) DO NOTHING;

WITH maker_permission_keys(permission_key, onboarding_only) AS (
    VALUES
        ('je.create', FALSE), ('je.view', FALSE), ('gl.account.create', FALSE), ('gl.account.view', FALSE),
        ('bank.account.create', FALSE), ('bank.account.view', FALSE), ('period.open', FALSE), ('period.close', FALSE),
        ('audit.view', FALSE), ('notification.view', FALSE), ('inventory.view', FALSE),
        ('inventory.sku.manage', FALSE), ('inventory.stock.upload', FALSE), ('digital.view', FALSE),
        ('digital.product.manage', FALSE), ('digital.voucher.upload', FALSE), ('digital.float.deposit', FALSE),
        ('digital.dispense', FALSE), ('je.post.immediate', FALSE), ('invoice.view', FALSE),
        ('invoice.create', FALSE), ('invoice.pay', FALSE), ('invoice.collect', FALSE), ('invoice.void', FALSE),
        ('kyc.review', FALSE), ('role.view', FALSE),
        ('org.onboard_child', TRUE), ('org.create', TRUE), ('screening.run', TRUE)
)
INSERT INTO back_office.role_permissions (role_id, permission_key)
SELECT maker.id, permission.permission_key
  FROM back_office.roles maker
  JOIN back_office.tenants tenant ON tenant.id = maker.tenant_id
  CROSS JOIN maker_permission_keys permission
  JOIN back_office.permissions catalog ON catalog.key = permission.permission_key
 WHERE maker.key = 'TENANT_MAKER'
   AND (NOT permission.onboarding_only OR tenant.sub_type IS DISTINCT FROM 'MERCHANT')
ON CONFLICT DO NOTHING;