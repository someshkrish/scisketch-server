## Pre Requisites
1. Java - 24
2. Postgres - 17
3. Dependency management - Maven
4. Database migration - Flyway
5. S3 for local setup - Minio
---
## Postgres Users To Be Created Manually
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
---
## Flyway Migration Scripts Purpose

| Migration File Name      | Purpose                                                                 |
|--------------------------|-------------------------------------------------------------------------|
| `V2__init_schema.sql`       | Create the database tables.                                             |
| `V3__transfer_roles.sql`    | Provide essential roles and privileges to the created tables and future tables, assigning ownership to `schema_user`. |
| `V4__apply_rls.sql`         | Apply Row-Level Security (RLS) policies to the created tables.         |
---
## Cloning And Hosting Server
1. After cloning run `mvn clean install` to download all dependencies
2. Start the spring boot server `mvn spring-boot:run`
3. On starting the server, default user would be created, that could be changed in `TestDataPopulator` class.
4. By default `dev` profile would be active.
---
## Disable Flyway and use hibernate to create tables (Not Recommended)
1. Set `spring.flyway.enabled=false` in application-dev.properties.
2. Set `app.db-init-mode=cold` for cold start in hibernate and `app.db-init-mode=warm` for warm start.
---
## Code Flow
Each user would be allocated a dedicated space range `10000000`. The space range associated for the user would be present in `data_space_ranges` table. For a table if the column should have a dynamic id generated based on the active range the user currently have, configure `@DynamicID`, in the entity declaration.
![img_2.png](img_2.png)

The last allocated space's end value would be present in application params table with key value `lastSpaceEnd`.
![img_4.png](img_4.png)

The RLS policy, currently would be applied to all tables created via `V2__init_schema` migration sql file. The RLS policy has been defined in `V4__apply_rls.sql` file. The script would create two policies for each table one for insert and another one for rest of the operations. The `transfer_roles` and `apply_rls` need to be applied during each schema migration process. This policy is skipped for the following tables `application_params,data_space_ranges,organizations,flyway_schema_history`.
Row-Level Security Policies (`pg_policies` Table)
![img_5.png](img_5.png)

| Schema   | Table         | Policy Name                     | Permissive | Roles   | Command | Policy Expression |
|----------|--------------|---------------------------------|------------|---------|---------|-------------------|
| public   | illustrations | illustrations_block_policy      | PERMISSIVE | {public}| ALL     | `((id >= 0 AND id <= 9999999) OR (COALESCE(current_setting('app.current_org_id'::text, true), ''::text) <> ''::text AND EXISTS (SELECT 1 FROM data_space_ranges r WHERE r.org_id = current_setting('app.current_org_id'::text, true)::bigint AND illustrations.id BETWEEN r.space_start_id AND r.space_end_id)))` |
| public   | illustrations | illustrations_block_insert_policy | PERMISSIVE | {public}| INSERT  | `((id >= 0 AND id <= 9999999) OR (COALESCE(current_setting('app.current_org_id'::text, true), ''::text) <> ''::text AND EXISTS (SELECT 1 FROM data_space_ranges r WHERE r.org_id = current_setting('app.current_org_id'::text, true)::bigint AND illustrations.id BETWEEN r.space_start_id AND r.space_end_id)))` |
| public   | users         | users_block_policy               | PERMISSIVE | {public}| ALL     | `((id >= 0 AND id <= 9999999) OR (COALESCE(current_setting('app.current_org_id'::text, true), ''::text) <> ''::text AND EXISTS (SELECT 1 FROM data_space_ranges r WHERE r.org_id = current_setting('app.current_org_id'::text, true)::bigint AND users.id BETWEEN r.space_start_id AND r.space_end_id)))` |
| public   | users         | users_block_insert_policy        | PERMISSIVE | {public}| INSERT  | `((id >= 0 AND id <= 9999999) OR (COALESCE(current_setting('app.current_org_id'::text, true), ''::text) <> ''::text AND EXISTS (SELECT 1 FROM data_space_ranges r WHERE r.org_id = current_setting('app.current_org_id'::text, true)::bigint AND users.id BETWEEN r.space_start_id AND r.space_end_id)))` |

Organizations table
![img_1.png](img_1.png)

Sample data in `Illustrations` table
![img_3.png](img_3.png)

In each request `X-Org-Id` header has to be set in the request headers with the org id, so that all the CRUD operations would be validated according to the RLS policy configured.
![img.png](img.png)

---
## Minio
1. Install minio and ensure it has started and running in http://localhost:9000
2. The minio url, user name and password are configured in S3Config class.

3. On accessing http://localhost:9000, you can access minio console
![img_6.png](img_6.png)

Ways To Test Minio:
1. In command prompt / terminal you can use `curl` to upload some sample images from your local file system to minio
`curl -F "file=@path/to/img.png" http://localhost:8080/test/s3/upload ` - `@` is important don't omit it. After this command you can see the img in Minio bucket.
![img_7.png](img_7.png)

---
## Generate a keystore file using this command for authentication operation
```
keytool -genkeypair \
  -alias jwt-key \
  -keyalg RSA \
  -keysize 2048 \
  -validity 3650 \
  -keystore jwt-keystore.jks \
  -storepass changeit \
  -keypass changeit \
  -dname "CN=JWT, OU=Security, O=SciSketch, L=City, S=State, C=IN"
```