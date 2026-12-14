---
name: transactional-patterns
description: >
  Use when choosing or debugging iA Hub transaction boundaries: rollback rules, propagation,
  REQUIRES_NEW for security and failure records, optimistic-lock retries, the alert delivery
  outbox, command delivery, ingest idempotency, after-commit side effects, timeouts, and
  transaction tests.
---

# Transactions in iA Hub

Read `multi-tenancy` and `spring-data-jpa` first. Every transaction starts through
`ScopedJpaTransactionManager`, which needs an `AccessScope` to be bound: **no scope, no
transaction**.

## Boundaries

```java
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)                      // default for every method in the class
public class AlertRuleServiceImpl implements AlertRuleService {

    @Override
    @Transactional                                   // read-write for changes
    @PreAuthorize("@access.canEditSettings(#serverId)")
    public AlertRuleDTO changeThreshold(Long serverId, Long ruleId, ChangeThresholdRequestDTO req) { ... }
}
```

- **Transactions go on service implementation methods.** Never on controllers.
- **Spring Data's own repository transactions stay as they are.** Don't remove them, and don't add
  `@Transactional` to repository interfaces.
- **`readOnly = true` is a hint**, not protection. Authorization still comes from scope and
  `@PreAuthorize`, and write protection from RLS and the database role.
- **One request = one transaction** for a business change: the change, its settings audit row and
  any outbox rows commit together.
- **A database transaction never makes a remote call atomic.** Email, Twilio, Teams, webhooks and
  the collector are all outside it (see Side effects).
- **Default timeout:** `spring.transaction.default-timeout=30s`. Ingest sets a shorter timeout on its
  own method. No transaction stays open while waiting on anything external, including the long poll.
- **Isolation stays at PostgreSQL's default (READ COMMITTED).** Invariants are enforced by database
  constraints, not by raising isolation. One example is "every active server has at least one
  engineer with the settings right": the service checks it for a clear error message, and the
  database constraint catches the race.

## Rollback rules

- **Unchecked exceptions roll back. Checked exceptions commit** unless the method declares
  `rollbackFor`. Our `AppException`s are unchecked, so this is mostly automatic. Any method that
  throws a checked exception declares `rollbackFor` for it.
- **An `AppException` thrown inside a write transaction rolls back everything the transaction did
  before it.** This matters for "record, then reject" cases:

### Record-then-reject: the classic bug

```java
// ❌ BROKEN: the counter increment rolls back with the 401, so lockout never triggers
@Transactional
public AccessTokenDTO login(LoginRequestDTO req) {
    UserEntity user = users.findByEmail(req.email()).orElseThrow(...);
    if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
        user.recordFailedLogin();                    // rolled back...
        throw new UnauthorizedException(ErrorMessageKeys.AUTH_INVALID_CREDENTIALS);  // ...by this
    }
    ...
}
```

Fix it with **one** of these:

1. **Return an outcome, and throw after the transaction.** The transactional method returns a
   result (`LoginOutcome.failed()`), and the caller outside the transaction turns it into the
   exception.
2. **Write the record in its own transaction:** a separate bean with
   `@Transactional(propagation = REQUIRES_NEW)`.

This applies to:
- failed-login counters and lockout;
- **refresh-token reuse**: the family revocation must commit even though the response is 401;
- denied command attempts and other security events;
- the "partition missing" failure record in ingest.

## Propagation

| Propagation | Use in iA Hub |
|---|---|
| `REQUIRED` (default) | Almost everything |
| `REQUIRES_NEW` | Records that must survive a failed operation: security events, failed attempts, delivery-attempt results |
| `MANDATORY` | Helpers that must only run inside a caller's transaction (for example, the settings-audit writer) |
| `SUPPORTS`, `NOT_SUPPORTED`, `NEVER` | Not used |

- A `REQUIRED` method joining an outer transaction uses the outer one's settings (`readOnly`,
  timeout). A read-only outer transaction can't host a write.
- **Catching an inner failure doesn't clear rollback-only.** The outer commit then throws
  `UnexpectedRollbackException`. Don't catch and continue; let it fail, or move the inner work to
  `REQUIRES_NEW`.
- `REQUIRES_NEW` holds **a second connection** while the outer one waits. Never use it in a loop
  over many rows, and never in ingest's hot path.
- **Success records commit with the change, never in `REQUIRES_NEW`.** A settings audit row that
  says "threshold changed" must not survive a rollback of that change.
- **Never have a `REQUIRES_NEW` row reference a parent row from the outer, uncommitted
  transaction.**
- The `AccessScope` is still bound on the same thread, so `REQUIRES_NEW` gets the same scope.

## Self-invocation

`@Transactional`, `@PreAuthorize` and `@Retryable` all work through the Spring proxy:

- Calling another method on `this` skips all three.
- They do nothing on `private` methods.

Move the method to another bean. Never inject the bean into itself, because Boot rejects circular
references.

## Optimistic locking and retries

- **User edits are never retried automatically.** A stale `version` from Angular is a real conflict:
  return **409** so the user reloads (see `spring-data-jpa`).
- **System writes may retry:** command status updates (a collector result against an expiry job),
  collector health, snapshot updates in rare overlap. Use Spring Framework 7's own retry support, not
  the `spring-retry` library:

```java
@Configuration
@EnableResilientMethods
class ResilienceConfig {}

@Service
@RequiredArgsConstructor
public class CommandResultFacade {

    private final CommandResultService commandResultService;   // separate bean, @Transactional

    @Retryable(includes = ObjectOptimisticLockingFailureException.class,
               maxRetries = 3, delay = 50, jitter = 25)
    public void recordResult(CommandResultRequestDTO result) {
        commandResultService.recordResult(result);            // a fresh transaction per attempt
    }
}
```

- `@Retryable` goes on a method that **calls** the transactional method on another bean, and the
  facade itself holds no transaction. Otherwise each attempt joins the same rollback-only
  transaction.
- Retry only transient failures (optimistic lock, serialization failure, deadlock). Never retry
  validation errors, 403/404, or anything that already reached a client server.
- Never use `noRollbackFor` to "survive" an `OptimisticLockException`.

## Side effects after commit

### Alerts: the delivery outbox (required)

A critical alert, such as a QSYSOPR message waiting for a reply, must not be lost. Sending it from
an `AFTER_COMMIT` listener is **best effort only**: if the Hub restarts between commit and send, or
Twilio fails once, the alert is gone. So alerts use an **outbox table**:

1. **Inside the ingest transaction**, evaluating a rule writes one `alert_delivery` row per
   recipient and channel (`tenant_id`, `server_id`, `alert_id`, `recipient_id`, `channel`,
   `status = PENDING`, `attempts = 0`, `next_attempt_at`). It commits with the data, or not at all.
2. **The `AlertDeliveryJob`** (system scope) claims due rows in a short transaction:

   ```sql
   SELECT … FROM alert_delivery
   WHERE status = 'PENDING' AND next_attempt_at <= now()
   ORDER BY next_attempt_at
   LIMIT 50
   FOR UPDATE SKIP LOCKED
   ```

   It marks them `SENDING` and commits.
3. **The send happens outside any transaction.** Then a short transaction records the result:
   `SENT`, or back to `PENDING` with exponential backoff, or `FAILED` after the maximum number of
   attempts, which raises a platform alert.
4. **To deliver fast**, an `AFTER_COMMIT` listener may wake the job right away. The polling job
   remains the guarantee, so a lost wake-up only delays an alert.

Rules:
- **Each recipient and channel is its own row**, so one failing webhook never blocks others or other
  clients.
- **Delivery is at-least-once.** Send `alert_delivery.id` as the webhook idempotency key, and accept
  a rare duplicate SMS or email.
- **`SENDING` rows older than a timeout go back to `PENDING`** (the Hub crashed mid-send).
- This is a table in PostgreSQL, not the message queue the README rules out for V1.

### Commands to IBM i: the command table is the outbox

- **Writing a command row is the only thing the user's transaction does.** It returns 202.
- **`GET /collector/get-requests`** claims commands for the calling server in a short transaction
  (`FOR UPDATE SKIP LOCKED`, status `QUEUED → DELIVERED`), commits, then returns them. The wait
  happens before, with no transaction open.
- **Statuses:** `QUEUED → DELIVERED → SUCCEEDED | FAILED`, plus `EXPIRED` (never delivered in time)
  and `UNKNOWN` (delivered, no result in time).
- **Never redeliver a `DELIVERED` command automatically.** `END_JOB` run twice is not harmless.
  `UNKNOWN` needs a person to decide. The collector must also ignore a command ID it has already run
  (note this for the collector team).

### Other best-effort effects

Use `@TransactionalEventListener(phase = AFTER_COMMIT)` only where losing the effect is acceptable,
such as cache eviction or waking a job.
- A listener that writes to the database delegates to a `REQUIRES_NEW` bean.
- A listener on another thread rebinds the `AccessScope` (see `multi-tenancy`).
- Without an active transaction, the listener is skipped by default.
- `@Async` does not make delivery durable.

## Ingest specifics

- **One transaction per batch**, with the acknowledgement sent only after it commits (see
  `spring-data-jpa`).
- **Insert the `(server_id, batch_id)` log row first, and flush.** A concurrent resend of the same
  batch then waits on the unique index. If the other transaction committed, the insert fails with a
  duplicate key: treat that as "already saved" and send the ack again. If the other rolled back, this
  one proceeds.
- **No `REQUIRES_NEW`, no remote calls, no retries inside ingest.** A failed batch rolls back as a
  whole, and the collector keeps the rows in `IA_OUTBOX` and resends.

## Tests

- **Test through Spring proxies** (`@SpringBootTest`), never with a service built with `new`.
- **Don't put `@Transactional` on integration test methods** that check commit behaviour. The
  test-wide rollback hides `AFTER_COMMIT` listeners, outbox rows and `REQUIRES_NEW` effects. Check
  committed data in a fresh transaction (`TransactionTemplate`) and clean up explicitly.
- Required cases:
  - a failed login increments the counter, and the account locks after N failures;
  - refresh-token reuse revokes the family even though the response is 401;
  - a rolled-back ingest creates no `alert_delivery` rows; a committed one creates one per recipient
    and channel;
  - the delivery job retries with backoff, isolates a failing recipient, and recovers stuck
    `SENDING` rows;
  - a command is delivered once, even with two concurrent long polls for the same server;
  - a concurrent duplicate `batch_id` gives one write and two acks;
  - a checked exception with and without `rollbackFor`;
  - a retry facade gets a fresh transaction per attempt.

## Gotchas

- Agent records a failure and then throws in the same transaction → the record rolls back. Return
  an outcome, or use `REQUIRES_NEW`.
- Agent sends alerts from `AFTER_COMMIT` and calls it done → use the outbox; a listener only wakes
  the job.
- Agent calls email, Twilio, Teams, webhooks or anything remote inside a transaction → outside,
  after commit.
- Agent auto-retries a user's stale edit → 409; only system writes retry.
- Agent redelivers a `DELIVERED` command → never; mark it `UNKNOWN`.
- Agent writes a success audit row in `REQUIRES_NEW` → it commits with the change.
- Agent catches an inner exception and carries on → `UnexpectedRollbackException` at commit.
- Agent adds `@Transactional` on a private method or calls it via `this` → move it to another bean.
- Agent adds `spring-retry` → Spring Framework's `@Retryable` and `@EnableResilientMethods`.
- Agent puts `@Retryable` on the transactional method itself → put it on a separate facade with no
  transaction.
- Agent raises isolation to SERIALIZABLE to protect an invariant → use a database constraint.
- Agent uses `readOnly` as security → it's a hint; scope, rights and RLS are the security.
- Agent puts `@Transactional` on commit-behaviour tests → the rollback hides what is being tested.

## Official sources

- Transaction propagation: https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/tx-propagation.html
- `TransactionalEventListener`: https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/transaction/event/TransactionalEventListener.html
- Optimistic-lock rollback (Jakarta Persistence 3.2): https://jakarta.ee/specifications/persistence/3.2/apidocs/jakarta.persistence/jakarta/persistence/optimisticlockexception
- PostgreSQL `SELECT … FOR UPDATE SKIP LOCKED`: https://www.postgresql.org/docs/current/sql-select.html#SQL-FOR-UPDATE-SHARE
