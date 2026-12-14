---
name: spring-data-jpa
description: >
  Use when writing or changing iA Hub JPA entities, repositories, queries, projections,
  transactions, optimistic locking, link tables and composite keys, the Liquibase tables they map
  to, or the ingest write path. Covers Long sequence IDs, tenant/server-scoped queries, Lombok
  rules, transaction boundaries, JPA batch ingest, partitioned history tables, and agent mistakes.
---

# Spring Data JPA in iA Hub (Boot 4.2 / Hibernate 7 / PostgreSQL 18)

Spring Boot 4.2 manages the versions of Jakarta Persistence, Jakarta Validation, Hibernate ORM 7
and Lombok. Do not pin them yourself. Import `jakarta.persistence.*` and `jakarta.validation.*`,
never `javax.*`.

Read the `multi-tenancy` skill first. Every query in this skill runs inside an `AccessScope`.

## Project decisions

- **IDs are `Long`** (PostgreSQL `bigint`), generated from a pooled sequence per table. They can
  be guessed, so no row is ever loaded by ID alone; see Repositories.
- **JPA for all writes, including ingest.** No `JdbcTemplate` or `JdbcClient` writes.
- **Lombok, but only `@Getter` and a protected `@NoArgsConstructor`** on entities.
- **History tables are partitioned by month** on `collected_at`.
- **Liquibase owns the schema** (see the `liquibase` skill). Hibernate never creates or alters tables.
- **Config goes in `application.properties`**, never YAML.

## Configuration

```properties
# Fetch what the response needs in the service layer; no lazy loading in controllers or JSON
spring.jpa.open-in-view=false
# Liquibase creates tables; Hibernate only checks them
spring.jpa.hibernate.ddl-auto=validate
spring.jpa.properties.hibernate.jdbc.batch_size=50
spring.jpa.properties.hibernate.order_inserts=true
spring.jpa.properties.hibernate.order_updates=true
spring.jpa.properties.hibernate.jdbc.time_zone=UTC
# PgJDBC sends a batch as one multi-row insert
spring.datasource.hikari.data-source-properties.reWriteBatchedInserts=true
```

Put comments on their own line: in a `.properties` file, a `#` after a value becomes part of the
value. The transaction manager is `ScopedJpaTransactionManager` from the `multi-tenancy` skill. Do
not declare a second one.

## IDs

```java
@Id
@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "alert_rule_seq")
@SequenceGenerator(name = "alert_rule_seq", sequenceName = "alert_rule_seq", allocationSize = 50)
private Long id;
```

```sql
CREATE SEQUENCE alert_rule_seq START WITH 1 INCREMENT BY 50;
```

- **One sequence per table**, never a shared `hibernate_sequence`.
- **`allocationSize` must equal the sequence's `INCREMENT BY`.** If they differ, IDs collide or
  skip ranges; `ddl-auto=validate` catches some of these cases.
- **Never use `IDENTITY`.** The database assigns the ID during the insert, so Hibernate must send
  each row on its own, and insert batching silently turns off. That kills ingest performance.
- **Never use `AUTO` or `TABLE`.**
- Always use a `Long` wrapper, never `long`: `null` means "not saved yet".
- Composite-key rows (link tables) have assigned keys, not generated ones; see Link tables.

## Entity rules

```java
@Entity
@Table(name = "alert_rule")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AlertRuleEntity extends BaseEntity {   // audit columns (see spring-boot)

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "alert_rule_seq")
    @SequenceGenerator(name = "alert_rule_seq", sequenceName = "alert_rule_seq", allocationSize = 50)
    private Long id;

    @Version
    private Long version;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private Long tenantId;

    @Column(name = "server_id", nullable = false, updatable = false)
    private Long serverId;

    @Column(name = "template_id", updatable = false)
    private Long templateId;                 // copied from a rule group template; may be null

    @Embedded
    private Threshold threshold;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Severity severity;

    @Column(nullable = false)
    private boolean enabled;

    public static AlertRuleEntity fromTemplate(Long tenantId, Long serverId, RuleTemplateEntity template) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.tenantId = Objects.requireNonNull(tenantId);
        rule.serverId = Objects.requireNonNull(serverId);
        rule.templateId = template.getId();
        rule.threshold = template.getThreshold();
        rule.severity = template.getSeverity();
        rule.enabled = true;
        return rule;
    }

    public void changeThreshold(Threshold newThreshold, Severity newSeverity) {
        this.threshold = Objects.requireNonNull(newThreshold);
        this.severity = Objects.requireNonNull(newSeverity);
    }
}
```

Rules:

- **Names and base class:** `<Thing>Entity` in `entity/`, extending `BaseEntity` for audit
  columns. Insert-only entities don't extend it.
- **Scope columns:** every tenant-owned entity has `tenantId`, and every server-owned entity has
  `tenantId` and `serverId`. Both are `nullable = false, updatable = false` and are set from the
  `AccessScope`, never from a request body.
- **`@Version Long version`** on everything a person edits: server settings, schedules, alert rules,
  recipients, users and assignments. Ingest-only entities don't need it.
- **Enums:** `@Enumerated(EnumType.STRING)` with an explicit `length`. Never `ORDINAL`.
- **Times:** use `Instant` mapped to `timestamptz`. Monitoring rows store both `collected_at` (the
  IBM i clock) and `received_at` (the Hub clock), because they can differ.
- **Entities stay non-final**, with a protected no-arg constructor, static factories and behaviour
  methods instead of public setters. Initialize collections inline; they are never null.
- **Never records as entities.** Records are fine for DTOs and `@Embeddable` values such as
  `Threshold`.
- Validate request DTOs at the boundary (`@Valid`). Enforce entity rules inside behaviour methods.
- **Settings audit:** a method that changes settings returns, or records, what changed so the
  service can write the audit row in the same transaction (see `multi-tenancy`).

### Lombok

- Allowed on entities: `@Getter` and `@NoArgsConstructor(access = AccessLevel.PROTECTED)`.
- Never on entities: `@Data`, `@Setter`, `@EqualsAndHashCode`, `@ToString`, `@Builder`,
  `@AllArgsConstructor`. They create setters, break equality and trigger lazy loads.
- `@RequiredArgsConstructor` on services is fine. DTOs are records, so they don't need Lombok.

### equals and hashCode

- Generated `Long` IDs: keep default object identity.
- Override only where a stable natural key has a unique constraint (for example,
  `(tenant_id, email)` for users).
- Use `instanceof`, not `getClass()`. Read the other object through getters (`that.getEmail()`),
  never fields: a Hibernate proxy's fields are always null.
- Never include collections, mutable fields or associations in `equals`, `hashCode` or `toString`.

## DTOs

Never return entities from controllers. Map them to response records **inside the transaction**,
and return `version` for anything editable:

```java
public record AlertRuleDTO(Long id, Long serverId, Threshold threshold, String severity,
                                boolean enabled, Long version) {
    static AlertRuleDTO from(AlertRuleEntity r) {
        return new AlertRuleDTO(r.getId(), r.getServerId(), r.getThreshold(),
            r.getSeverity().name(), r.isEnabled(), r.getVersion());
    }
}
```

## Relationships

- **Between aggregates, use plain `Long` ID columns, not `@ManyToOne`.** That covers `Server`,
  `Tenant`, templates and users. The database's composite foreign keys enforce the link.
- **Inside one aggregate**, use `@ManyToOne(fetch = FetchType.LAZY, optional = false)` on the owning
  side, and `@OneToMany(mappedBy = …)` only when the parent must reach the children.
- To-one mappings are eager by default, so always set `LAZY`. Never use `FetchType.EAGER`.
- `orphanRemoval = true` only when the parent truly owns the child's lifecycle.
- No `@ManyToMany`. Model the link row as an entity (see Link tables).
- Never serialize lazy relationships to JSON.

## Link tables and composite keys

Use a composite key only for link rows, such as engineer ↔ server assignments or alert rule ↔
recipient. Everything else gets a `Long` sequence ID.

```java
@Embeddable
public record ServerAssignmentId(
    @Column(name = "server_id", nullable = false) Long serverId,
    @Column(name = "user_id", nullable = false) Long userId
) implements Serializable {
    public ServerAssignmentId {
        Objects.requireNonNull(serverId);
        Objects.requireNonNull(userId);
    }
}

@Entity
@Table(name = "server_assignment", indexes = {
    // PK (server_id, user_id) serves lookups by server; lookups by user need their own index
    @Index(name = "idx_server_assignment_user", columnList = "user_id")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ServerAssignmentEntity extends BaseEntity {

    @EmbeddedId
    private ServerAssignmentId id;

    @Version
    private Long version;                    // editable row; also marks it as new

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private Long tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "access_level", nullable = false, length = 16)
    private AccessLevel accessLevel;         // VIEWER or OPERATOR

    @Column(name = "settings_right", nullable = false)
    private boolean settingsRight;
}
```

- **The key class is a record** that `implements Serializable`, so `equals` and `hashCode` are
  correct and the key can't change.
- **Keys are assigned, never generated.** `@GeneratedValue` doesn't work inside `@EmbeddedId`.
- **Never change a key after persist.** Delete the row and insert a new one.
- **Put the most-filtered column first.** Add a separate index for any other column used alone.
- **Keys hold plain `Long`s**, matching the rule between aggregates, so `@MapsId` isn't needed.
- **New-state detection:** an editable link row gets `@Version Long`. An insert-and-delete-only link
  row (rule ↔ recipient) implements `Persistable` (see New-state detection). Without one of these,
  every insert runs a `SELECT` first, and an existing key is silently overwritten.
- Query parts of the key through the ID path: `findByIdServerIdIn(...)`, `Sort.by("id.userId")`.
  In URLs, expose the parts, never a serialized key.

## Repositories

Every repository method for tenant- or server-owned data takes the scope:

```java
public interface AlertRuleRepository extends JpaRepository<AlertRuleEntity, Long> {

    Optional<AlertRuleEntity> findByIdAndServerIdIn(Long id, Collection<Long> serverIds);

    List<AlertRuleView> findByServerIdAndEnabledTrue(Long serverId);   // caller ran scope.checkServer

    boolean existsByServerIdAndTemplateId(Long serverId, Long templateId);
}
```

- **In service code, never use the inherited `findById`, `findAll`, `getReferenceById`,
  `deleteById` or `existsById`** on tenant- or server-owned entities. Use scoped methods. RLS is the
  backstop, not the plan.
- Call `scope.checkServer(serverId)` before any method that takes a single `serverId`.
- Use derived queries for simple filters, and `@Query` for joins, keyset paging and complex
  conditions.
- Use projections (interfaces or records) for dashboards and lists.
- Use `exists...` instead of `find...().isPresent()`.
- Put `@EntityGraph` on a dedicated, named method (`findWithRecipientsByIdAndServerIdIn`). Never
  override `findById` or `findAll` with it.
- Named parameters without `@Param` rely on the `-parameters` compiler flag, which
  `spring-boot-starter-parent` sets. Keep the parent in the `pom.xml`, or add `@Param`.
- Native SQL is allowed only for PostgreSQL features JPQL lacks (time bucketing, partition
  maintenance). It must still filter by scope and use bind parameters, and it is listed in review.

### History queries

```java
@Query("""
    select new com.pio.iamonitor.dto.HistoryPointDTO(h.collectedAt, h.value)
    from MetricHistoryEntity h
    where h.serverId = :serverId
      and h.metricKey = :metricKey
      and h.collectedAt >= :from and h.collectedAt < :to
    order by h.collectedAt, h.id
    """)
List<HistoryPointDTO> findSeries(Long serverId, String metricKey, Instant from, Instant to, Limit limit);
```

- **Every history query has a bounded `collectedAt` range**, so PostgreSQL only reads the matching
  partitions.
- For charts spanning days or more, aggregate in SQL (`date_bin`, as native SQL) instead of loading
  every point into Java.
- For paging, use keyset on `(collected_at, id)` with `Limit`, never `OFFSET` on history.
- Ordinary list screens (users, rules, recipients) may use `Pageable` with a projection.
- Index: `(server_id, metric_key, collected_at)`, created on the partitioned parent.

## Transactions

```java
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)                      // default: no dirty checking
public class AlertRuleService {

    private final AlertRuleRepository rules;

    public AlertRuleDTO get(Long serverId, Long ruleId) {
        AccessScope scope = AccessScope.require();
        scope.checkServer(serverId);
        return rules.findByIdAndServerIdIn(ruleId, List.of(serverId))
            .map(AlertRuleDTO::from)            // map inside the transaction
            .orElseThrow(() -> new NotFoundException(ErrorMessageKeys.ALERT_RULE_NOT_FOUND_WITH_ID, ruleId));
    }

    @Transactional                                   // read-write for changes
    @PreAuthorize("@access.canEditSettings(#serverId)")
    public AlertRuleDTO changeThreshold(Long serverId, Long ruleId, ChangeThresholdRequestDTO req) { ... }
}
```

- `@Transactional` goes on services, never on controllers or repositories.
- It works only through the Spring proxy, so it is **ignored on `private` methods and on calls from
  another method of the same class**. Move the transactional method to another bean. Never fix
  this with self-injection: that is a circular reference, and Boot rejects it at startup.
- Only unchecked exceptions roll back by default. A method that throws checked exceptions declares
  `rollbackFor`.
- **No remote calls inside a transaction:** no email, Twilio, Teams or webhook calls. Alerts go
  through the delivery outbox table, and commands through the command table.
- Propagation, `REQUIRES_NEW`, record-then-reject, retries and after-commit effects are in
  `transactional-patterns`.

### Optimistic locking across HTTP requests

`@Version` only protects the window between this transaction's read and its commit. Across
requests, the client sends back the `version` it read, and the service compares it:

```java
public record ChangeThresholdRequestDTO(@NotNull @Valid Threshold threshold,
                                     @NotNull Severity severity,
                                     @NotNull Long version) {}

@Transactional
@PreAuthorize("@access.canEditSettings(#serverId)")
public AlertRuleDTO changeThreshold(Long serverId, Long ruleId, ChangeThresholdRequestDTO req) {
    AlertRuleEntity rule = rules.findByIdAndServerIdIn(ruleId, List.of(serverId))
        .orElseThrow(() -> new NotFoundException(ErrorMessageKeys.ALERT_RULE_NOT_FOUND_WITH_ID, ruleId));
    if (!req.version().equals(rule.getVersion())) {
        throw new ObjectOptimisticLockingFailureException(AlertRuleEntity.class, ruleId);
    }
    rule.changeThreshold(req.threshold(), req.severity());
    auditLog.recordChange(rule /* before/after */);
    return AlertRuleDTO.from(rules.saveAndFlush(rule));   // flushed: response has the new version
}
```

- Hibernate ignores a version copied onto a managed entity, so compare it; never copy it.
- `version` is `@NotNull` in every update request, so a missing one is 400, not a
  `NullPointerException`.
- Don't wrap `save()` in `try/catch` for locking failures. The `UPDATE` runs at flush or commit, so
  let the exception propagate and map `ObjectOptimisticLockingFailureException` to **409**.

### Bulk updates and deletes

```java
@Modifying(clearAutomatically = true, flushAutomatically = true)
@Query("""
    update AlertRuleEntity r set r.enabled = false, r.version = r.version + 1
    where r.serverId = :serverId and r.templateId = :templateId
    """)
int disableFromTemplate(Long serverId, Long templateId);
```

- Bulk JPQL skips the persistence context, callbacks, cascades and `@Version` checks. Bump
  `version` yourself.
- It is still filtered by scope (`serverId` checked by the caller), and RLS still applies.
- It writes **one audit row per affected row**, or one row listing the affected IDs.
- It is never used for history retention; drop partitions instead.

## Lazy loading

`open-in-view` is off, so touching a lazy association after the transaction throws
`LazyInitializationException`. Fix it in this order:

1. **A projection** with only the columns the response needs.
2. **A named `@EntityGraph` method** or `join fetch` for a bounded graph.
3. **Map inside the `@Transactional` service method**, never in the controller.

Never turn `open-in-view` back on. Create, update and delete are `@Transactional` from start to
finish: load, change, save and map the response in one persistence context.

N+1: never loop over entities and touch lazy associations. Dashboards that show many servers fetch
them in one query (`serverId in :serverIds`), not one query per server.

## Ingest with JPA

Ingest is the hottest path. It stays on JPA, so follow these rules exactly:

```java
@Transactional
public void ingest(CollectorBatchRequestDTO batch) {
    AccessScope scope = AccessScope.require();          // collector scope: exactly one server
    Long serverId = scope.singleServerId();
    Long tenantId = scope.singleTenantId();

    // Insert the batch log FIRST and flush: a concurrent resend waits on the unique index.
    // A duplicate-key failure here means "already saved": the caller acks again
    // (see transactional-patterns, Ingest specifics).
    batchLog.saveAndFlush(CollectorBatchLogEntity.received(tenantId, serverId, batch.batchId()));

    // 1. Current snapshots: one query, update in memory, batched UPDATEs at flush
    Map<String, ServerSnapshotEntity> current = snapshots.findByServerId(serverId).stream()
        .collect(toMap(ServerSnapshotEntity::getMetricKey, s -> s));
    for (Reading r : batch.latestReadings()) {
        current.computeIfAbsent(r.key(), k -> snapshots.save(ServerSnapshotEntity.create(tenantId, serverId, k)))
               .update(r.value(), r.collectedAt());
    }
    // Alerts: evaluated in memory; one PENDING outbox row per recipient and channel,
    // committed with the data (see transactional-patterns, delivery outbox)
    alertDeliveries.saveAll(alertRules.evaluate(tenantId, serverId, batch));
    entityManager.flush();
    entityManager.clear();                              // after this, nothing above is managed

    // 2. History: insert-only, flushed and cleared every batch_size rows
    Instant receivedAt = Instant.now();
    int n = 0;
    for (Reading r : batch.readings()) {
        entityManager.persist(MetricHistoryEntity.of(tenantId, serverId, r, receivedAt));
        if (++n % 50 == 0) { entityManager.flush(); entityManager.clear(); }
    }
    events.publishEvent(new AlertDeliveryDue(serverId));   // optional wake-up AFTER_COMMIT; the job is the guarantee
}
```

- **Acknowledge only after the transaction commits**, which means after `ingest` returns.
- **Idempotency:** the collector resends a batch when an ack is lost, so every batch carries a
  `batch_id`. `(server_id, batch_id)` has a unique constraint. The log row is inserted first, and a
  duplicate-key failure is answered with an ack and no write.
- **Insert-only entities** (`MetricHistoryEntity`, collector events, health history) are marked
  `@org.hibernate.annotations.Immutable` and have no `@Version` and no `@UpdateTimestamp`.
- **Use `persist` for new history rows.** IDs come from the sequence, so nothing is selected first.
- **Cap the batch size in the Collector API validation** (for example, 1,000 readings).
- **No lazy associations on ingest entities**, and no reads inside the history loop.
- Entities loaded before `clear()` are detached. Never touch them afterwards.

## Partitioned history tables

Partition by month on `collected_at`: metric history, collector events and collector health
history. Commands, settings and audit tables are not partitioned.

```sql
CREATE SEQUENCE metric_history_seq INCREMENT BY 50;
CREATE TABLE metric_history (
  id           bigint       NOT NULL DEFAULT nextval('metric_history_seq'),
  tenant_id    bigint       NOT NULL,
  server_id    bigint       NOT NULL,
  metric_key   varchar(64)  NOT NULL,
  value        double precision,
  collected_at timestamptz  NOT NULL,
  received_at  timestamptz  NOT NULL,
  PRIMARY KEY (id, collected_at),
  FOREIGN KEY (tenant_id, server_id) REFERENCES server (tenant_id, id)
) PARTITION BY RANGE (collected_at);
```

- **The primary key must include `collected_at`** (a PostgreSQL rule for partitioned tables). The
  entity still maps `@Id Long id` alone; the sequence keeps it unique. This is the one exception to
  the composite-key rules: never look up history by ID.
- **Create partitions ahead of time.** A daily system job (`PartitionMaintenanceJob`, system scope)
  calls `SELECT ia_create_history_partitions(3)`, a `SECURITY DEFINER` function from the `liquibase`
  skill, so at least the next 3 months are ready. The app role can't run DDL itself.
- **No `DEFAULT` partition.** If a partition is missing, inserts fail loudly, and the collector
  keeps the rows in `IA_OUTBOX`. Alert on the failure and on fewer than 2 months being ready.
- **Reject readings whose `collected_at` is far in the future or older than the oldest partition.**
- **Retention:** drop whole partitions, never `DELETE`. The period is still open in the README;
  until it is decided, the job drops nothing and logs what it would drop.
- RLS policies go on the parent table and apply to every partition (see `multi-tenancy`).

## New-state detection

Spring Data decides between `persist` (INSERT) and `merge` (SELECT, then UPDATE) by looking first
at a nullable `@Version`, then at a nullable ID.

- **Sequence-ID entities:** the ID is null until the insert, so this works by itself.
- **Assigned keys (every composite key):** the ID is never null, so use one of these:
  - **`@Version Long version`** for editable rows (a null version means new).
  - **`Persistable`** for insert-and-delete-only rows:

```java
@MappedSuperclass
public abstract class AssignedIdEntity<ID> implements Persistable<ID> {
    @Transient
    private boolean isNew = true;

    @Override public boolean isNew() { return isNew; }

    @PostPersist @PostLoad
    void markNotNew() { this.isNew = false; }
}
```

With either one, inserting an existing key fails with a constraint violation instead of
overwriting. Map that to **409**.

## Tests

Use `@DataJpaTest` with Testcontainers PostgreSQL 18, the real Liquibase changelog and the
application database role (RLS active). A mocked `@WebMvcTest` never sees a JPA proxy. Cover:

- Scoped repository methods return nothing for another server's ID.
- A stale `version` in an update request → 409. Two concurrent edits → one 409.
- An existing composite key on insert → constraint violation (409), not an overwrite.
- A relation change none → A, A → B and A → none, then mapping the response, against the real DB.
- Ingest of a 1,000-reading batch issues batched inserts (check the SQL log or Hibernate
  statistics), and a resent `batch_id` writes nothing.
- A rolled-back ingest leaves no `alert_delivery` rows; a committed one has one per recipient and channel.
- An insert into a month with no partition fails, and the partition job then makes it succeed.
- A history query with a time range touches only matching partitions (check `EXPLAIN`).

## Gotchas

- Agent uses `findById` from `JpaRepository` → use the scoped `findByIdAndServerIdIn`.
- Agent sets `tenantId` or `serverId` from the request body → take them from `AccessScope`.
- Agent uses `IDENTITY`, `AUTO`, `TABLE` or UUIDs → `Long` from a per-table pooled sequence.
- Agent sets `allocationSize` different from `INCREMENT BY` → duplicate or skipped IDs.
- Agent maps `@ManyToOne Server` or `@ManyToOne Tenant` → map `Long serverId` and `Long tenantId`.
- Agent puts `@Data`, `@Setter` or `@ToString` on entities → only `@Getter` and a protected no-arg
  constructor.
- Agent uses `FetchType.EAGER`, `ORDINAL` enums or a primitive `long version` → `LAZY`, `STRING`,
  `Long`.
- Agent omits `@Version` on an editable entity, or copies the client's version onto the entity →
  add it, and compare explicitly.
- Agent wraps `save()` in try/catch for optimistic locking → let it propagate and map it to 409.
- Agent puts `@Transactional` on a private method, or calls it from the same class → move it to
  another bean.
- Agent sends email, SMS, Teams or webhook calls inside a transaction → write outbox rows; the delivery job sends.
- Agent maps the response in the controller, or turns on `open-in-view` → map inside the service
  transaction.
- Agent overrides `findById` with `@EntityGraph` → use a dedicated, named method.
- Agent writes a composite key without `@Version` or `Persistable` → extra SELECTs and silent
  overwrites.
- Agent puts `@GeneratedValue` in an `@EmbeddedId`, or changes a key after persist → keys are
  assigned and fixed.
- Agent writes ingest without `flush`/`clear`, or touches entities after `clear()` → the session
  grows, or changes are lost.
- Agent acknowledges inside the transaction, or ignores `batch_id` → lost or duplicated history.
- Agent queries history without a time range, or with `OFFSET` → every partition is scanned.
- Agent deletes old history with `DELETE` or bulk JPQL → drop partitions.
- Agent runs `@Modifying` without `clearAutomatically` or without bumping `version` → stale reads,
  missed conflicts.
- Agent turns on `ddl-auto=update`, imports `javax.persistence.*`, or writes YAML → `validate`,
  `jakarta`, `.properties`.

## Verification scope

Illustrative code, not compiled against this repository. Target: Java 25, Spring Boot 4.2.0,
Hibernate ORM 7, PostgreSQL 18, Liquibase 5.0.4, Maven. The base package is `com.pio.iamonitor`, with company layered packages (see `spring-boot`).
