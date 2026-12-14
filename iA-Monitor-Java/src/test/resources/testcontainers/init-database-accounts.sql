-- Testcontainers only. Creates the five iA Hub database accounts before Liquibase runs.
-- In real environments infrastructure creates them with passwords from the secret store.
-- The passwords below are fixed, obviously fake values that exist only inside a throwaway test container.

CREATE ROLE ia_owner    LOGIN   PASSWORD 'test-only-ia-owner'  NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE ia_auth     LOGIN   PASSWORD 'test-only-ia-auth'   NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE ia_api      LOGIN   PASSWORD 'test-only-ia-api'    NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE ia_ingest   LOGIN   PASSWORD 'test-only-ia-ingest' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE ia_security NOLOGIN                                NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;

-- Migrations hand function ownership to ia_security, which needs membership
GRANT ia_security TO ia_owner;

-- ia_owner creates the core and access schemas, and Liquibase's tracking tables in public
DO $$
BEGIN
  EXECUTE format('GRANT CREATE ON DATABASE %I TO ia_owner', current_database());
END
$$;
GRANT CREATE ON SCHEMA public TO ia_owner;
