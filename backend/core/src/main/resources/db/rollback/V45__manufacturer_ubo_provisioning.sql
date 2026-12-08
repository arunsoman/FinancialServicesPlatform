-- Run before the V44 schema rollback; this table was introduced after the split migration.
DROP TABLE back_office.manufacturer_ubo_provisioning;