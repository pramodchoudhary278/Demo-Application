---
name: rest-api-conventions
description: >
  Use when writing iA Hub REST controllers, request/response records, the ApiResponse envelope,
  exceptions and the GlobalExceptionHandler, 401/403 bodies from security, HTTP status codes,
  URLs, pagination, or Collector API versioning.
---

# REST API Conventions for iA Hub

## Project decisions

- **Every response, success or error, is the company `ApiResponse` envelope.** That includes 401
  and 403 from the security filters and errors outside controllers. There is no RFC 9457 Problem
  Details anywhere.
- **One shape:** `ApiResponse` has an optional `validationErrors` list; there is no separate
  `ValidationApiResponse`.
- **Text comes from message keys**, and the key is returned as `errorCode` (see `messages`).
- **Only the Collector API is versioned** (header `X-API-Version`). The user API keeps fixed
  `/api/v1/...` paths, because our Angular app ships with the Hub.
- Company layered packages under `com.pio.iamonitor` (see `spring-boot`). Config in `application.properties`.

## ApiResponse

```java
package com.pio.iamonitor.dto;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
    HttpStatus status,                         // serialized as "OK", "NOT_FOUND", ... (company standard)
    String message,
    T data,
    String errorCode,                          // the message key; only on errors
    List<ValidationDetails> validationErrors     // only on validation failures
) {
    public static <T> ApiResponse<T> ok(String message, T data) {
        return new ApiResponse<>(HttpStatus.OK, message, data, null, null);
    }
    public static <T> ApiResponse<T> created(String message, T data) {
        return new ApiResponse<>(HttpStatus.CREATED, message, data, null, null);
    }
    public static <T> ApiResponse<T> accepted(String message, T data) {
        return new ApiResponse<>(HttpStatus.ACCEPTED, message, data, null, null);
    }
    public static ApiResponse<Void> error(HttpStatus status, String message, String errorCode) {
        return new ApiResponse<>(status, message, null, errorCode, null);
    }
    public static ApiResponse<Void> validation(String message, List<ValidationDetails> errors) {
        return new ApiResponse<>(HttpStatus.BAD_REQUEST, message, null,
            ErrorMessageKeys.VALIDATION_FAILED, errors);
    }

    /** The HTTP status always equals the body's status. */
    public ResponseEntity<ApiResponse<T>> toResponseEntity() {
        return ResponseEntity.status(status).body(this);
    }
}

public record ValidationDetails(String fieldName, String rejectedValue, String message) {}
```

```json
{ "status": "OK", "message": "Alert rule fetched successfully.", "data": { "id": 42, "version": 3 } }

{ "status": "NOT_FOUND", "message": "Server not found with id 17.", "errorCode": "server.not.found.with.id" }

{ "status": "BAD_REQUEST", "message": "Some fields are not valid.", "errorCode": "validation.failed",
  "validationErrors": [ { "fieldName": "threshold.value", "rejectedValue": "-5", "message": "Must be 0 or more." } ] }
```

- **A record, not a mutable class.** No `@Setter`: a response can't be changed after it's built.
- **Never build `new ResponseEntity<>(body, otherStatus)`.** Use `toResponseEntity()` so the HTTP
  status and the body's status can't differ.
- **`rejectedValue` is never echoed for secrets.** Passwords, tokens, install codes and webhook
  secrets give `null` (see the handler).
- **Paged data** goes in `data` as `PageResponse<T>`, never a raw `Page`.

## Controllers

```java
@RestController
@RequestMapping("/api/v1/servers/{serverId}/alert-rules")
@RequiredArgsConstructor
public class AlertRuleController {

    private final AlertRuleService alertRuleService;
    private final Messages messages;

    @GetMapping("/{ruleId}")
    public ResponseEntity<ApiResponse<AlertRuleDTO>> get(@PathVariable Long serverId,
                                                              @PathVariable Long ruleId) {
        AlertRuleDTO rule = alertRuleService.get(serverId, ruleId);
        return ApiResponse.ok(messages.getMessage(ApiResponseMessageKeys.ALERT_RULE_FETCHED_SUCCESSFULLY), rule)
            .toResponseEntity();
    }

    @PutMapping("/{ruleId}")
    public ResponseEntity<ApiResponse<AlertRuleDTO>> changeThreshold(
            @PathVariable Long serverId, @PathVariable Long ruleId,
            @Valid @RequestBody ChangeThresholdRequestDTO request) {
        AlertRuleDTO rule = alertRuleService.changeThreshold(serverId, ruleId, request);
        return ApiResponse.ok(messages.getMessage(ApiResponseMessageKeys.ALERT_RULE_UPDATED_SUCCESSFULLY), rule)
            .toResponseEntity();
    }
}
```

- **Constructor injection** with `@RequiredArgsConstructor`. Never `@Autowired` fields.
- **Controllers stay thin:** no business logic, no repositories, no `@Transactional`, no scope
  checks. Those live in services (see `multi-tenancy`, `spring-data-jpa`).
- **`@Valid` on every `@RequestBody`.**
- **Request bodies and responses are records** in `dto/`: `<Action><Thing>RequestDTO` in, and
  `<Thing>DTO` out. Never entities.
- Every response for something editable includes `version` (see `spring-data-jpa`).

## Status codes

| Situation | Status | Notes |
|---|---|---|
| Read, update, delete succeeded | 200 | Always with an envelope, so there is no 204 |
| Created | 201 | `ApiResponse.created(...)` |
| Command queued for a collector | 202 | The command isn't done yet; return the command ID |
| Validation failed, malformed JSON, bad parameter | 400 | `validationErrors` for field errors |
| Not signed in, bad or expired token | 401 | Written by the security handler |
| Signed in but no right (Viewer sends a command) | 403 | `access.denied` |
| Not found, **or a server outside the caller's scope** | 404 | Same body for both (see `multi-tenancy`) |
| Stale `version`, duplicate, last engineer with settings right | 409 | |
| Login throttled or account locked | 429 | |
| Anything unexpected | 500 | `internal.error`, never the exception's message |

## Exceptions

Services throw with a **message key and arguments**, never with text:

```java
package com.pio.iamonitor.exception;

@Getter
public abstract class AppException extends RuntimeException {
    private final HttpStatus status;
    private final String messageKey;
    private final transient Object[] args;

    protected AppException(HttpStatus status, String messageKey, Object... args) {
        super(messageKey);                    // the key only; text is resolved in the handler
        this.status = status;
        this.messageKey = messageKey;
        this.args = args;
    }
}

public class NotFoundException extends AppException {
    public NotFoundException(String key, Object... args) { super(HttpStatus.NOT_FOUND, key, args); }
}
// Same pattern: BadRequestException (400), UnauthorizedException (401, login and refresh only),
// ForbiddenException (403), ConflictException (409), TooManyRequestsException (429).
// ServerNotFoundException extends NotFoundException with SERVER_NOT_FOUND_WITH_ID (see multi-tenancy).
```

Don't throw `RuntimeException`, `IllegalArgumentException` or `ResponseStatusException` for
business errors. They become 500s or leak text.

## GlobalExceptionHandler

```java
@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Set<String> SECRET_FIELDS = Set.of("password", "token", "installCode", "secret");

    private final Messages messages;

    @ExceptionHandler(AppException.class)
    public ResponseEntity<ApiResponse<Void>> handleApp(AppException ex) {
        log.warn("{} {}", ex.getStatus().value(), ex.getMessageKey());
        return error(ex.getStatus(), ex.getMessageKey(), ex.getArgs());
    }

    @ExceptionHandler(AuthorizationDeniedException.class)        // @PreAuthorize denials land here
    public ResponseEntity<ApiResponse<Void>> handleDenied(AuthorizationDeniedException ex) {
        log.warn("Access denied: {}", ex.getMessage());
        return error(HttpStatus.FORBIDDEN, ErrorMessageKeys.ACCESS_DENIED);   // 403, never 401
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiResponse<Void>> handleStale(ObjectOptimisticLockingFailureException ex) {
        return error(HttpStatus.CONFLICT, ErrorMessageKeys.RECORD_CHANGED_BY_ANOTHER_USER);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)    // backstop; services check first
    public ResponseEntity<ApiResponse<Void>> handleConstraint(DataIntegrityViolationException ex) {
        log.warn("Constraint violation", ex);
        return error(HttpStatus.CONFLICT, ErrorMessageKeys.RECORD_CONFLICT);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<ValidationDetails> errors = ex.getBindingResult().getFieldErrors().stream()
            .map(e -> new ValidationDetails(e.getField(),
                isSecret(e.getField()) ? null : String.valueOf(e.getRejectedValue()),
                e.getDefaultMessage()))
            .toList();
        return ResponseEntity.badRequest()
            .body(ApiResponse.validation(messages.getMessage(ErrorMessageKeys.VALIDATION_FAILED), errors));
    }

    @Override   // 400 malformed JSON, 404 no route, 405, 415 ...: keep the status, use the envelope
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        HttpStatus s = HttpStatus.valueOf(status.value());
        String key = s == HttpStatus.NOT_FOUND ? ErrorMessageKeys.RESOURCE_NOT_FOUND : ErrorMessageKeys.REQUEST_MALFORMED;
        return ResponseEntity.status(s).headers(headers)
            .body(ApiResponse.error(s, messages.getMessage(key), key));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);                          // exception as the LAST argument
        return error(HttpStatus.INTERNAL_SERVER_ERROR, ErrorMessageKeys.INTERNAL_ERROR);
    }

    private ResponseEntity<ApiResponse<Void>> error(HttpStatus status, String key, Object... args) {
        return ApiResponse.error(status, messages.getMessage(key, args), key).toResponseEntity();
    }

    private static boolean isSecret(String field) {
        String last = field.substring(field.lastIndexOf('.') + 1);
        return SECRET_FIELDS.stream().anyMatch(s -> last.toLowerCase(Locale.ROOT).contains(s.toLowerCase(Locale.ROOT)));
    }
}
```

- **Extend `ResponseEntityExceptionHandler`.** Without it, the `Exception.class` catch-all turns
  malformed JSON, 405 and unknown routes into 500.
- **Override `handleMethodArgumentNotValid`; never add an `@ExceptionHandler` for that type.** Both
  would clash at startup.
- **Logging:** 4xx at `WARN` without a stack trace; 5xx at `ERROR` with the exception passed as the
  **last argument**. `log.error("{}", ex.getStackTrace())` prints an array reference, not the trace.
- **Never put `ex.getMessage()` in a response.**
- Handlers go only in this one `@RestControllerAdvice`, never in controllers.

## Errors from security filters and outside controllers

`@RestControllerAdvice` never sees exceptions thrown in filters, so the security chains write the
envelope themselves:

```java
@RequiredArgsConstructor
public class ApiResponseSecurityHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final Messages messages;
    private final JsonMapper jsonMapper;                 // Jackson 3: tools.jackson.databind.json.JsonMapper
    private final String unauthenticatedKey;             // AUTHENTICATION_REQUIRED, or COLLECTOR_TOKEN_INVALID

    @Override
    public void commence(HttpServletRequest req, HttpServletResponse res, AuthenticationException ex) throws IOException {
        res.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        write(res, HttpStatus.UNAUTHORIZED, unauthenticatedKey);
    }

    @Override
    public void handle(HttpServletRequest req, HttpServletResponse res, AccessDeniedException ex) throws IOException {
        write(res, HttpStatus.FORBIDDEN, ErrorMessageKeys.ACCESS_DENIED);
    }

    private void write(HttpServletResponse res, HttpStatus status, String key) throws IOException {
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        jsonMapper.writeValue(res.getOutputStream(), ApiResponse.error(status, messages.getMessage(key), key));
    }
}
```

Use one instance with `AUTHENTICATION_REQUIRED` on the user API chain and one with
`COLLECTOR_TOKEN_INVALID` on the collector chain (see `spring-security-jwt`).

**Errors that reach `/error`** (a 500 thrown in a filter, a database error during authentication):
replace Boot's default JSON with a small `ErrorController` on `/error` that returns
`ApiResponse.error(status, …)` using `internal.error` or `access.denied`, and never the exception
text. The fallback security chain must allow the `ERROR` dispatch, or the error page itself is
denied.

## URLs

```
User API (fixed /api/v1, Angular only)
GET    /api/v1/servers                                   servers in the caller's scope
GET    /api/v1/servers/{serverId}
GET    /api/v1/servers/{serverId}/snapshots
GET    /api/v1/servers/{serverId}/history?metric=&from=&to=&after=
GET    /api/v1/servers/{serverId}/alert-rules
PUT    /api/v1/servers/{serverId}/alert-rules/{ruleId}
POST   /api/v1/servers/{serverId}/commands               → 202
GET    /api/v1/servers/{serverId}/settings
GET    /api/v1/platform/clients                          Platform Admin only
POST   /api/v1/platform/clients/{clientId}/servers       → 201, returns the install code once

Auth (unversioned, own security chain)
POST   /api/auth/login | /api/auth/refresh | /api/auth/logout

Collector API (header-versioned)
POST   /collector/register | /collector/heartbeat | /collector/send
GET    /collector/get-requests
```

- **Plural, kebab-case nouns** (`/alert-rules`), at most 2 levels of nesting.
- **Server-owned resources nest under `/servers/{serverId}`**, so the service can run
  `scope.checkServer(serverId)` first.
- **IDs in paths are `Long`.** Never accept `tenantId` in a path or body for scoping; it comes from
  `AccessScope`.
- **The Collector API is RPC-style** (`/send`, `/heartbeat`) on purpose, matching the README and the
  RPGLE collector. Don't "RESTify" it.

## Collector API versioning

Installed collectors upgrade slowly, so the Hub must serve old and new collectors at the same time.

```properties
spring.mvc.apiversion.use.header=X-API-Version
spring.mvc.apiversion.supported=1.0
spring.mvc.apiversion.default=1.0
# Angular calls don't send the header; they get the default
spring.mvc.apiversion.required=false
```

```java
@PostMapping(value = "/send", version = "1.0+")       // 1.0 and every later version
public ResponseEntity<ApiResponse<BatchAckDTO>> send(@Valid @RequestBody CollectorBatchRequestDTO batch) { ... }
```

- **User API mappings have no `version` attribute.**
- **Collectors send `X-API-Version` on every call.** The heartbeat also stores the collector's
  version, so the Clients screen can show which collectors are behind.
- **For a breaking change:** add a new mapping with `version = "2.0+"`, change the old one to
  `version = "1.0"`, and add `2.0` to `supported`. Remove `1.0` only when no heartbeat has
  reported it for an agreed period.
- **Never duplicate controllers per version, and never write `if (version…)` checks.**
- Collector responses use `ApiResponse` too. The collector checks `errorCode`, never the text.

## Pagination

```java
public record PageResponse<T>(List<T> content, int page, int size, long totalElements,
                              int totalPages, boolean last) {
    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
            page.getTotalElements(), page.getTotalPages(), page.isLast());
    }
}

public record CursorResponse<T>(List<T> items, String nextCursor) {}   // history: keyset, no totals
```

```properties
spring.data.web.pageable.default-page-size=20
spring.data.web.pageable.max-page-size=100
```

- **List screens** (users, rules, recipients) use `Pageable` → `PageResponse` of projections.
- **History** uses keyset (`CursorResponse`), never `Pageable` (see `spring-data-jpa`).
- **Sort fields are checked against an allowlist per endpoint**, with `id` added as a tie-breaker.
  An unknown sort field gives 400.
- **Never return `Page` or `PageImpl` directly.**

## Tests

Use `@SpringBootTest` + `@AutoConfigureMockMvc` for anything involving security, or a `@WebMvcTest`
slice for controller shape only. Use `@MockitoBean`, never `@MockBean`. Assert on `$.status`,
`$.errorCode` and `$.validationErrors`, never on English text.

- Every error path returns the envelope: 400 validation, malformed JSON, 401 (no token), 403
  (`@PreAuthorize`), 404, 405, 409, 500.
- The 500 body never contains the exception message, and a password field never appears in
  `rejectedValue`.
- The collector gets 400 for an unsupported `X-API-Version`, and Angular calls without the header
  still work.

## Gotchas

- Agent returns Problem Details or a raw DTO → the `ApiResponse` envelope, always.
- Agent adds `ValidationApiResponse` → one `ApiResponse` with `validationErrors`.
- Agent writes `new ResponseEntity<>(body, status)` with a mismatched status → `toResponseEntity()`.
- Agent maps `AuthorizationDeniedException` to 401 → it's 403; 401 means "not signed in".
- Agent logs `ex.getStackTrace()` as a placeholder argument → pass `ex` as the last argument.
- Agent puts `ex.getMessage()` in the response → message key text only.
- Agent writes text in exceptions → keys (see `messages`).
- Agent writes an advice that doesn't extend `ResponseEntityExceptionHandler` → framework errors
  become 500.
- Agent returns 204 → 200 with an envelope.
- Agent uses `@Autowired` fields or puts logic in controllers → constructor injection, thin
  controllers.
- Agent versions the user API or duplicates collector controllers → only the collector is
  versioned, through the `version` attribute.
- Agent accepts `tenantId` from the request → scope comes from `AccessScope`.
- Agent accepts unbounded `Pageable` or any sort field → cap the size and use an allowlist.
- Agent adds `spring-boot-starter-web` → Boot 4 calls it `spring-boot-starter-webmvc`.
