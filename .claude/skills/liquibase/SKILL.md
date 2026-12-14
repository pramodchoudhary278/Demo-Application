---
name: liquibase
description: >
  Use when creating or changing the iA Hub database schema: Liquibase changesets, tables,
  sequences, constraints, indexes, row-level security policies, grants, partitioned history
  tables, reference data, test data, migration roles, and schema guard tests.
---

# Liquibase in iA Hub (PostgreSQL 18)

Liquibase owns the schema. Hibernate only checks it (`spring.jpa.hibernate.ddl-auto=validate`).
Read `multi-tenancy` (RLS) and `spring-data-jpa` (IDs, partitions) alongside this skill.

## Project decisions

- **XML changelogs**, one file per change, included explicitly from a master file.
- **Two database roles:**
  - `ia_hub_owner` owns the schema and runs migrations.
  - `ia_hub_app` is what the application connects as. It doesn't own anything and has no
    `BYPASSRLS`.
- **Every tenant- or server-owned table gets RLS, forced, with a policy, in the same changeset
  that creates it.**
- **Credentials come only from environment variables** (see `spring-boot`, Credentials).
- **Production migrations run as a separate deployment step.** The running application never holds
  the owner password.

## Files

```
src/main/resources/db/changelog/
├── db.changelog-master.xml
└── changes/
    ├── 0001-bootstrap-privileges.xml
    ├── 0002-create-tenant-and-server.xml
    ├── 0003-create-alert-rule.xml
    └── …

src/test/resources/db/changelog/
├── db.changelog-test.xml            includes the master, then test data
└── testdata/
    └── 0001-tenants-servers-users.xml
```

```xml
<!-- db.changelog-master.xml -->
<databaseChangeLog
    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
        http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">

    <include file="changes/0001-bootstrap-privileges.xml" relativeToChangelogFile="true"/>
    <include file="changes/0002-create-tenant-and-server.xml" relativeToChangelogFile="true"/>
    <include file="changes/0003-create-alert-rule.xml" relativeToChangelogFile="true"/>
</databaseChangeLog>
```

- **Use explicit `<include>`, never `includeAll`.** The order is visible and reviewed, not
  alphabetical by accident.
- **File names are `NNNN-short-description.xml`**, with a 4-digit number that increases. If two
  branches pick the same number, the one merged second renumbers **before** merging. Renumbering
  after it has run anywhere is not allowed.
- **Changeset `id` = `NNNN-<n>`** (`0003-1`, `0003-2`), and `author` = the developer's GitHub
  username. The id, author and file path together must be unique forever.
- **One logical change per changeset.** PostgreSQL DDL is transactional, so each changeset applies
  fully or not at all.

## Configuration (application.properties)

```properties
spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.xml
# Migrations run as the owner role, never as the application role
spring.liquibase.user=${DB_OWNER_USER}
spring.liquibase.password=${DB_OWNER_PASSWORD}
# Off by default: production runs migrations as a separate step
spring.liquibase.enabled=${LIQUIBASE_ENABLED:false}
```

- In `application-local.properties`: `spring.liquibase.enabled=true`.
- In tests: `spring.liquibase.enabled=true` and
  `spring.liquibase.change-log=classpath:db/changelog/db.changelog-test.xml`.
- **Production** runs migrations in the deployment pipeline before the new version starts. It uses
  the same JAR with `LIQUIBASE_ENABLED=true` and owner credentials, as a one-off job, or the
  Liquibase Maven plugin. The long-running application starts with `LIQUIBASE_ENABLED=false` and
  only has `DB_APP_*` credentials. Hosting is still open in the README; record the exact mechanism
  there once it's decided.
- **Never edit a changeset that has run anywhere.** Liquibase stores a checksum and fails on
  change; that is the protection, so don't silence it with `validCheckSum`. To change something,
  add a new changeset.

## Roles and privileges

**The roles themselves are not created by Liquibase.** `CREATE ROLE` needs superuser rights, and its
password would end up in Git. Infrastructure (a DBA or the hosting setup) creates `ia_hub_owner` and
`ia_hub_app`, with passwords from the secret store, and makes `ia_hub_owner` the owner of the
schema.

The first changeset grants the application role access to everything the owner creates from then
on:

```xml
<changeSet id="0001-1" author="pio-dev">
    <sql>
        ALTER DEFAULT PRIVILEGES FOR ROLE ia_hub_owner IN SCHEMA public
            GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ia_hub_app;
        ALTER DEFAULT PRIVILEGES FOR ROLE ia_hub_owner IN SCHEMA public
            GRANT USAGE, SELECT ON SEQUENCES TO ia_hub_app;
        REVOKE CREATE ON SCHEMA public FROM PUBLIC;
    </sql>
    <rollback>
        ALTER DEFAULT PRIVILEGES FOR ROLE ia_hub_owner IN SCHEMA public REVOKE ALL ON TABLES FROM ia_hub_app;
        ALTER DEFAULT PRIVILEGES FOR ROLE ia_hub_owner IN SCHEMA public REVOKE ALL ON SEQUENCES FROM ia_hub_app;
    </rollback>
</changeSet>
```

- **Narrow the grant per table** where the app must not do everything. Audit tables and the
  settings audit get `REVOKE UPDATE, DELETE … FROM ia_hub_app`, so the audit log is append-only.
- **Liquibase's own tables** (`databasechangelog`, `databasechangeloglock`) get
  `REVOKE ALL … FROM ia_hub_app`.

## Naming and types

| Object | Pattern | Example |
|---|---|---|
| Table | singular `snake_case` | `alert_rule`, `server_assignment` |
| Sequence | `<table>_seq`, `INCREMENT BY 50` | `alert_rule_seq` |
| Primary key | `pk_<table>` | `pk_alert_rule` |
| Foreign key | `fk_<table>_<referenced>` | `fk_alert_rule_server` |
| Unique | `uk_<table>_<columns>` | `uk_app_user_tenant_email` |
| Index | `idx_<table>_<columns>` | `idx_alert_rule_server_id` |
| Check | `ck_<table>_<rule>` | `ck_alert_rule_severity` |
| Policy | `rls_<table>_scope` | `rls_alert_rule_scope` |

| Data | PostgreSQL type | Never |
|---|---|---|
| IDs | `bigint` | `serial`, `identity`, `uuid` |
| Times | `timestamptz` | `timestamp` without time zone |
| Enums | `varchar(n)` + check constraint, matching `@Column(length = n)` | PostgreSQL `ENUM` types (hard to change) |
| Text | `varchar(n)` with the entity's length; `text` only for long free text | unbounded `varchar` for short fields |
| Flags | `boolean NOT NULL DEFAULT false` | `char(1)` |
| Measurements | `double precision` or `numeric(p,s)` | `real` |
| Flexible payloads | `jsonb` | `json`, or `text` holding JSON |

**Every name is explicit.** Never let PostgreSQL or Liquibase generate constraint or index names.

## Template: a server-owned table

```xml
<databaseChangeLog …>
    <changeSet id="0003-1" author="pio-dev">
        <comment>Alert rules per server, copied from rule group templates</comment>

        <createSequence sequenceName="alert_rule_seq" startValue="1" incrementBy="50"/>

        <createTable tableName="alert_rule">
            <column name="id" type="bigint" defaultValueSequenceNext="alert_rule_seq">
                <constraints primaryKey="true" primaryKeyName="pk_alert_rule" nullable="false"/>
            </column>
            <column name="version"     type="bigint"><constraints nullable="false"/></column>
            <column name="tenant_id"   type="bigint"><constraints nullable="false"/></column>
            <column name="server_id"   type="bigint"><constraints nullable="false"/></column>
            <column name="template_id" type="bigint"/>
            <column name="metric_key"  type="varchar(64)"><constraints nullable="false"/></column>
            <column name="operator"    type="varchar(8)"><constraints nullable="false"/></column>
            <column name="threshold_value" type="double precision"><constraints nullable="false"/></column>
            <column name="duration_seconds" type="integer"><constraints nullable="false"/></column>
            <column name="severity"    type="varchar(16)"><constraints nullable="false"/></column>
            <column name="enabled"     type="boolean" defaultValueBoolean="true"><constraints nullable="false"/></column>
            <!-- BaseEntity audit columns -->
            <column name="created_at"  type="timestamptz"><constraints nullable="false"/></column>
            <column name="created_by"  type="bigint"/>
            <column name="updated_at"  type="timestamptz"><constraints nullable="false"/></column>
            <column name="updated_by"  type="bigint"/>
        </createTable>

        <!-- Composite FK: a rule can never point at another client's server -->
        <addForeignKeyConstraint constraintName="fk_alert_rule_server"
            baseTableName="alert_rule" baseColumnNames="tenant_id,server_id"
            referencedTableName="server" referencedColumnNames="tenant_id,id"/>

        <createIndex indexName="idx_alert_rule_server_id" tableName="alert_rule">
            <column name="server_id"/>
        </createIndex>

        <sql>
            ALTER TABLE alert_rule ADD CONSTRAINT ck_alert_rule_severity
                CHECK (severity IN ('INFO', 'WARNING', 'CRITICAL'));

            ALTER TABLE alert_rule ENABLE ROW LEVEL SECURITY;
            ALTER TABLE alert_rule FORCE ROW LEVEL SECURITY;
            CREATE POLICY rls_alert_rule_scope ON alert_rule
              USING (server_id = ANY (string_to_array(nullif(current_setting('app.server_ids', true), ''), ',')::bigint[]))
              WITH CHECK (server_id = ANY (string_to_array(nullif(current_setting('app.server_ids', true), ''), ',')::bigint[]));
        </sql>

        <rollback>
            <dropTable tableName="alert_rule" cascadeConstraints="true"/>
            <dropSequence sequenceName="alert_rule_seq"/>
        </rollback>
    </changeSet>
</databaseChangeLog>
```

- **The referenced table needs a matching unique key.** `server` has
  `uk_server_tenant_id UNIQUE (tenant_id, id)` so the composite foreign key works.
- **Index every foreign-key column** that queries or deletes use. PostgreSQL doesn't do it for you.
- **Tenant-owned tables** (users, recipients, client settings) use the `tenant_scope` policy from
  `multi-tenancy`, with `app.all_tenants` and `app.tenant_ids`.
- **Global tables** (rule group templates, delivery providers, platform settings) have no
  `tenant_id` and no RLS. Their changeset says so in a `<comment>`, so a reviewer knows it's
  deliberate.
- **Every changeset has a `<rollback>`** unless Liquibase can generate it automatically (for
  example, `createTable` alone). Rollback is for local development and testing. Production fixes
  forward with a new changeset.

## Partitioned history tables

The parent table, its indexes, RLS and the first months of partitions come from Liquibase. Later
months come from the `PartitionMaintenanceJob` (see `spring-data-jpa`). **The application role
can't run DDL**, so the job calls functions that Liquibase creates, owned by `ia_hub_owner`:

```xml
<changeSet id="0010-2" author="pio-dev" runOnChange="true">
    <comment>Creates monthly partitions ahead; called daily by PartitionMaintenanceJob</comment>
    <createProcedure>
        CREATE OR REPLACE FUNCTION ia_create_history_partitions(months_ahead integer)
        RETURNS void
        LANGUAGE plpgsql
        SECURITY DEFINER
        SET search_path = public, pg_temp
        AS $$
        DECLARE
            parent text;
            m date;
            part text;
        BEGIN
            FOREACH parent IN ARRAY ARRAY['metric_history', 'collector_event', 'collector_health_history'] LOOP
                FOR i IN 0..months_ahead LOOP
                    m := date_trunc('month', now() + make_interval(months => i))::date;
                    part := format('%s_%s', parent, to_char(m, 'YYYY_MM'));
                    EXECUTE format(
                        'CREATE TABLE IF NOT EXISTS %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)',
                        part, parent, m, (m + interval '1 month')::date);
                    -- Only reachable through the parent, where RLS applies
                    EXECUTE format('REVOKE ALL ON %I FROM ia_hub_app', part);
                END LOOP;
            END LOOP;
        END;
        $$;
    </createProcedure>
    <sql>
        REVOKE ALL ON FUNCTION ia_create_history_partitions(integer) FROM PUBLIC;
        GRANT EXECUTE ON FUNCTION ia_create_history_partitions(integer) TO ia_hub_app;
    </sql>
</changeSet>
```

- **`SECURITY DEFINER` functions always set `search_path`** and take no free-text table names from
  the caller. The table list is fixed inside the function.
- **The app role gets no privileges on individual partitions.** Rows are read and written through
  the parent, which needs only the parent's privileges and applies its RLS. A native query against
  `metric_history_2026_12` directly is refused.
- **Retention** uses a second function, `ia_drop_history_partitions_before(date)`, built the same
  way. It drops only partitions fully older than the date, and nothing until retention is decided
  (see the README).
- **`runOnChange="true"`** is allowed only for `CREATE OR REPLACE` functions and views. Never use it
  for tables.

## Changing existing tables

The Hub may run old and new versions briefly side by side, and old collectors keep calling during
an upgrade. So changes are **expand, then contract**:

| Change | How |
|---|---|
| Add a column | Nullable, or `NOT NULL` with a default, in one changeset |
| Make a column `NOT NULL` | Release 1: add it nullable and fill it in the code. Changeset: backfill in batches. Release 2: `addNotNullConstraint` |
| Rename a column or table | Add the new one → copy → code uses the new one → drop the old one in a **later** release. Never `renameColumn` in one step |
| Drop a column | Code stops using it in release N; the changeset drops it in release N+1 |
| Change a type | New column + backfill + switch, as for a rename |
| Add an index on a big table | Its own changeset with `runInTransaction="false"` and `CREATE INDEX CONCURRENTLY … IF NOT EXISTS` |
| Change an RLS policy | `DROP POLICY` + `CREATE POLICY` in one changeset, with a test proving the old and new access |

- **Never run an `UPDATE` across history tables.** Fix the code, or let the data age out.
- **Backfill large tables in batches** (a loop in `plpgsql`, or a one-off job), never one statement
  locking millions of rows.
- **Every schema change updates the entity in the same commit.** `ddl-auto=validate` fails at
  startup if they disagree.

## Data in changesets

- **Reference data** (severities, default rule group templates, delivery providers) goes in its own
  changeset with `<insert>`, or `<loadData>` from a CSV next to the changelog. It never includes
  credentials, provider API keys or real client data.
- **No client (tenant) data in main changesets, ever.** Clients are created through the
  application's onboarding flow.
- **Test data lives only under `src/test/resources`**, in `db.changelog-test.xml`, so it can't reach
  production. Don't rely on Liquibase contexts for this: a run with no contexts set executes every
  changeset, test data included.

## Guard tests (mandatory)

Integration tests run the real changelog on Testcontainers PostgreSQL 18. These tests fail the
build when a schema rule is broken:

```java
@SpringBootTest
@Testcontainers
class SchemaGuardTest {

    private final JdbcTemplate jdbc;      // a JdbcTemplate on the OWNER role (test config), to read the catalogue

    SchemaGuardTest(@Qualifier("ownerJdbcTemplate") JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Test
    void everyTenantOrServerTableHasForcedRowLevelSecurity() {
        List<String> missing = jdbc.queryForList("""
            SELECT c.relname
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public'
              AND c.relkind IN ('r', 'p')
              AND NOT c.relispartition
              AND EXISTS (SELECT 1 FROM information_schema.columns col
                          WHERE col.table_schema = 'public' AND col.table_name = c.relname
                            AND col.column_name IN ('tenant_id', 'server_id'))
              AND NOT (c.relrowsecurity AND c.relforcerowsecurity
                       AND EXISTS (SELECT 1 FROM pg_policy p WHERE p.polrelid = c.oid))
            """, String.class);
        assertThat(missing).as("tables without forced RLS and a policy").isEmpty();
    }

    @Test
    void sequencesIncrementByFifty() {
        List<String> wrong = jdbc.queryForList("""
            SELECT sequencename FROM pg_sequences
            WHERE schemaname = 'public' AND increment_by <> 50
            """, String.class);
        assertThat(wrong).as("sequences not matching allocationSize = 50").isEmpty();
    }

    @Test
    void appRoleHasNoPrivilegesOnPartitionsOrLiquibaseTables() {
        List<String> exposed = jdbc.queryForList("""
            SELECT c.relname
            FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public'
              AND (c.relispartition OR c.relname IN ('databasechangelog', 'databasechangeloglock'))
              AND has_table_privilege('ia_hub_app', c.oid, 'SELECT,INSERT,UPDATE,DELETE')
            """, String.class);
        assertThat(exposed).as("objects the app role must not reach directly").isEmpty();
    }

    @Test
    void appRoleCannotBypassRowLevelSecurity() {
        Boolean bypass = jdbc.queryForObject(
            "SELECT rolbypassrls OR rolsuper FROM pg_roles WHERE rolname = 'ia_hub_app'", Boolean.class);
        assertThat(bypass).isFalse();
    }

    @Test
    void timestampsHaveTimeZones() {
        List<String> wrong = jdbc.queryForList("""
            SELECT table_name || '.' || column_name FROM information_schema.columns
            WHERE table_schema = 'public' AND data_type = 'timestamp without time zone'
            """, String.class);
        assertThat(wrong).isEmpty();
    }
}
```

The test container must create both roles before Liquibase runs. Use a container init script under
`src/test/resources` with **test-only** passwords that are generated in code or are fixed,
obviously fake values used only by Testcontainers. Never real values.

## Operations

- **A stuck lock** (`databasechangeloglock` left locked after a crash): check that no migration is
  running, then release it with the Liquibase `releaseLocks` command, as the owner role. Never delete
  rows by hand while a migration might be running.
- **Check before deploying:** run `update-sql` (or the Maven plugin's `updateSQL`) to see the SQL a
  release will execute, and attach it to the release for review.
- **Back up before a release** that contains a contract step (a dropped column or table).

## Gotchas

- Agent edits a changeset that already ran → add a new changeset; checksums protect history.
- Agent creates a tenant or server table without RLS, `FORCE` and a policy in the same changeset →
  the guard test fails.
- Agent uses `includeAll` → explicit `<include>` in order.
- Agent puts `CREATE ROLE` or a password in a changeset → roles are infrastructure; passwords are
  secrets.
- Agent runs migrations as `ia_hub_app`, or gives the running app owner credentials → owner only,
  as a separate step.
- Agent uses `serial`, `identity`, `uuid`, `timestamp` or PostgreSQL `ENUM` → `bigint` + sequence
  `INCREMENT BY 50`, `timestamptz`, `varchar` + check.
- Agent lets PostgreSQL name constraints → name every one.
- Agent adds a foreign key on `server_id` alone → composite `(tenant_id, server_id)`.
- Agent forgets the index on a foreign key → add it.
- Agent renames or drops a column in one release → expand, then contract.
- Agent creates an index on a large table inside a transaction → `CONCURRENTLY`, with
  `runInTransaction="false"`.
- Agent has the partition job run `CREATE TABLE` as the app role → call the `SECURITY DEFINER`
  function.
- Agent grants the app role direct access to partitions → revoke it; access goes through the parent.
- Agent puts test data in the main changelog, or relies on contexts → test-only changelog under
  `src/test`.
- Agent changes the schema without the entity, or the reverse → same commit; `validate` catches it.
- Agent writes YAML or SQL-format changelogs → XML, as the project standard.

## Official sources

- Liquibase changelog and changeset docs: https://docs.liquibase.com/concepts/changelogs/home.html
- PostgreSQL row security: https://www.postgresql.org/docs/current/ddl-rowsecurity.html
- PostgreSQL partitioning: https://www.postgresql.org/docs/current/ddl-partitioning.html
- PostgreSQL `SECURITY DEFINER` safety: https://www.postgresql.org/docs/current/sql-createfunction.html#SQL-CREATEFUNCTION-SECURITY
