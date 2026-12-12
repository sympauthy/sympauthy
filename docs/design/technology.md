# Technology

What this server is built on, and why each piece was picked. The rules that follow from these
choices live in [the code standards](../standards/general-code-standard.md); this is the list and
the reasoning.

## The application

### [Micronaut](https://micronaut.io)

The application framework. Dependency injection and configuration are resolved at compile time
rather than by scanning at startup, which is what makes a native image both feasible and small:
there is little left to reflect over.

### Kotlin [coroutines](https://kotlinlang.org/docs/coroutines-overview.html)

The concurrency model throughout. Controllers, managers and repositories are `suspend`, or answer a
`Flow` where they stream rows, so no request occupies a thread while waiting on a database or on a
third-party provider.

## What ships

### [GraalVM native image](https://www.graalvm.org/reference-manual/native-image/)

The production artifact is compiled ahead of time, for a startup measured in milliseconds and a
memory footprint a small deployment can afford. A JVM run is what development uses, and the
difference between the two is a standard of its own: [native
image](../standards/native-image-standard.md).

### [distroless](https://github.com/GoogleContainerTools/distroless)

The base of the published Docker image. A compiled binary needs no runtime installed under it, so
the base holds the two libraries the binary links against and neither a shell nor a package manager:
there is nothing for a process that escapes the server to reach for, and nothing to patch that the
server does not use. The image runs as a non-root user for the same reason, which is what a
configuration file or a database file mounted into it has to be readable by, and an H2 database
file writable by.

## Persistence

### [Micronaut Data R2DBC](https://micronaut-projects.github.io/micronaut-data/latest/guide/#r2dbc) over PostgreSQL and H2

Reactive, non-blocking data access, which is what lets a repository method be `suspend` rather than
a blocking call wrapped in a dispatcher. Two databases because a deployment should be able to try
this server with no database to install; [what that
costs](../standards/database-standard.md#one-schema-spelled-per-dialect) is paid in the schema.

### [Flyway](https://documentation.red-gate.com/flyway)

Schema migration, run at startup against whichever dialect is configured.

## Cryptography

### [Nimbus JOSE + JWT](https://connect2id.com/products/nimbus-jose-jwt)

Every JWT and JWK operation: signing, verification, key-set serialization. **This is the only JWT
library, and a second one is not introduced.** Two libraries would mean two answers to which
algorithms are acceptable and two places a signature is verified, and the one an attacker cares
about is whichever is more permissive.

### [Bouncy Castle](https://www.bouncycastle.org) and the JDK's own cryptography

The primitives underneath: hashing, key generation, the algorithms the configuration allows.

### [webauthn4j](https://webauthn4j.github.io/webauthn4j/en/)

Every WebAuthn ceremony a [passkey](passkeys.md) goes through: reading what a browser answers,
checking the domain, the origin, the challenge and the flags it carries, and verifying the signature
with the key the passkey was registered with. A ceremony is a binary format, a COSE key and three
signature algorithms, and getting any of them wrong is a credential accepted that should not be, so
it is the verification Spring Security and Keycloak already rely on rather than one written here. It
reads its model through Jackson 3, the version the framework runs on, and that model is declared to
[the native image](../standards/native-image-standard.md) under the server's own metadata, since
the library ships none.

## Configuration and content

### [EvalEx](https://github.com/ezylang/EvalEx)

The expression language a deployment writes its rules in — which scopes are granted, which client
may act for a person, who reads and writes a claim. An expression evaluator rather than a plugin
interface because these rules are configuration, and configuration should not need a build.

### [FreeMarker](https://freemarker.apache.org)

Mail templates. Their structure only; every string in them comes from [a message
bundle](../standards/i18n-standard.md).

## Observability

### [OpenTelemetry](https://opentelemetry.io)

Traces, metrics and log records, from one SDK over one vendor-neutral protocol, so that a deployment
picks its own backend behind a collector and this server ships an integration with none of them.
Micronaut's tracing module builds the SDK and instruments the HTTP server and client, and the server
traces its own queries over [r2dbc-proxy](https://github.com/r2dbc/r2dbc-proxy);
[telemetry](telemetry.md) is what leaves, and why nothing does until a deployment turns it on.

## Testing

### [JUnit](https://junit.org) and [MockK](https://mockk.io)

Unit testing, with [Testcontainers](https://testcontainers.com) starting the PostgreSQL a repository
test runs against and the server the [integration tests](../standards/testing-standard.md) drive.

## The build

**One annotation processor runs over this source, and a library that needs a second is not taken.**
A second processor is a second pass over every class, generating its own copy of the bean
definitions, the serializers and the OpenAPI document, and the jar keeps whichever copy it packs
first. Mapping between the layers was generated by such a library and is written by hand for that
reason: [the mapper](../standards/business-layer-code-standard.md#the-mapper) says what that costs.

**The build pins its own tooling for reasons that are written down where they are pinned.** A build
tool version this project cannot move past, a dependency excluded to avoid a clash: each carries its
reason as a comment beside the constraint, because a version range with no explanation is one
somebody eventually widens.

## What this document does not settle

**When a pick is revisited.** Each entry says why it was chosen and none says what would unseat it,
so a library that stops being maintained, or a framework release that changes what a native image
costs, is noticed by whoever trips over it rather than by anything written here.

**What a dependency has to clear before it joins the list.** The ones here were each argued on their
own, and no bar is stated — not a licence policy, not a maintenance signal, not a limit on how much
a new library may add to the native image.

**The versions.** They are in the build files, which are the authority, and nothing here tracks
them or says which are pinned against which.

---

← [How the system works](index.md)
