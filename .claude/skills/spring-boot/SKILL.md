---
name: spring-boot
description: >
  Start here for any iA Hub backend work (Java 25, Spring Boot 4.2, Maven). Covers project
  structure, Boot 4 starters, coding rules, configuration, the build-and-test workflow, and which
  specialised skill to load for data access, security, tenancy, REST, messages, or a review.
---

# iA Hub Backend (Spring Boot 4.2)

iA Hub is the central part of iA Monitor: a shared service, run by Programmers.io, that receives
data from collectors on client IBM i servers, stores it in PostgreSQL 18, shows it to users, sends
alerts and queues commands. Read `README.md` for the product and `docs/` for detail.

## Which skill to load

| Task | Skill |
|---|---|
| Starting any ticket: IAMTR ID, branch name, commits, PR title and body | `ia-monitor-conventions` |
| Anything that touches tenant or server data, scope, RLS, jobs, caches | `multi-tenancy` (always, alongside the others) |
| Entities, repositories, queries, ingest, partitions | `spring-data-jpa` |
| Changesets, tables, constraints, RLS policies, grants, migration roles | `liquibase` |
| Transaction boundaries, rollback, `REQUIRES_NEW`, retries, alert outbox, command delivery | `transactional-patterns` |
| Login, tokens, filter chains, collector authentication, `@PreAuthorize` | `spring-security-jwt` |
| Controllers, `ApiResponse`, exceptions, status codes, URLs, paging, collector versioning | `rest-api-conventions` |
| Any user-facing text, error codes, alert text | `messages` |
| Logging, `logback-spring.xml`, MDC, security event log | `logging` |
| An explicit security review or hardening task | `spring-security-review` |

When two skills seem to disagree, the more specific one wins, and `multi-tenancy` wins on scope.

## Stack

| Layer | Choice |
|---|---|
| Language | Java 25 (virtual threads, `ScopedValue`, records) |
| Framework | Spring Boot 4.2.0, Spring Framework 7, Spring Security 7, Hibernate ORM 7, Jackson 3 |
| Database | PostgreSQL 18, Liquibase (via `spring-boot-starter-liquibase`) |
| Build | Maven with `spring-boot-starter-parent`, so Boot manages every version it knows |
| Style | Servlet stack (Spring MVC) on virtual threads. **No WebFlux, no Reactor, no R2DBC.** |
| Not in V1 | Message queue, Spring Cloud, Kubernetes manifests, Spring AI, Flyway |

## Boot 4 starters

Never generate the Boot 3 names.

| Need | Starter (Boot 4) | Not this |
|---|---|---|
| REST | `spring-boot-starter-webmvc` | `spring-boot-starter-web` |
| JPA | `spring-boot-starter-data-jpa` | |
| Validation | `spring-boot-starter-validation` | |
| Security | `spring-boot-starter-security` + `spring-boot-starter-security-oauth2-resource-server` | `spring-boot-starter-oauth2-resource-server`, jjwt |
| Migrations | `spring-boot-starter-liquibase` | `liquibase-core` on its own, Flyway |
| Health, metrics | `spring-boot-starter-actuator` | |
| Email alerts | `spring-boot-starter-mail` | |
| Database driver | `org.postgresql:postgresql` (runtime) | |
| Lombok | `org.projectlombok:lombok` (optional, version from Boot) | |
| Tests | `spring-boot-starter-test`, plus `spring-boot-starter-<technology>-test` per technology (for example `spring-boot-starter-webmvc-test`), `spring-boot-testcontainers`, Testcontainers PostgreSQL, `spring-security-test` | `@MockBean` |

Libraries Boot doesn't manage (the Twilio SDK, for example) get an explicit version in a
`<properties>` entry, never inline. Spring Retry is no longer managed by Boot; use Spring
Framework's own retry support.

## Project structure (company architecture)

Layered packages, as in the company's standard projects:

```
com/pio/iamonitor/
├── IaHubApplication.java
├── common/
│   └── constant/          ErrorMessageKeys, ApiResponseMessageKeys
├── config/                @Configuration classes, @ConfigurationProperties records,
│                          ScopedJpaTransactionManager, ResilienceConfig, validator bean
├── security/              SecurityConfig (filter chains), ApiResponseSecurityHandlers,
│                          AccessScope, scope filters, token services, CollectorTokenIntrospector,
│                          HubJwtAuthenticationConverter, the @access bean
├── controller/            @RestController classes: AlertRuleController, CollectorController, …
├── dto/                   ApiResponse, ValidationDetails, PageResponse, CursorResponse,
│                          <Thing>DTO (responses), <Action><Thing>RequestDTO (request bodies)
├── entity/                BaseEntity, <Thing>Entity, @Embeddable values, enums
├── exception/             AppException and subclasses, GlobalExceptionHandler
├── repository/            Spring Data repositories and projection interfaces
├── service/               service interfaces, including Messages
│   └── impl/              implementations: AlertRuleServiceImpl, MessagesImpl, …
└── job/                   scheduled jobs: AlertDeliveryJob, PartitionMaintenanceJob, …

src/main/resources/
├── application.properties, application-local.properties
├── messages/              error-response-message.properties, api-response-message.properties
└── db/changelog/          db.changelog-master.xml, changes/NNNN-description.xml
```

**Naming:**

| Kind | Name | Package |
|---|---|---|
| Entity | `AlertRuleEntity extends BaseEntity` | `entity` |
| Response DTO | `AlertRuleDTO` (record) | `dto` |
| Request body | `ChangeThresholdRequestDTO`, `CreateRecipientRequestDTO` (record) | `dto` |
| Repository | `AlertRuleRepository` | `repository` |
| Service | `AlertRuleService` + `AlertRuleServiceImpl` | `service`, `service/impl` |
| Controller | `AlertRuleController` | `controller` |

**Rules:**
- **Controllers call services only**, never repositories. Services call repositories and other
  services.
- **Services are an interface plus an `impl` class.** `@Transactional` and `@PreAuthorize` go on the
  `impl` methods.
- **Request and response DTOs are separate.** A `…RequestDTO` never contains server-set fields
  (`id`, `tenantId`, `serverId`, audit fields), so a client can't set them. `version` is the one
  exception: update requests must send it.
- **When a layer grows large**, add a sub-package by area with the **same name in every layer**
  (`controller/collector`, `service/collector`, `service/impl/collector`, `dto/collector`). Never
  mix areas into separate top-level module packages.

### BaseEntity

Holds only the audit columns, filled by Spring Data JPA auditing. Enable it with
`@EnableJpaAuditing` in `config/`, plus an `AuditorAware<Long>` that returns
`AccessScope.require().actorId()`. **No `@Id` in `BaseEntity`:** every entity keeps its own ID and
its own sequence (see `spring-data-jpa`).

```java
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
@Getter
public abstract class BaseEntity {

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @CreatedBy
    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @LastModifiedBy
    @Column(name = "updated_by")
    private Long updatedBy;
}
```

Insert-only entities (`MetricHistoryEntity`, collector events, `AlertDeliveryEntity` attempts) **do
not** extend `BaseEntity`. They have `collected_at` and `received_at` instead.

## Coding rules

**Always:**

- **Constructor injection** (`private final` + `@RequiredArgsConstructor`). No `@Autowired`
  anywhere, tests included.
- `@Valid` on every `@RequestBody`. Request and response types are records.
- Typed config: `@ConfigurationProperties` records with `@Validated`, one per area
  (`AuthProperties`, `IngestProperties`, `AlertProperties`).
- Text only through `Messages`; errors only through `AppException` subclasses.
- `java.time` only (`Instant` for timestamps, `Duration` for intervals). No `java.util.Date`.
- Log with Lombok `@Slf4j`, `{}` placeholders and the exception as the last argument. Never log
  credentials, webhook URLs or personal data (see `logging`).

**Never:**

- `@Data`, `@Setter`, `@AllArgsConstructor` or `FetchType.EAGER` on entities; `@JsonManagedReference`
  or returning entities from controllers (see `spring-data-jpa`).
- `ddl-auto=update` or `create`, or editing a Liquibase changeset that has already run anywhere.
- Secrets, URLs or environment values in `application.properties`, including as a placeholder
  default. Use `${ENV_VAR}` (see Credentials).
- Blocking and reactive code mixed together; WebFlux types in this app.
- `@MockBean` or `@SpyBean` (removed in Boot 4); use `@MockitoBean` or `@MockitoSpyBean`.

## Comments

**Default: no comment.** Good names and small methods say *what* the code does. A comment earns its
place only when it says something the code can't: **why**.

**Write a comment for:**
- **A non-obvious reason or constraint:**
  `// 404, not 403: don't reveal that a server exists in another client`
  `// IBM i object names are at most 10 characters`
- **A workaround or deliberate oddity,** with its reason or ticket:
  `// Hibernate needs the id before insert; IDENTITY would disable batching`
- **Security-critical code** where a "simplification" would open a hole: scope checks, the
  record-then-reject pattern, the CR/LF stripping.
- **A regular expression or SQL** that's hard to read. One line on what it matches.
- **Javadoc on a public interface method** only when its contract isn't clear from the name and
  types: what `null` means, which exception it throws and when, side effects.
- **`TODO` only with a ticket:** `// TODO(IAMTR-42): remove after all collectors send v2`. A TODO
  without a ticket isn't allowed.
- **Liquibase changesets** keep their `<comment>`; it's part of the migration record.

**Never write:**
- **Comments that repeat the code:** `// save the rule`, `// return the response`,
  `// constructor`, `// getters`, `// loop over servers`.
- **Step narration:** `// Step 1: validate the request`, `// Now we check the scope`.
- **Section banners inside a class or method:** `// ===== Helpers =====`.
- **Change history:** `// added for IAMTR-011`, `// fixed bug`, `// updated by Claude`,
  `// changed from X to Y`. Git and the PR record this.
- **Commented-out code.** Delete it; Git keeps it.
- **Javadoc that restates the name:** `/** Gets the id. */`, `@param id the id`. No `@author` tags.
- **Explanations of Java, Spring or Lombok basics:** `// @Transactional starts a transaction`.
- **Notes to the reader or reviewer:** `// Note:`, `// Important:`, `// This is safe because…`
  addressed to a reviewer. Reasoning about the change goes in the PR description.

**Comments in skill examples are for you, not for the code.** The examples in these skills carry
explanatory comments (`// Runs under AccessScope.authenticating()`,
`// map inside the transaction`) to teach the rule. **Don't copy them into production code.** Keep
one only if it passes the rules above.

**When you change code:**
- Update a comment the change makes wrong, or delete it.
- Don't delete other people's comments that still pass the rules above, and don't reformat or
  reword comments in code you aren't changing.

## Configuration

`src/main/resources/application.properties` only, never YAML. Profile files:
`application-local.properties` and `application-test.properties`. Comments go on their own line.

```properties
spring.application.name=ia-hub
spring.threads.virtual.enabled=true
spring.jpa.open-in-view=false
spring.jpa.hibernate.ddl-auto=validate
server.error.include-stacktrace=never
server.error.include-message=never

# Only health is public; everything else on the internal management port
management.server.port=${MANAGEMENT_PORT:8081}
management.endpoints.web.exposure.include=health,info,prometheus
management.endpoint.health.show-details=never

spring.datasource.url=${DB_URL}
spring.datasource.username=${DB_APP_USER}
spring.datasource.password=${DB_APP_PASSWORD}
```

Each specialised skill adds its own section (JPA batching, messages, API versioning, auth).

## Credentials (never in properties files)

**Every password, token, API key, private key, signing secret or credentialed URL comes from the
environment**, as `${ENV_VAR}` with **no default value**. That covers the database, SMTP, Twilio,
JWT key locations and the encryption key for webhook secrets. A placeholder with a default
(`${DB_APP_PASSWORD:postgres}`) is a credential in Git. Non-secret settings (ports, TTLs, sizes) may
have defaults.

```properties
spring.datasource.password=${DB_APP_PASSWORD}
spring.mail.password=${SMTP_PASSWORD}
app.alert.twilio.auth-token=${TWILIO_AUTH_TOKEN}
app.crypto.webhook-secret-key=${WEBHOOK_SECRET_KEY}
```

- **Local development** reads a `.env` file at the repository root, only in the local profile.
  In `application-local.properties`:

  ```properties
  spring.config.import=optional:file:.env[.properties]
  ```

  `docker-compose.yml` reads the same `.env` for PostgreSQL.
- **`.env` is in `.gitignore`. `.env.example` is committed**, and lists every variable name with an
  empty value and a comment. Adding a variable means adding it to `.env.example` in the same change.
- **Tests never need credentials:** PostgreSQL comes from Testcontainers (`@ServiceConnection`), JWT
  keys are generated in test code, and external clients are mocked.
- **Production** gets the variables from the hosting platform's secret store (still an open
  decision in the README).
- **Never log a credential**, put one in an exception message, or include one in `toString()`.
  Agents never read `.env`.

**The build enforces this.** This test is mandatory, and `./mvnw clean verify` fails when it
fails:

```java
class NoSecretsInPropertiesTest {

    // Last segment of the key, e.g. "password" in spring.datasource.password
    private static final Pattern SECRET_KEY = Pattern.compile(
        "(?i)^(.*[-_])?(password|passwd|pwd|secret|token|key|credentials?)$");
    private static final Pattern ENV_ONLY = Pattern.compile("^\\$\\{[A-Z][A-Z0-9_]*}$");
    private static final Pattern URL_WITH_PASSWORD = Pattern.compile("://[^/\\s:@]+:[^/\\s@]+@");

    @Test
    void credentialsComeOnlyFromEnvironmentVariables() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path root : List.of(Path.of("src/main/resources"), Path.of("src/test/resources"))) {
            if (!Files.exists(root)) continue;
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files
                        .filter(f -> f.toString().endsWith(".properties"))
                        .filter(f -> !f.toString().replace('\\', '/').contains("/messages/"))  // message text, not config
                        .toList()) {
                    Properties props = new Properties();
                    try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                        props.load(reader);
                    }
                    for (String key : props.stringPropertyNames()) {
                        String value = props.getProperty(key).trim();
                        String lastSegment = key.substring(key.lastIndexOf('.') + 1);
                        if (SECRET_KEY.matcher(lastSegment).matches() && !value.isEmpty()
                                && !ENV_ONLY.matcher(value).matches()) {
                            problems.add(file + ": " + key + " must be ${ENV_VAR} with no default");
                        }
                        if (value.contains("-----BEGIN") || URL_WITH_PASSWORD.matcher(value).find()) {
                            problems.add(file + ": " + key + " contains an embedded credential");
                        }
                    }
                }
            }
        }
        assertThat(problems).as("credentials in properties files").isEmpty();   // never prints values
    }

    @Test
    void envFileIsIgnoredByGit() throws IOException {
        assertThat(Files.readAllLines(Path.of(".gitignore")).stream().map(String::trim))
            .as(".gitignore must contain .env").contains(".env");
    }
}
```

**Jackson 3 (Boot 4):** customise with a `JsonMapperBuilderCustomizer`, or declare a `JsonMapper`
bean. Use `@JacksonComponent`, not `@JsonComponent`. Inject `JsonMapper`, not `ObjectMapper`.
Annotations such as `@JsonInclude` keep their `com.fasterxml.jackson.annotation` package.

## Liquibase

Every schema change follows the `liquibase` skill: XML changesets, RLS in the same changeset,
`INCREMENT BY 50` sequences, migrations as the owner role in a separate deployment step, and the
schema guard tests.

## Workflow

1. **Understand:** find the feature in `README.md` and `docs/`, and check which roles may use it
   (`docs/ROLES_AND_DUTIES.docx`).
2. **Design:** decide the endpoint and status codes, the scope check, the DTOs, and the tables.
   If anything conflicts with a decision in the README or a skill, **stop and ask** instead of
   picking one.
3. **Implement**, in this order: Liquibase changeset → entity and repository → service (scope,
   rights, transaction, audit) → controller → message keys.
4. **Test:** unit tests for logic, and integration tests with Testcontainers PostgreSQL 18 through
   the real security chain for every endpoint (allowed, denied, other server, other tenant).
5. **Verify:** `./mvnw clean verify` must pass, with integration tests running, not skipped. IDE
   builds in `target/` can hide `javac` errors.

## Gotchas

- Agent adds `spring-boot-starter-web`, Flyway or jjwt → Boot 4 names, Liquibase, Spring Security JWT.
- Agent writes WebFlux or `Mono`/`Flux` code → servlet stack on virtual threads.
- Agent uses `GenerationType.IDENTITY` (as in generic Boot examples) → pooled sequences.
- Agent returns Problem Details (as in generic Boot examples) → `ApiResponse` envelope.
- Agent invents module packages (`alert/controller`, …) → company layers: `controller/`, `service/`, `service/impl/`, `repository/`, `entity/`, `dto/`.
- Agent reuses one DTO for request and response, or puts `id`/`tenantId` in a `RequestDTO` → separate `…DTO` and `…RequestDTO`.
- Agent uses `@Autowired` fields (as in older company code) → constructor injection.
- Agent copies company entity habits (`@Setter`, `EAGER`, `@JsonManagedReference`) → see
  `spring-data-jpa`.
- Agent writes YAML → `application.properties`.
- Agent treats a skipped integration test as passing → it must run.
- Agent comments what the code does, narrates steps, leaves change notes, or copies the explanatory
  comments from skill examples → comment only *why*, and only when it isn't obvious (see Comments).