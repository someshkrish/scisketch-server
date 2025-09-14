-- Grant permissions for all future tables
ALTER DEFAULT PRIVILEGES
FOR ROLE flyway_user
IN SCHEMA public
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO schema_user;

-- It is also good practice to grant permissions on existing tables in case any
-- were missed by an earlier grant statement.
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO schema_user;

-- Grant permissions for all future sequences
ALTER DEFAULT PRIVILEGES
FOR ROLE flyway_user
IN SCHEMA public
GRANT USAGE ON SEQUENCES TO schema_user;

-- Grant permissions on existing sequences
GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO schema_user;
