---
name: spring-security-jwt
description: >
  Use when writing or changing iA Hub authentication or authorization: the security filter chains,
  login, refresh and logout, first-party JWT access tokens, refresh-token cookies, password storage,
  collector token authentication, method security, or security tests.
---

# Spring Security in iA Hub (Boot 4.2 / Security 7)

Spring Boot 4.2 ships Spring Security 7. Use only the lambda DSL. `and()`, `authorizeRequests()`,
`antMatchers()`, `mvcMatchers()`, `WebSecurityConfigurerAdapter`, `AntPathRequestMatcher` and
`MvcRequestMatcher` are gone. `requestMatchers("/path/**")` uses `PathPatternRequestMatcher`.

Read the `multi-tenancy` skill first. Authentication says **who** the caller is; `AccessScope`
says **what** they can see.

## Project decisions

- **The Hub issues its own tokens.** No external identity provider in V1. Users and password hashes
  live in the Hub database.
- **Spring Security's own JWT support, no jjwt and no hand-written JWT filter.** `NimbusJwtEncoder`
  signs; the built-in resource-server filter (`BearerTokenAuthenticationFilter`) validates. A move
  to an external identity provider later only changes the `JwtDecoder`.
- **Access token:** a short-lived JWT (15 minutes) sent as `Authorization: Bearer`. Angular keeps it
  **in memory only**: never in `localStorage` or `sessionStorage`.
- **Refresh token:** an **opaque random value, not a JWT**, in an `httpOnly` cookie, stored hashed,
  rotated on every use. Because the cookie is sent automatically, the refresh and logout endpoints
  need CSRF protection.
- **Collector authentication** is a separate per-collector opaque token, checked through the
  resource server's opaque-token support. Collectors never get JWTs.
- **No self-registration.** Users are created by the Platform Admin (and by the client admin, for
  their own client users) through an invitation.
- **Maven**, with every version managed by Spring Boot. Config goes in `application.properties`.

## Dependencies (pom.xml)

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-security</artifactId>
</dependency>
<dependency>
    <!-- Boot 4 name; spring-boot-starter-oauth2-resource-server is deprecated -->
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-security-oauth2-resource-server</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.security</groupId>
    <artifactId>spring-security-test</artifactId>
    <scope>test</scope>
</dependency>
```

Never add `io.jsonwebtoken:jjwt-*` or an explicit Spring Security version.

## Filter chains

There are four chains, matched in order. Each chain is stateless, and none of them uses form login,
HTTP Basic or a session.

| Order | Matches | Authenticates with | CSRF |
|---|---|---|---|
| 1 | `/collector/**` | Collector opaque token (`/collector/register` is public) | Off (no cookies) |
| 2 | `/api/auth/**` | Login body, or the refresh cookie | **On** (cookie-based) |
| 3 | `/api/**` | JWT access token in the `Authorization` header | Off (header only) |
| 4 | everything else | Nothing: `/actuator/health` is public; everything else is denied | Off |

```java
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
class SecurityConfig {

    @Bean @Order(1)
    SecurityFilterChain collectorChain(HttpSecurity http, CollectorTokenIntrospector introspector,
                                       CollectorScopeFilter scopeFilter,
                                       ApiResponseSecurityHandlers collectorHandlers) throws Exception {
        http.securityMatcher("/collector/**")
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.POST, "/collector/register").permitAll()
                .anyRequest().hasAuthority("COLLECTOR"))
            .oauth2ResourceServer(o -> o
                .opaqueToken(t -> t.introspector(introspector))
                .authenticationEntryPoint(collectorHandlers)   // 401 with collector.token.invalid
                .accessDeniedHandler(collectorHandlers))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(AbstractHttpConfigurer::disable)
            .addFilterAfter(scopeFilter, BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean @Order(2)
    SecurityFilterChain authChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/api/auth/**")
            .authorizeHttpRequests(a -> a.anyRequest().permitAll())   // endpoints check credentials themselves
            .csrf(c -> c
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())  // XSRF-TOKEN cookie for Angular
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }

    @Bean @Order(3)
    SecurityFilterChain apiChain(HttpSecurity http, HubJwtAuthenticationConverter converter,
                                 UserScopeFilter scopeFilter, ApiResponseSecurityHandlers userHandlers) throws Exception {
        http.securityMatcher("/api/**")
            .authorizeHttpRequests(a -> a
                .requestMatchers("/api/platform/**").hasRole("PLATFORM_ADMIN")
                .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o
                .jwt(j -> j.jwtAuthenticationConverter(converter))
                .authenticationEntryPoint(userHandlers)        // 401 as ApiResponse
                .accessDeniedHandler(userHandlers))            // 403 as ApiResponse
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(AbstractHttpConfigurer::disable)             // access token is never a cookie
            .addFilterAfter(scopeFilter, BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean @Order(4)
    SecurityFilterChain fallbackChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()   // let /error render the envelope
                .requestMatchers("/actuator/health").permitAll()
                .anyRequest().denyAll())
            .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }
}
```

- The scope filters come from the `multi-tenancy` skill. They run after bearer authentication and
  before `AuthorizationFilter`. Create them only inside the chains, or disable their servlet
  registration with a `FilterRegistrationBean` whose `enabled` flag is false, so they don't run twice.
- Serve the Angular app and the API from the **same site** (one host, behind a reverse proxy). Then
  `SameSite=Strict` cookies work and CORS isn't needed. If they end up on different sites, that is a
  design change: record it, don't work around it.

## Access tokens (JWT)

```java
@Bean
JwtEncoder jwtEncoder(JwtKeys keys) {
    RSAKey key = new RSAKey.Builder(keys.publicKey()).privateKey(keys.privateKey()).keyID(keys.keyId()).build();
    return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
}

@Bean
JwtDecoder jwtDecoder(JwtKeys keys, AuthProperties props) {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(keys.publicKey())
        .signatureAlgorithm(SignatureAlgorithm.RS256).build();
    decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
        JwtValidators.createDefaultWithIssuer(props.issuer()),   // exp, nbf, iss
        new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains(props.audience()))));
    return decoder;
}

String issueAccessToken(UserEntity user) {
    Instant now = Instant.now();
    JwtClaimsSet claims = JwtClaimsSet.builder()
        .issuer(props.issuer()).audience(List.of(props.audience()))
        .subject(user.getId().toString())
        .issuedAt(now).expiresAt(now.plus(props.accessTokenTtl()))
        .id(UUID.randomUUID().toString())
        .claim("tv", user.getTokenVersion())                     // token version, for revocation
        .build();
    JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keys.keyId()).build();
    return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
}
```

- **RS256 with an RSA key pair**, loaded from files that the hosting secret store mounts (parse with
  `RsaKeyConverters`). Never put keys in the repository or in `application.properties`. Rotation:
  sign with the new key ID, and let the decoder accept the old public key until the last old token
  has expired (15 minutes).
- **Claims are minimal:** `iss`, `aud`, `sub` (user ID), `iat`, `exp`, `jti` and `tv`. **No role,
  tenant or server claims.** Role and scope come from the database on every request (see
  `multi-tenancy`), so a change applies immediately and nothing in the token can be stale.
- **Revocation:** `app_user.token_version` goes up when a user is disabled, changes or resets their
  password, signs out everywhere, or loses a role. The converter rejects tokens whose `tv` doesn't
  match.

```java
@Component
class HubJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        // Runs under AccessScope.authenticating(); a database error propagates → 500, never 401
        UserEntity user = userLookup.findById(Long.valueOf(jwt.getSubject()))
            .orElseThrow(() -> new InvalidBearerTokenException("Unknown user"));
        if (!user.isActive() || user.isLocked()) throw new DisabledException("User cannot sign in");
        if (user.getTokenVersion() != ((Number) jwt.getClaim("tv")).longValue())
            throw new InvalidBearerTokenException("Token revoked");
        return new JwtAuthenticationToken(jwt, user.authorities(), user.getId().toString());
    }
}
```

Role authorities: `ROLE_PLATFORM_ADMIN`, `ROLE_ENGINEER`, `ROLE_CLIENT_ADMIN`, `ROLE_CLIENT_USER`.
Viewer, Operator and the server settings right are **per server**. They are not authorities; they
live in `AccessScope` (see Authorization).

## Login, refresh, logout

| Endpoint | Does | Returns |
|---|---|---|
| `GET /api/auth/csrf` | Makes sure the `XSRF-TOKEN` cookie is set | 204 |
| `POST /api/auth/login` | Checks email and password | Access token in the body; refresh cookie set |
| `POST /api/auth/refresh` | Rotates the refresh token | New access token; new refresh cookie |
| `POST /api/auth/logout` | Revokes the refresh token family | Cookie cleared; 204 |

```java
public record LoginRequestDTO(@NotBlank @Email String email, @NotBlank @Size(max = 64) String password) {}
public record AccessTokenDTO(String accessToken, long expiresInSeconds) {}
```

**Login rules**

- Always return the same error, `Invalid email or password`, with the same timing. When the email is
  unknown, still run the password encoder against a dummy hash.
- Lock the account after `app.auth.max-failed-logins` failures for `app.auth.lockout`, and also
  throttle by client IP. Log failures with the user ID or IP, never the password.
- A disabled user, or a user whose client is inactive, gets the same generic error.

**Refresh token rules**

- 32 random bytes from `SecureRandom`, base64url-encoded. Store only its **SHA-256 hash** in
  `refresh_token(id, user_id, family_id, token_hash, expires_at, used_at, revoked_at)`. A fast hash
  is right here because the token is high-entropy, and the database lookup goes by hash.
- Cookie: `ia_refresh`, `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/auth`.
- On refresh, accept only an unused, unexpired, unrevoked token. Mark it used and issue a new one in
  the same family. **Reuse of an already-used token means it was stolen: revoke the whole family and
  log a security event.**
- The family has an absolute lifetime (`app.auth.refresh-token-ttl`, default 12 hours: one working
  day). After that the user signs in again.
- On page reload, Angular calls `/api/auth/refresh` to get a new access token.

**Passwords**

- `PasswordEncoder` is a `DelegatingPasswordEncoder` with bcrypt (strength 12) as the default
  encoder, so the algorithm can be upgraded later without a forced reset.
- Users set their password through a one-time invitation or reset link. The token is random,
  stored hashed, single use, and expires after 48 hours. Client users' email addresses must match
  the client's registered email domains.
- **MFA is not decided yet.** Engineers and the Platform Admin can act on client servers, so it is
  strongly recommended. Until it is decided, keep login as a step that can return `MFA_REQUIRED`
  later without changing the API shape.

## Collector authentication

- At server registration, the Platform Admin gets a **one-time install code** (random, stored
  hashed, single use, short expiry). The collector exchanges it at `POST /collector/register` for
  its long-lived **collector token**, which is returned once and stored only as a SHA-256 hash.
- The Platform Admin can revoke a collector token and issue a new install code. A revoked token
  fails on the next request.
- README: collector authentication details are still "proposed, to confirm". Keep the token
  exchange behind one service so the details can change.

```java
@Component
class CollectorTokenIntrospector implements OpaqueTokenIntrospector {
    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        // Runs under AccessScope.authenticating(); a database error propagates → 500, never 401
        CollectorCredentialEntity c = credentials.findActiveByTokenHash(Hashes.sha256(token))
            .orElseThrow(() -> new BadOpaqueTokenException("Unknown collector token"));
        return new DefaultOAuth2AuthenticatedPrincipal(c.getCollectorId().toString(),
            Map.of("server_id", c.getServerId(), "tenant_id", c.getTenantId()),
            List.of(new SimpleGrantedAuthority("COLLECTOR")));
    }
}
```

## Lookups before the scope exists

User, credential and refresh-token tables are under row-level security, but authentication happens
**before** the real `AccessScope` is known. Run those lookups under `AccessScope.authenticating()`
(see `multi-tenancy`). That scope can read accounts and credentials in all tenants, never any
monitoring data. Use it only in the `security` package, and only for authentication lookups and for
resolving the real scope.

## Authorization

- **Coarse role checks** go in the chain (`/api/platform/**`) or in `@PreAuthorize("hasRole(...)")`.
- **Per-server checks** go through one bean that reads `AccessScope`, never through role checks:

```java
@PreAuthorize("@access.canOperate(#serverId)")      // Operator on this server, and client approved actions
public CommandId endJob(Long serverId, EndJobRequestDTO request) { ... }

@PreAuthorize("@access.canEditSettings(#serverId)") // settings right, or client admin when allowed
public void updateSchedule(Long serverId, UpdateScheduleRequestDTO update) { ... }
```

- A server outside the caller's scope gives **404**, not 403 (see `multi-tenancy`). A server in
  scope where the caller lacks the right (a Viewer sending a command) gives **403**.
- The Platform Admin has no access to monitoring data. Endpoints for snapshots, history, events and
  commands never list `PLATFORM_ADMIN` as allowed.
- `@PostAuthorize` is not used for tenant checks: by then the data has already been loaded.

## Errors

- 401 and 403 use the company `ApiResponse` envelope, written by `ApiResponseSecurityHandlers`
  (see `rest-api-conventions`): `authentication.required` on the user API and
  `collector.token.invalid` on the collector API. `@RestControllerAdvice` cannot catch exceptions
  thrown in filters, which is why the chains write the envelope themselves.
- `@PreAuthorize` denials are thrown inside the controller call, so `GlobalExceptionHandler` maps
  them to 403 `access.denied`, never 401.
- Login failures go through `GlobalExceptionHandler` with `auth.invalid.credentials` (401) or 429
  when throttled.
- An invalid token on any route is 401, even on a route that allows anonymous access.
- Database or downstream failures during authentication stay **500**. Never catch
  `AuthenticationServiceException` or `DataAccessException` and turn them into 401.
- **Never log** access tokens, refresh tokens, collector tokens, install codes, invitation links or
  passwords. This includes request logging and Actuator `httpexchanges`.

## Configuration (application.properties)

```properties
app.auth.issuer=https://hub.example.invalid
app.auth.audience=ia-hub
app.auth.access-token-ttl=15m
app.auth.refresh-token-ttl=12h
app.auth.max-failed-logins=5
app.auth.lockout=15m
app.auth.invitation-ttl=48h
# PEM files mounted by the hosting secret store; never commit keys
app.auth.key-id=${JWT_KEY_ID}
app.auth.public-key-location=${JWT_PUBLIC_KEY_LOCATION}
app.auth.private-key-location=${JWT_PRIVATE_KEY_LOCATION}
```

Bind these to an `@ConfigurationProperties` record (`AuthProperties`) with `Duration` fields and
`@Validated`.

## Tests (required for any change in this area)

Use `@SpringBootTest` with `@AutoConfigureMockMvc`, Testcontainers PostgreSQL 18 and real tokens
signed with a test key pair. Use `@MockitoBean` and `@MockitoSpyBean`, never `@MockBean`.

- A token that is expired, tampered, signed with the wrong key, or has the wrong `iss` or `aud` →
  401.
- A valid token for a disabled user, or with an old `tv` → 401.
- The database being down during token conversion or introspection → 500, not 401.
- Refresh without the `X-XSRF-TOKEN` header → 403. Refresh rotates the token; reusing the old token
  revokes the family.
- Login gives the same error for an unknown email and a wrong password; lockout after N failures.
- Collector: unknown token → 401; revoked token → 401; an install code works only once.
- A client user calling `/api/platform/**` → 403; a Viewer sending a command → 403; an engineer
  asking for an unassigned server → 404.
- The Platform Admin gets 403 or empty results from every monitoring endpoint.

## Gotchas

- Agent adds jjwt or writes a custom `OncePerRequestFilter` for JWTs → use the resource server with
  `NimbusJwtEncoder` and `JwtDecoder`.
- Agent puts roles, tenant or server IDs in the JWT → keep claims minimal; load scope from the DB.
- Agent makes the refresh token a JWT, or returns it in the response body → opaque value, `httpOnly`
  cookie only.
- Agent stores the access token in `localStorage` → memory only; reload calls refresh.
- Agent disables CSRF on `/api/auth/**` → that chain relies on a cookie, so CSRF stays on.
- Agent adds `/register` → no self-registration; use invitations.
- Agent uses bcrypt for collector or refresh tokens → SHA-256 of a high-entropy token, looked up by hash.
- Agent queries users before a scope is bound → use `AccessScope.authenticating()`, or RLS returns
  nothing.
- Agent maps a DB error to 401 → it stays 500.
- Agent uses non-lambda chaining, `antMatchers()` or `WebSecurityConfigurerAdapter` → removed in
  Security 7.
- Agent forgets `@EnableMethodSecurity` → `@PreAuthorize` is silently ignored.
- Agent uses `SessionCreationPolicy.IF_REQUIRED` → every chain is `STATELESS`.
- Agent uses `@MockBean` → removed in Boot 4; use `@MockitoBean`.
- Agent writes config in `application.yml` → `application.properties` only.
- Agent returns Problem Details or Boot's default error JSON → the `ApiResponse` envelope everywhere.

## Verification scope

Illustrative code, not compiled against this repository. Target: Java 25, Spring Boot 4.2.0,
Spring Security 7, PostgreSQL 18, Maven. Check class names against the Security 7 API before
copying.
