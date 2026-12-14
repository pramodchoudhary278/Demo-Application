---
name: multi-tenancy
description: >
  Use when writing or reviewing iA Hub code that touches tenant or server scope: the Collector API
  token filter, Backend API access scope, Liquibase tables and PostgreSQL row-level security,
  ingest writes, commands, alerts, caches, scheduled jobs, or cross-tenant tests.
---

# Multi-Tenancy in iA Hub

iA Hub is a shared service: many client organizations (tenants) use one Hub, one backend and one
PostgreSQL 18 database. A leak between clients is a security incident. Treat tenant **and server**
scope as an authorization boundary, not a query convenience.

In this project "client" and "tenant" mean the same thing. Code uses `tenant_id`.

## Decided model

- **Shared schema.** Every tenant-owned table has `tenant_id`, and every server-owned table has
  `tenant_id` and `server_id`.
- **The application filters every query**, and **PostgreSQL row-level security (RLS)** is the
  backstop in case a query misses its filter.
- **Scope is a set of servers, not one tenant.** PIO engineers are assigned per server across many
  clients, so a request can cover servers in several tenants. A client user can be limited to
  selected servers within their own tenant.
- **Do not use Hibernate's `@TenantId` or `CurrentTenantIdentifierResolver`.** Both assume one
  tenant per session, and that does not fit engineers.

Do not change this model without a decision recorded in `docs/DECISIONS_AND_OPEN_QUESTIONS.docx`.

## Where scope comes from

The scope is resolved on the server on every request. Never take a tenant or server ID from a
header, query parameter or JSON body and trust it on its own.

| Caller | Authenticated by | Scope |
|---|---|---|
| Collector (`/collector/**`) | Per-collector token (stored hashed) | Exactly one server, plus that server's tenant |
| Client user | Signed-in user token | Own tenant; all its servers, or the selected ones |
| Client admin | Signed-in user token | Own tenant; all its servers |
| PIO engineer | Signed-in user token | Assigned servers only (they can be in several tenants) |
| Platform Admin | Signed-in user token | All tenants for clients, servers, users and settings. **No monitoring data** (empty server set) |
| System job | Job runner | Explicit, audited system scope; see Jobs |
| Authentication lookup | Nothing yet (runs inside the security chain) | `AccessScope.authenticating()`: accounts and credentials in all tenants, **no monitoring data**. Only in the `security` package, only to authenticate and resolve the real scope |

Rules:

- **Collector token:** look up token → collector → server → tenant. Reject the request if the
  collector is revoked or the server or tenant is inactive (401 for a bad token, 403 for inactive).
  Stamp every ingested row with the server and tenant **from the token**. If the payload names a
  different server, reject the whole batch and log a security event.
- **User token:** the token says who the user is, not what they can see. Load their role, tenant
  and server assignments from the database on each request. That way, removing an engineer from a
  server takes effect at once. At 20–30 servers this lookup is cheap. If you cache it, key the cache
  by user ID and clear it whenever an assignment changes.
- Missing authentication is **401**. Authenticated but out of scope is **403** for actions and
  **404** for reads of a specific server, so other clients' server IDs are not revealed.

## Carrying the scope

The backend runs on virtual threads (Java 25). Use `ScopedValue`, which is final in Java 25, and
not `ThreadLocal`. A `ScopedValue` cannot leak to the next request, because it is unbound when the
call returns.

```java
public record AccessScope(Kind kind, Long actorId, Set<Long> tenantIds,
                          Set<Long> serverIds,          // can see
                          Set<Long> operateServerIds,   // Operator, and client approved actions
                          Set<Long> settingsServerIds,  // server settings right, or client admin when allowed
                          boolean allTenants) {
    public static final ScopedValue<AccessScope> CURRENT = ScopedValue.newInstance();

    public static AccessScope require() {
        if (!CURRENT.isBound()) throw new IllegalStateException("No access scope bound");
        return CURRENT.get();
    }
    public Long singleServerId() {   // collector scope only; fails for user scopes
        if (kind != Kind.COLLECTOR) throw new IllegalStateException("Not a collector scope");
        return serverIds.iterator().next();
    }
    public Long singleTenantId() {   // collector scope only
        if (kind != Kind.COLLECTOR) throw new IllegalStateException("Not a collector scope");
        return tenantIds.iterator().next();
    }
    public void checkServer(Long serverId) {
        if (!serverIds.contains(serverId)) throw new ServerNotFoundException(serverId); // maps to 404
    }
}
```

`operateServerIds` and `settingsServerIds` are always subsets of `serverIds`. The `@access` bean in
the `spring-security-jwt` skill reads them. Client users always get an empty `settingsServerIds`.

Bind it in a filter after authentication and before `AuthorizationFilter`. Use one filter for
`/collector/**` and one for the Backend API, so neither runs twice:

```java
AccessScope scope = scopeResolver.forUser(authentication);   // DB lookup; 403 if user or tenant inactive
ScopedValue.where(AccessScope.CURRENT, scope).call(() -> { chain.doFilter(req, res); return null; });
```

- **Long poll (`GET /collector/get-requests`):** write it as a plain blocking method that runs on a
  virtual thread. Do not use `DeferredResult` or async servlet dispatch, because the scope is not
  bound on the async thread. Do not hold a transaction or database connection open while waiting.
- **Work handed to another thread** (alert sending, executors): pass the `AccessScope` explicitly
  and bind it again on the new thread. Never rely on it carrying over by itself.

## Row-level security (backstop)

At the start of every transaction, the Hub writes the current scope into PostgreSQL settings with
`set_config(..., true)`. Those settings reset at commit, so pooled connections stay clean.

```java
public final class ScopedJpaTransactionManager extends JpaTransactionManager {
    @Override
    protected void doBegin(Object tx, TransactionDefinition def) {
        super.doBegin(tx, def);
        AccessScope s = AccessScope.require();                    // no scope → no transaction
        EntityManagerFactoryUtils.getTransactionalEntityManager(obtainEntityManagerFactory())
            .createNativeQuery("""
                select set_config('app.tenant_ids', :t, true),
                       set_config('app.server_ids', :s, true),
                       set_config('app.all_tenants', :a, true)""")
            .setParameter("t", join(s.tenantIds()))
            .setParameter("s", join(s.serverIds()))
            .setParameter("a", s.allTenants() ? "on" : "off")
            .getSingleResult();
    }
}
```

The policies go in Liquibase changesets. Two patterns cover every table:

```sql
-- Server-owned tables: snapshots, history, collector events, collector health, commands, alert rules
ALTER TABLE server_snapshot ENABLE ROW LEVEL SECURITY;
ALTER TABLE server_snapshot FORCE ROW LEVEL SECURITY;
CREATE POLICY server_scope ON server_snapshot
  USING (server_id = ANY (string_to_array(nullif(current_setting('app.server_ids', true), ''), ',')::bigint[]))
  WITH CHECK (server_id = ANY (string_to_array(nullif(current_setting('app.server_ids', true), ''), ',')::bigint[]));

-- Tenant-owned tables: servers, users, recipients, client settings
CREATE POLICY tenant_scope ON alert_recipient
  USING (current_setting('app.all_tenants', true) = 'on'
         OR tenant_id = ANY (string_to_array(nullif(current_setting('app.tenant_ids', true), ''), ',')::bigint[]))
  WITH CHECK (current_setting('app.all_tenants', true) = 'on'
         OR tenant_id = ANY (string_to_array(nullif(current_setting('app.tenant_ids', true), ''), ',')::bigint[]));
```

- **Fail closed:** if a setting is missing, the comparison returns no rows. Never add a policy branch
  that allows access when the setting is empty.
- The Platform Admin has `all_tenants = on` and an empty server set, so the database itself enforces
  "Platform Admin sees no monitoring data".
- **Two database roles:** Liquibase runs as the schema owner, and the application connects as a
  separate role that has neither ownership nor `BYPASSRLS`.
- **Every changeset that adds a tenant- or server-owned table must also enable RLS, force it and
  add a policy in the same changeset.** A review rejects it otherwise.

## Schema rules

- IDs are `Long` (PostgreSQL `bigint`) from pooled sequences, so they can be guessed. Never load a
  row by ID alone: always add the scope (`findByIdAndServerIdIn(id, scope.serverIds())`). An ID from
  another client must give the same 404 as an ID that doesn't exist.
- Add `tenant_id` (and `server_id` where relevant) to every tenant- or server-owned table, even
  where it could be worked out through a join.
- Use composite foreign keys so a child row cannot point at another tenant's parent. For example,
  `server_snapshot(tenant_id, server_id)` references `server(tenant_id, id)`, and
  `alert_rule_recipient(tenant_id, …)` references both the rule and the recipient. This stops an
  alert rule in client A from linking to a recipient in client B.
- Include `tenant_id` in unique constraints that are unique within a client (names, email domains,
  recipient addresses).
- Global tables (rule group templates, delivery providers, platform settings) have no `tenant_id`
  and are written only by the Platform Admin. Copy a template into a per-server rule; never point a
  live rule at a shared row that a client admin could change.

## Flow-specific rules

- **Heartbeat reply:** return settings and schedule for the calling collector's server only.
- **Send / ingest:** write all rows of a batch in one transaction under the collector's scope, then
  acknowledge. Alert evaluation runs under the same scope.
- **Commands:** before writing a command, check that the user is an Operator on that server and
  that the client has approved actions. `get-requests` returns only commands whose `server_id`
  matches the calling collector. When a result comes back, check that it belongs to a command for
  that same server.
- **Settings changes:** check the server settings right (engineer) or the client admin allowance.
  Write the audit row (actor, tenant, server, before, after, time) in the same transaction as the
  change. Notify assigned engineers when a client admin makes the change.
- **Alerts:** load recipients only from the alerting server's tenant (Programmers.io-owned recipients
  for that client count as that tenant).
- **Frontend APIs:** list endpoints return only servers in scope. Never accept a list of server or
  tenant IDs from the browser as the filter; intersect any filter with the scope.

## Caches, jobs and observability

- **Caches:** include `tenant_id` and `server_id` in every cache key holding monitoring data or
  settings. Clear user-scope caches when assignments or roles change.
- **Jobs:** collector-offline checks, alert duration checks, retention purge and similar jobs run
  under `AccessScope.system(jobName)`. That scope is logged at start and end with the job name and
  the tenants it touched. Where a job acts for one tenant, check that the tenant and server are still
  active when the job runs. A captured ID only carries context; it does not authorize.
- **Support access:** there is no path for the Platform Admin to see monitoring data. Adding one
  needs a recorded decision, and every use must be audited (actor, tenant, reason, duration).
- **Metrics:** at current scale (tens of servers), tenant and server tags are fine. Revisit if
  tenants grow past a few hundred. Put user IDs in logs and traces, never in metric tags.

## Tests (required for any change in this area)

Use Testcontainers with PostgreSQL 18 and the real Liquibase changelog, connecting as the
application role, not the owner role. Cover:

- The same server name in two tenants, with no cross-reads, and guessed IDs from another tenant return 404.
- An engineer assigned to server A cannot read or command server B **in the same tenant**.
- An engineer assigned to servers in two tenants sees both and nothing else.
- A client user limited to selected servers cannot see the others.
- The Platform Admin gets zero rows from every monitoring table, even with a hand-written query.
- A collector token for server A posting data for server B is rejected and nothing is written.
- A command for server A is never returned to server B's long poll.
- A query run with no scope bound fails in the application and returns zero rows in the database.
- A user removed from a server loses access on the next request.
- Cache keys for two tenants differ, and system jobs log their scope.

## Gotchas

- Taking the tenant from a header or body instead of the token → derive it on the server, always.
- Scoping by tenant only → engineers and selected-server client users need **server** scope.
- A new table without an RLS policy → the backstop silently does not cover it.
- The application connecting as the schema owner → RLS is bypassed unless forced; use a separate role.
- `ThreadLocal`, `InheritableThreadLocal` or async dispatch for scope → use `ScopedValue` and bind
  it explicitly on new threads.
- A long poll holding a connection → the pool runs dry at a few dozen collectors.
- Linking rows across tenants (rule → recipient) → use composite foreign keys.

## Verification scope

The code here is illustrative and has not been compiled against this repository. Target: Java 25,
Spring Boot 4.2.0 (Hibernate 7, virtual threads, servlet stack, no Reactor), PostgreSQL 18,
Liquibase 5.0.4. Check against the actual code before copying.

## Official sources

- PostgreSQL row security policies: https://www.postgresql.org/docs/current/ddl-rowsecurity.html
- Scoped values (JEP 506, final in Java 25): https://openjdk.org/jeps/506
- Project design: `README.md`, `docs/ARCHITECTURE.docx`, `docs/ROLES_AND_DUTIES.docx`
