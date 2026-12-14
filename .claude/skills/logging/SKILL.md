---
name: logging
description: >
  Use whenever iA Hub backend code logs anything, or when changing logback-spring.xml, log levels,
  rolling rules, MDC request context, or security event logging. Covers Lombok @Slf4j, what to log
  at which level, what must never be logged, log injection, and the logging guard test.
---

# Logging in iA Hub

## Project decisions

- **Lombok `@Slf4j` on every class that logs.** No `LoggerFactory.getLogger(...)`, no
  `System.out`, no `printStackTrace()`.
- **The config file is `src/main/resources/logback-spring.xml`, not `logback.xml`.** Spring Boot
  reads `logback.xml` before it has loaded `application.properties`, so `<springProfile>` and
  `<springProperty>` don't work in it.
- **Appenders and rolling rules live in `logback-spring.xml`; levels live in
  `application.properties`.**
- **Three rolling files**, all rotated daily and by size, gzipped, and capped by age and total size:

| File | Contents | Kept |
|---|---|---|
| `logs/ia-hub.log` | everything at the configured level | 30 days, 5 GB total |
| `logs/ia-hub-error.log` | `ERROR` only | 30 days, 1 GB total |
| `logs/ia-hub-security.log` | security events (logger `SECURITY_EVENTS`) | 90 days, 2 GB total |

Archives go to `logs/archive/<name>.<yyyy-MM-dd>.<n>.log.gz`. Every environment except `test` also
logs to the console (stdout) for the hosting platform. The `test` profile logs only `WARN` to the
console.

## Lombok

```java
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertDeliveryServiceImpl implements AlertDeliveryService {

    @Override
    public void deliver(AlertDeliveryEntity delivery) {
        log.debug("Delivering alert {} via {} to recipient {}",
            delivery.getAlertId(), delivery.getChannel(), delivery.getRecipientId());
        ...
    }
}
```

`lombok.config` at the repository root fixes the field to `private static final Logger log`. It
makes `@Data` and the other logging annotations (`@Log4j2`, `@CommonsLog`, …) compile errors.

## How to write a log line

```java
log.info("Server {} registered for client {}", server.getId(), server.getTenantId());   // ✅ placeholders
log.warn("Batch {} rejected for server {}: {}", batchId, serverId, ex.getMessageKey()); // ✅ key, not text
log.error("Alert delivery {} failed permanently", delivery.getId(), ex);                // ✅ exception LAST

log.info("Server " + server.getId() + " registered");      // ❌ concatenation: always builds the string
log.error("Failed: {}", ex.getMessage());                   // ❌ loses the stack trace
log.error("Failed: {} {}", ex.getMessage(), ex.getStackTrace()); // ❌ prints an array reference
log.error("Failed", ex); throw ex;                          // ❌ logged twice: log OR rethrow, not both
```

- **Use `{}` placeholders**, never string concatenation.
- **Pass the exception as the last argument, with no `{}` for it.** SLF4J then prints the full stack
  trace.
- **Log or rethrow, not both.** The place that handles the exception logs it.
  `GlobalExceptionHandler` logs everything that reaches it.
- **Guard expensive arguments** with `if (log.isDebugEnabled())` only when building them really
  costs something. Placeholders already avoid most of the cost.
- **IDs, not objects.** Log `rule.getId()`, never `rule`: an entity's `toString()` can trigger lazy
  loading or print fields that must not be logged.

## Levels

| Level | When | iA Hub examples |
|---|---|---|
| `ERROR` | Something failed and a person must look at it | Unexpected 500; alert delivery `FAILED` after the last retry; partition missing; Liquibase failure |
| `WARN` | Handled, but abnormal or worth noticing | A 4xx from `AppException` (key only, no stack); a retry; collector batch rejected; stale `SENDING` deliveries reset |
| `INFO` | Important business or lifecycle events, rarely | Startup; server registered; collector first connected; command queued, delivered, finished; settings changed (IDs only) |
| `DEBUG` | Detail for diagnosing, off in production | Batch sizes; scope resolution; claim queries; heartbeat handling |
| `TRACE` | Never enabled outside a developer's machine | |

**Ingest and heartbeats are high volume** (≈2 requests a second at 30 servers), so they log at
`DEBUG` per request. Only failures go higher.

## Never log

- **Credentials:** passwords, access tokens, refresh tokens, collector tokens, install codes,
  invitation and reset links, the JWT signing key, Twilio and SMTP credentials, webhook signing
  secrets.
- **Webhook and Teams URLs.** Teams webhook URLs carry their secret inside the URL. Log the
  recipient ID instead.
- **Personal data:** email addresses, phone numbers and names. Log the user ID or recipient ID.
  Login failures log the user ID if it's known, otherwise the client IP, never the typed email.
- **Bodies:** no request or response bodies, no collector batch contents, no `Authorization` or
  `Cookie` headers, no query strings (they may hold data).
- **Client monitoring data at INFO or above:** QSYSOPR message text, job names and metric values
  stay in the database. Log their IDs. `DEBUG` may include them locally.
- **SQL parameters:** `org.hibernate.orm.jdbc.bind` stays `OFF` everywhere except a developer's own
  machine.

If a value might be sensitive, don't log it. A missing detail costs a little time; a leaked token
in a log file is a security incident.

## Log injection

Collector values (QSYSOPR text, job names, user names) and HTTP input can contain line breaks that
would fake extra log lines. `logback-spring.xml` replaces `CR` and `LF` in every message
(`%replace(%msg){'[\r\n]+', ' | '}`), so don't remove that. Stack traces stay multi-line on purpose.

## Request context (MDC)

Every log line carries the context fields that `logback-spring.xml` prints: `requestId`, `userId`,
`collectorId`, `tenantId`, `serverId`, `jobName`.

```java
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String incoming = req.getHeader("X-Request-Id");
        String requestId = incoming != null && SAFE_ID.matcher(incoming).matches()
            ? incoming : UUID.randomUUID().toString();
        MDC.put("requestId", requestId);
        res.setHeader("X-Request-Id", requestId);
        try {
            chain.doFilter(req, res);
        } finally {
            MDC.clear();                    // the thread may serve another request next
        }
    }
}
```

- **The scope filters** (see `multi-tenancy`) add `userId` or `collectorId`, plus `tenantId` and
  `serverId` when the scope covers exactly one, right after resolving the scope.
- **Engineers spanning several clients** get no `tenantId` in the MDC. The `serverId` from the path
  is enough.
- **Always clear in `finally`.** MDC is thread-local, and the next request on that thread must not
  inherit it.
- **Work handed to another thread** (alert delivery, executors, after-commit listeners) copies the
  MDC with a `TaskDecorator` (`MDC.getCopyOfContextMap()`, set it on the new thread, clear it after),
  alongside rebinding the `AccessScope`.
- **Jobs** put `jobName` (and `tenantId`/`serverId` per item where relevant) in the MDC, and clear it
  when done.
- Angular may send `X-Request-Id`. Anything that isn't 8–64 letters, digits and dashes is replaced
  with a new UUID, so the header can't inject text into logs.

## Security events

Security events go to their own logger and file, kept for 90 days:

```java
@Slf4j(topic = "SECURITY_EVENTS")
@Component
public class SecurityEventLogger {

    public void loginFailed(Long userIdOrNull, String clientIp) {
        log.warn("event=LOGIN_FAILED user={} ip={}", userIdOrNull, clientIp);
    }
    public void accountLocked(Long userId) {
        log.warn("event=ACCOUNT_LOCKED user={}", userId);
    }
    public void refreshTokenReuse(Long userId, String familyId) {
        log.warn("event=REFRESH_TOKEN_REUSE user={} family={}", userId, familyId);
    }
    public void outOfScopeAccess(Long userId, Long serverId) {
        log.warn("event=OUT_OF_SCOPE user={} server={}", userId, serverId);
    }
    public void collectorServerMismatch(Long collectorId, Long claimedServerId) {
        log.warn("event=COLLECTOR_SERVER_MISMATCH collector={} claimed_server={}", collectorId, claimedServerId);
    }
    public void commandDenied(Long userId, Long serverId, String action) {
        log.warn("event=COMMAND_DENIED user={} server={} action={}", userId, serverId, action);
    }
}
```

- **Always use `event=NAME key=value` format**, so the file is easy to search and alert on.
- **Also log:** successful logins, sign-out everywhere, invitations used, collector registered and
  revoked, role or assignment changes, and Platform Admin actions.
- **This file is not the audit log.** Settings changes and commands are audited in the database (see
  `multi-tenancy`, `transactional-patterns`); the security log is for monitoring and investigation.
- **The security logger is synchronous and never drops events.** The main file log is asynchronous
  and may drop events under extreme load.

## Configuration (application.properties)

```properties
# ---------- Logging ----------
logging.file.path=${LOG_PATH:logs}
app.logging.max-file-size=100MB
app.logging.max-history=30
app.logging.total-size-cap=5GB
app.logging.security-max-history=90

logging.level.root=INFO
logging.level.com.pio.iamonitor=INFO
logging.level.org.hibernate.SQL=WARN
logging.level.org.hibernate.orm.jdbc.bind=OFF
logging.level.liquibase=INFO
```

In `application-test.properties`, `logging.level.root=WARN` (property levels override the XML).

In `application-local.properties`:

```properties
logging.level.com.pio.iamonitor=DEBUG
# Uncomment only while debugging a query on your own machine:
# logging.level.org.hibernate.SQL=DEBUG
```

- Add `logs/` to `.gitignore`.
- In containers, stdout is what the platform collects. The rolling files need a mounted volume to
  survive a restart. That decision belongs with hosting (still open in the README).
- Change levels at runtime only through the Actuator `loggers` endpoint on the internal management
  port, never exposed publicly (see `spring-security-review`).

## Guard test (mandatory)

```java
class LoggingConventionsTest {

    private static final Pattern FORBIDDEN = Pattern.compile(
        "System\\.(out|err)\\.print|\\.printStackTrace\\(|LoggerFactory\\.getLogger\\(|"
        + "java\\.util\\.logging|org\\.apache\\.logging\\.log4j|getStackTrace\\(\\)\\s*\\)");

    @Test
    void mainCodeUsesSlf4jThroughLombokOnly() throws IOException {
        List<String> problems = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    if (FORBIDDEN.matcher(lines.get(i)).find()) {
                        problems.add(file + ":" + (i + 1));
                    }
                }
            }
        }
        assertThat(problems).as("use @Slf4j and pass exceptions as the last argument").isEmpty();
    }

    @Test
    void logbackConfigIsTheSpringVariant() {
        assertThat(Path.of("src/main/resources/logback-spring.xml")).exists();
        assertThat(Path.of("src/main/resources/logback.xml")).doesNotExist();
    }
}
```

## Gotchas

- Agent creates `logback.xml` → it must be `logback-spring.xml`, or the profiles and properties in it
  are ignored.
- Agent writes `LoggerFactory.getLogger(...)` → `@Slf4j`, or `@Slf4j(topic = "SECURITY_EVENTS")`.
- Agent uses `System.out` or `printStackTrace()` → `log.…`.
- Agent logs `ex.getMessage()` or `ex.getStackTrace()` → pass `ex` as the last argument.
- Agent logs and rethrows → do one or the other.
- Agent logs a token, password, webhook URL, email or phone number → log an ID.
- Agent logs request or response bodies, or a whole entity → IDs only.
- Agent logs every heartbeat or batch at `INFO` → `DEBUG`.
- Agent enables `org.hibernate.orm.jdbc.bind` outside their own machine → it prints query values.
- Agent forgets `MDC.clear()`, or loses the MDC on async threads → `finally`, plus a `TaskDecorator`.
- Agent removes the CR/LF `%replace` from the pattern → collector text can forge log lines.
- Agent puts levels in `logback-spring.xml` per environment → levels belong in properties files.
- Agent writes YAML → `application.properties`.
