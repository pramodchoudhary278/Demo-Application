# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Layout

The Maven project lives in the nested `iA-Monitor-Java/` directory, not at this root. Run all build commands from there.

This is a fresh Spring Initializr skeleton: a single `@SpringBootApplication` class (`com.pio.iamonitor.IAMonitorJavaApplication`), a `contextLoads` test, and `application.properties` holding only `spring.application.name`. No domain code, persistence, or other modules exist yet.

## Stack

- Spring Boot 4.2.0 (`spring-boot-starter-parent`), Java 25
- `spring-boot-starter-webmvc` (servlet Spring MVC); tests use `spring-boot-starter-webmvc-test` (JUnit 5)
- Maven 3.10.2 via the wrapper (`mvnw` / `mvnw.cmd`, `only-script` distribution, so no wrapper jar is committed)
- Spring Boot 4 split the old monolithic starters: web is `starter-webmvc`, and test support is per-starter (`starter-<x>-test`), not a single `starter-test`. Follow that pattern when adding dependencies.

## Commands

Run from `iA-Monitor-Java/` (on Windows PowerShell use `.\mvnw.cmd`):

```sh
./mvnw spring-boot:run                     # run the app (port 8080 by default)
./mvnw test                                # all tests
./mvnw test -Dtest=IAMonitorJavaApplicationTests            # one test class
./mvnw test -Dtest=IAMonitorJavaApplicationTests#contextLoads  # one test method
./mvnw package                             # build the executable jar into target/
./mvnw spring-boot:build-image             # build an OCI image
```

No linter or formatter is configured.

## Notes

- `pom.xml` contains empty `<license>`, `<developers>`, `<scm>` etc. elements on purpose: they stop those values being inherited from the Spring Boot parent POM (see `HELP.md`). Remove them only if you want the inheritance.
- New code goes under `com.pio.iamonitor` (or subpackages) so component scanning from the application class picks it up.
