\getenv manufacturer_password FSP_MANUFACTURER_DB_PASSWORD

SELECT format('CREATE ROLE manufacturer_app LOGIN PASSWORD %L', :'manufacturer_password')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'manufacturer_app')
\gexec

SELECT 'CREATE DATABASE manufacturer_management OWNER manufacturer_app'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'manufacturer_management')
\gexec