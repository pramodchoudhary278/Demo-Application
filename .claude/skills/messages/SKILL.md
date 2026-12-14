---
name: messages
description: >
  Use whenever iA Hub backend code needs user-facing text: error messages, success messages,
  validation messages, or alert text. Covers message keys, the ErrorMessageKeys and
  ApiResponseMessageKeys constants, the properties files, the Messages service, and the
  guard-rail test.
---

# Messages in iA Hub

**The rule:** Java code never contains user-facing text. Text lives in `.properties` files. Code
refers to it through a constant **key** and fetches it through the `Messages` service.

```
Constant key  ──►  Messages.getMessage(key, args)  ──►  .properties file  ──►  final text
```

The key also goes back to the client as `errorCode` (see `rest-api-conventions`). Angular and the
collector check the **key**, never the English text, so the text can change freely.

## Where things live

```
src/main/java/com/pio/iamonitor/
├── common/
│   └── constant/
│       ├── ErrorMessageKeys.java          # keys for error messages
│       └── ApiResponseMessageKeys.java    # keys for success messages
└── service/
    ├── Messages.java                      # lookup contract
    └── impl/
        └── MessagesImpl.java

src/main/resources/
├── application.properties
└── messages/
    ├── error-response-message.properties
    └── api-response-message.properties
```

## Properties files

Group keys by area, in this order, in both files and both constant classes: **Common, Auth,
User, Client, Server, Collector, Ingest, Command, Settings, Alert, Platform.**

`messages/error-response-message.properties`:

```properties
# ---------- Common ----------
internal.error=Something went wrong. Please try again later.
access.denied=You do not have permission to perform this action.
authentication.required=Please sign in to continue.
validation.failed=Some fields are not valid.
record.changed.by.another.user=This record was changed by someone else. Reload it and try again.
request.malformed=The request could not be read.
resource.not.found=The requested resource was not found.
record.conflict=This record conflicts with an existing one.

# ---------- Auth ----------
auth.invalid.credentials=Invalid email or password.
auth.session.expired=Your session has expired. Please sign in again.

# ---------- Server ----------
server.not.found.with.id=Server not found with id {0,number,#}.

# ---------- Collector ----------
collector.token.invalid=Collector token is not valid.
collector.batch.server.mismatch=Batch server does not match the collector.
collector.batch.too.large=Batch has {0,number,#} readings; the maximum is {1,number,#}.

# ---------- Command ----------
command.actions.not.approved=Actions are not approved for this client.
command.job.name.invalid=Job name {0} is not a valid IBM i job name.

# ---------- Alert ----------
alert.rule.not.found.with.id=Alert rule not found with id {0,number,#}.
alert.webhook.url.not.allowed=This webhook address is not allowed.
```

`messages/api-response-message.properties`:

```properties
# ---------- Alert ----------
alert.rule.fetched.successfully=Alert rule fetched successfully.
alert.rule.updated.successfully=Alert rule updated successfully.

# ---------- Collector ----------
collector.batch.accepted=Batch accepted.
```

### Key naming rules

| Rule | Example |
|---|---|
| All lowercase, dot-separated | ✅ `alert.rule.not.found.with.id` ❌ `alertRule.notFound` |
| Start with the area | ✅ `command.job.name.invalid` ❌ `invalid.job.name` |
| Describe the situation, not the HTTP code | ✅ `command.actions.not.approved` ❌ `command.error.403` |
| Unique across **both** files | Both files load into one lookup; if a key is in both, the first file wins silently |
| Placeholders `{0}`, `{1}` in argument order | `Batch has {0,number,#} readings; the maximum is {1,number,#}.` |
| Numeric IDs and counts use `{0,number,#}` | Otherwise `1234567` shows as `1,234,567` |
| Apostrophes are doubled | `Client''s settings` |

**A key is an API contract.** Once Angular or the collector checks an `errorCode`, never rename that
key; add a new one instead. The collector (RPGLE) checks only `collector.*` keys.

## Constant classes

The constant **name** is the key in UPPER_SNAKE_CASE (dots become underscores). The constant
**value** is the key, never the text.

```java
package com.pio.iamonitor.common.constant;

import lombok.experimental.UtilityClass;

/** Keys for error messages. Text: messages/error-response-message.properties */
@UtilityClass
public class ErrorMessageKeys {

    // ---------- Common ----------
    public static final String INTERNAL_ERROR                 = "internal.error";
    public static final String ACCESS_DENIED                  = "access.denied";
    public static final String AUTHENTICATION_REQUIRED        = "authentication.required";
    public static final String VALIDATION_FAILED              = "validation.failed";
    public static final String RECORD_CHANGED_BY_ANOTHER_USER = "record.changed.by.another.user";
    public static final String REQUEST_MALFORMED              = "request.malformed";
    public static final String RESOURCE_NOT_FOUND             = "resource.not.found";
    public static final String RECORD_CONFLICT                = "record.conflict";

    // ---------- Server ----------
    public static final String SERVER_NOT_FOUND_WITH_ID       = "server.not.found.with.id";

    // ---------- Alert ----------
    public static final String ALERT_RULE_NOT_FOUND_WITH_ID   = "alert.rule.not.found.with.id";
}
```

`ApiResponseMessageKeys` follows the same pattern for success messages.

- `@UtilityClass` makes the class `final` with a private constructor.
- Error text always comes from `ErrorMessageKeys`, even inside a success response.

## Configuration (application.properties)

```properties
# ---------- Message source ----------
spring.messages.basename=messages/error-response-message,messages/api-response-message
spring.messages.encoding=UTF-8
# Same output on every server, whatever the OS locale
spring.messages.fallback-to-system-locale=false
# One apostrophe rule for every message
spring.messages.always-use-message-format=true
# A missing key fails instead of showing the raw key
spring.messages.use-code-as-default-message=false
```

Spring Boot builds the `MessageSource` from these settings. Don't declare your own `MessageSource`
bean.

## The Messages service

All lookups go through this service. Never inject `MessageSource` into controllers, services or
handlers.

```java
package com.pio.iamonitor.service;

public interface Messages {
    String getMessage(String key);
    String getMessage(String key, Object... args);
    String getMessage(String key, Object[] args, Locale locale);
}

// package com.pio.iamonitor.service.impl;
@Service
@RequiredArgsConstructor
public class MessagesImpl implements Messages {

    private static final Locale DEFAULT_LOCALE = Locale.US;

    private final MessageSource messageSource;

    @Override
    public String getMessage(String key) {
        return messageSource.getMessage(key, null, DEFAULT_LOCALE);
    }

    @Override
    public String getMessage(String key, Object... args) {
        return messageSource.getMessage(key, args, DEFAULT_LOCALE);
    }

    @Override
    public String getMessage(String key, Object[] args, Locale locale) {
        return messageSource.getMessage(key, args, locale);
    }
}
```

- **Constructor injection** (`private final` + `@RequiredArgsConstructor`), never `@Autowired` on a
  field.
- **English only in V1.** To add languages later, replace `DEFAULT_LOCALE` with
  `LocaleContextHolder.getLocale()`; no call sites change.
- **A missing key throws `NoSuchMessageException`.** That is deliberate: the guard-rail test catches
  it before merge.

## How to fetch a message

**Service (error):** throw with the key and arguments, never the text. The text is fetched once,
in the exception handler (see `rest-api-conventions`).

```java
AlertRuleEntity rule = rules.findByIdAndServerIdIn(ruleId, List.of(serverId))
    .orElseThrow(() -> new NotFoundException(ErrorMessageKeys.ALERT_RULE_NOT_FOUND_WITH_ID, ruleId));
```

**Controller (success):**

```java
return ResponseEntity.ok(ApiResponse.ok(
    messages.getMessage(ApiResponseMessageKeys.ALERT_RULE_FETCHED_SUCCESSFULLY), rule));
```

**Validation annotations:** annotation values must be compile-time constants, and
`"{" + CONSTANT + "}"` counts as one:

```java
public record CreateRecipientRequestDTO(
    @NotBlank(message = "{" + ErrorMessageKeys.RECIPIENT_NAME_REQUIRED + "}") String name) {}
```

Register the validator once so it reads our files:

```java
@Bean
LocalValidatorFactoryBean validator(MessageSource messageSource) {
    LocalValidatorFactoryBean bean = new LocalValidatorFactoryBean();
    bean.setValidationMessageSource(messageSource);
    return bean;
}
```

In validation messages, `{0}` is **not** the field value; `${validatedValue}` is. Never use
`${validatedValue}` on passwords, tokens, install codes or any secret.

## Alert text

Alert emails, SMS, Teams cards and webhook payloads also use keys (an `alert.*` section with
`{0}` placeholders). Collector values (job names, QSYSOPR text) passed as arguments are untrusted:
escape them for the target format **after** formatting. See `spring-security-review`, section 6.

## Guard-rail test (mandatory)

Without this test, a missing key fails at runtime, usually inside an error path, in production.
With it, the build fails instead.

```java
class MessageKeysTest {

    private static final String ERROR_FILE = "messages/error-response-message.properties";
    private static final String API_FILE   = "messages/api-response-message.properties";

    @Test void everyErrorKeyHasAMessage() throws Exception {
        assertAllKeysPresent(ErrorMessageKeys.class, load(ERROR_FILE));
    }

    @Test void everyApiResponseKeyHasAMessage() throws Exception {
        assertAllKeysPresent(ApiResponseMessageKeys.class, load(API_FILE));
    }

    @Test void noDuplicateKeysAcrossFiles() throws Exception {
        Set<String> duplicates = new HashSet<>(load(ERROR_FILE).stringPropertyNames());
        duplicates.retainAll(load(API_FILE).stringPropertyNames());
        assertThat(duplicates).as("keys defined in both files").isEmpty();
    }

    @Test void keysAreLowercase() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String file : List.of(ERROR_FILE, API_FILE)) {
            load(file).stringPropertyNames().stream()
                .filter(k -> !k.equals(k.toLowerCase(Locale.ROOT)))
                .forEach(k -> bad.add(file + " -> " + k));
        }
        assertThat(bad).as("keys with uppercase letters").isEmpty();
    }

    private static void assertAllKeysPresent(Class<?> constants, Properties props) throws IllegalAccessException {
        List<String> missing = new ArrayList<>();
        for (Field f : constants.getDeclaredFields()) {
            int m = f.getModifiers();
            if (Modifier.isPublic(m) && Modifier.isStatic(m) && Modifier.isFinal(m) && f.getType() == String.class) {
                String key = (String) f.get(null);
                if (!props.containsKey(key)) missing.add(f.getName() + " -> " + key);
            }
        }
        assertThat(missing).as("constants with no entry in properties").isEmpty();
    }

    private static Properties load(String path) throws Exception {
        Properties p = new Properties();
        try (var reader = new InputStreamReader(new ClassPathResource(path).getInputStream(), StandardCharsets.UTF_8)) {
            p.load(reader);
        }
        return p;
    }
}
```

## Adding a new message

1. Pick the key: lowercase, dot-separated, starting with the area.
2. Add it to `error-response-message.properties` (failures) or `api-response-message.properties`
   (success), under its area section.
3. Add the constant to `ErrorMessageKeys` or `ApiResponseMessageKeys`, in the same section.
4. Throw with the key, or fetch it with `messages.getMessage(...)`.
5. Run `MessageKeysTest`. It must pass before the PR.

## Gotchas

- Agent writes text in Java (`new RuntimeException("Server not found " + id)`) → throw with a key.
- Agent concatenates values into text → pass them as arguments.
- Agent writes camelCase keys (`unauthorized.view.budgetLine`) → all lowercase.
- Agent writes `{0}` for an ID → `{0,number,#}`.
- Agent writes a single apostrophe → double it (`''`).
- Agent injects `MessageSource` or uses `@Autowired` → `Messages` through the constructor.
- Agent renames a key Angular or the collector already checks → add a new key instead.
- Agent adds a constant without the property, or the reverse → same commit, and the test must pass.
- Agent writes YAML config → `application.properties` only.
