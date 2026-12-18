#!/bin/sh
set -eu

: "${ICP_APP_PASSWORD:?Set the application database password}"
: "${ICP_MIGRATOR_PASSWORD:?Set the migration database password}"

psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set ON_ERROR_STOP=on <<'SQL'
\getenv app_password ICP_APP_PASSWORD
\getenv migrator_password ICP_MIGRATOR_PASSWORD
BEGIN;
CREATE ROLE icp_app LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD :'app_password';
CREATE ROLE icp_migrator LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD :'migrator_password';
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO icp_app;
GRANT USAGE, CREATE ON SCHEMA public TO icp_migrator;
COMMIT;
SQL
