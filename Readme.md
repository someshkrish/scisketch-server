## Setup
1. We need a flyway user to run flyway migration scripts.
2. We need a low privilege user to be connected with the server to execute commands.

## Create Flyway User

```sql
CREATE ROLE flyway_user WITH LOGIN PASSWORD 'Dragon@Sci01';

GRANT CONNECT ON DATABASE postgres TO flyway_user;
GRANT USAGE ON SCHEMA public TO flyway_user;
GRANT CREATE ON SCHEMA public TO flyway_user;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO flyway_user;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO flyway_user;
```

## Create a low privilege user
```sql
CREATE ROLE schema_user WITH LOGIN PASSWORD 'schema@123';
GRANT USAGE ON SCHEMA public TO schema_user;
```

## Flyway Migration Scripts Purpose

| Migration File Name      | Purpose                                                                 |
|--------------------------|-------------------------------------------------------------------------|
| `V2__init_schema.sql`       | Create the database tables.                                             |
| `V3__transfer_roles.sql`    | Provide essential roles and privileges to the created tables and future tables, assigning ownership to `schema_user`. |
| `V4__apply_rls.sql`         | Apply Row-Level Security (RLS) policies to the created tables.         |
