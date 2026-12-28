# Running locally

Setting the project up, running the server on the JVM and as a native image, and running both test
suites. What the server *is* is [the index](index.md); how to configure a real deployment is the
[public documentation](https://sympauthy.github.io/technical/configuration/).

## Requirements

- **Oracle GraalVM 25** — the JDK Gradle runs on, so `JAVA_HOME` points at it. The native build
  takes `native-image` from that JDK and does not read `GRAALVM_HOME`, whatever the plugin's error
  says. A standard JDK 25 runs everything else.
- **Docker**. The repository tests start a PostgreSQL container, so `./gradlew test` needs it too.
- **Access to github.com** as well as the Maven repositories. The build takes the design system
  from a tag's archive there.
- **A GitHub Packages token with `read:packages`**, for the integration tests only. The
  Testcontainers helper library they use is published there and needs authentication even to read.

## Configuration

The server reads a YAML file named by `MICRONAUT_CONFIG_FILES`, and layers it over the defaults
selected by `MICRONAUT_ENVIRONMENTS`. For development, put yours in `config/application.yml` —
git ignores every YAML file in that directory, and none is shipped there.

A development configuration needs a datasource, an issuer, at least one client, the page addresses
of a flow, and to say that nobody reaches the server over TLS. This is enough to sign in end to end:

```yaml
r2dbc:
  datasources:
    default:
      url: r2dbc:h2:file://localhost/./sympauthy

auth:
  issuer: http://localhost:8080

urls:
  root: http://localhost:8080

server:
  ssl:
    termination: none

templates:
  clients:
    default:
      authorization-flow: local

clients:
  dev:
    kind: first-party
    public: false
    secret: dev
    allowed-grant-types: [ authorization_code, refresh_token, client_credentials ]
    allowed-redirect-uris: [ https://example.com ]
    default-scopes: [ openid, profile ]
    allowed-scopes: [ openid, offline_access, profile, phone, users:read, users:claims:read, users:claims:write ]

flows:
  local:
    type: web
    sign-in: http://localhost:5173/sign-in
    sign-up: http://localhost:5173/sign-up
    consent: http://localhost:5173/consent
    collect-claims: http://localhost:5173/claims/edit
    validate-claims: http://localhost:5173/claims/validate
    error: http://localhost:5173/error
```

**`server.ssl.termination: none` is what lets the server answer plain HTTP at `http://localhost`.**
Without it the server answers HTTPS, from a certificate the file does not name, and refuses an
`http` root and issuer — see [SSL](ssl.md#the-configuration-says-where-tls-ends).

**The flow addresses point at the sign-in pages, which are a separate application.** They do not
have to be running for the server to start, but a flow cannot be completed without them.

**A configuration error takes readiness down rather than stopping the process**, so a server that
starts and then reports itself unhealthy is telling you to read the startup log. Every error in the
file is reported at once — see [the `config` layer
standard](../standards/config-layer-code-standard.md).

### Signing in as an administrator

**Adding `admin` to `MICRONAUT_ENVIRONMENTS` brings the console the server serves at `/admin`**,
with the client it signs in through and the invitation that creates the first administrator. The
run command below does it, and a configuration needs nothing more to sign in there.

**Running the admin pages from their own repository is what needs configuration.** Name the
addresses they run at — a list named in your file replaces the shipped one rather than adding to
it, so keep the ones you still sign in from, or the address you dropped answers
`client.redirect_uri.not_allowed`:

```yaml
clients:
  admin:
    allowed-redirect-uris:
      - http://localhost:5174/callback                         # the admin pages in development
      - http://localhost:8080/admin/callback                   # the console the server serves
      - http://localhost:8080/swagger-ui/oauth2-redirect.html  # the Authorize button
    allowed-post-logout-redirect-uris:
      - http://localhost:5174                                  # the admin pages in development
      - http://localhost:8080/admin                            # the console the server serves

invitations:
  first-admin:
    url-template: "http://localhost:5174/register?invitation_token={token}"
```

### Choosing a database

H2 in a local file, which is the default above and survives restarts:

```yaml
url: r2dbc:h2:file://localhost/./sympauthy
```

H2 in memory, which is empty on every start. `DB_CLOSE_DELAY=-1` keeps it for the life of the
process: without it H2 discards the database when the migration's connection closes, and the server
then reads an empty one:

```yaml
url: "r2dbc:h2:mem://localhost/sympauthy?DB_CLOSE_DELAY=-1"
```

PostgreSQL, which is what a deployment runs:

```yaml
url: r2dbc:postgresql://localhost:5432/sympauthy
```

The schema is migrated at startup against whichever is configured. A migration whose version is
unreleased may be [edited in place](../standards/database-standard.md#migrations), so pulling a
change to one means recreating the database rather than migrating it.

## Running the server

```sh
MICRONAUT_CONFIG_FILES=$(pwd)/config/application.yml \
MICRONAUT_ENVIRONMENTS=default,admin \
./gradlew :server:run
```

In IntelliJ, a **Micronaut** run configuration on `com.sympauthy.Application`, with the classpath of
`sympauthy.server.main`, the working directory at the project root, and those two variables in the
environment.

To sign in end to end, open the authorize endpoint with a client from the configuration:

```
http://localhost:8080/api/oauth2/authorize
  ?client_id=dev
  &redirect_uri=https://example.com
  &response_type=code
  &code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM
  &code_challenge_method=S256
```

That challenge is the S256 hash of the verifier `dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk`; use
the verifier when exchanging the code at the token endpoint.

**The first administrator registers through the link the startup logs**, and nothing signs in as
one before that:

```
Bootstrap invitation 'first-admin' created for audience 'admin'. Registration URL: http://localhost:8080/admin/register?invitation_token=...
```

The address is the invitation's `url-template`, so with the override above it points at the admin
pages in development instead.

**Take the link from the latest startup**, because each one revokes the link before it. Once an
administrator has registered the line stops appearing, and the console and the Authorize button
both let them in.

**Swagger UI drives the same API from a browser, at `http://localhost:8080/swagger-ui/`.** Press
**Authorize**, pick the `admin` scheme, enter the client id `admin` and leave the secret empty: the
`admin` environment allows Swagger UI's callback and its client is public, so the flow completes
with PKCE. Signing in needs the administrator registered above.

**A client of your own is usable there once `${urls.root}/swagger-ui/oauth2-redirect.html` is one of
its `allowed-redirect-uris`.** Swagger UI derives that address from the page it runs on, which is
why `/swagger-ui` and `/swagger-ui/` both land on `/swagger-ui/index.html`. The documentation
declares a scheme per kind of token: `user` signs a person in through the same flow as `admin`, and
`client` is client credentials and takes a client id and a secret instead.

### Watching the telemetry

**[otel-tui](https://github.com/ymtdzzz/otel-tui) is a collector and a viewer in one terminal**, so
the traces, metrics and log records of [telemetry](telemetry.md) can be read without running a
backend. Start it before the server:

```sh
docker run --rm -it -p 4318:4318 ymtdzzz/otel-tui:latest
```

Then turn telemetry on in your configuration, name it as the collector, and turn traces on:

```yaml
micronaut:
  otel:
    enabled: true
otel:
  traces:
    sampler: parentbased_always_on
  exporter:
    otlp:
      endpoint: http://localhost:4318
```

**Traces ship off, so the sampler is the line that makes them appear.** Without it otel-tui shows
the metrics and the log records and no span —
[telemetry](telemetry.md#traces-ship-off) says why.

**The rest is shipped in `application.yml`**: every signal exported over OTLP, the protocol, a
metric export every ten seconds, traces off and `/health` left out of them —
[telemetry](telemetry.md#what-a-deployment-gets) says why.

**Only port 4318 is published, because the server speaks `http/protobuf` alone.** The gRPC port
otel-tui also listens on has no sender in the server to reach it.

**otel-tui keeps what it receives in memory**, so it starts empty every time. Stopping it while the
server runs degrades the `collector` condition, with the ERROR that comes with it, until it is
started again — that is the outage [telemetry](telemetry.md#when-the-collector-does-not-answer)
describes, not a fault in the setup.

## The native image

```sh
./gradlew nativeCompile

MICRONAUT_CONFIG_FILES=$(pwd)/config/application.yml \
MICRONAUT_ENVIRONMENTS=default,admin \
./server/build/native/nativeCompile/server
```

Compilation is slow — minutes, not seconds — so in IntelliJ it is worth two configurations: one that
compiles and runs, and one that only runs the binary already built.

**This is the artifact a deployment runs, and it is the only way to exercise
[the native-image rules](../standards/native-image-standard.md).** A change touching generated
mappers, reflection or resource loading is not finished until this has run.

## Tests

```sh
./gradlew test                          # unit tests; needs Docker for the repository tests
./gradlew test --tests 'com.sympauthy.business.scope.ScopeManagerTest'
./gradlew compileKotlin                 # compile only
./gradlew detekt                        # static analysis; the rule set is detekt.yml
./gradlew detektAutoCorrect             # fix what the analysis can, e.g. the import order
./gradlew :server:koverHtmlReport       # coverage report; runs the tests, so it needs Docker
./gradlew build                         # compile, analyse, test, package
```

### Integration tests

They live in their own module, need Docker, and **never run as part of `build`, `check` or `test`**.
They boot the server as a container and drive it over HTTP against both databases.

By default they pull a published nightly image, which does not contain your working tree. To test
what you have actually changed, build an image from it first:

```sh
# 1. Build a JVM image from the working tree. Seconds, and no GraalVM needed.
./gradlew :server:dockerBuild

# 2. Authenticate to GitHub Packages so the Testcontainers helper resolves.
export GITHUB_ACTOR=$(gh api user --jq .login)
export GITHUB_TOKEN=$(gh auth token)

# 3. Run the suite against it.
./gradlew :integration-tests:integrationTest -Dsympauthy.image=server:latest
```

**Rebuild the image after every code change.** The tests point at a tag, not at your source, and a
stale image fails or passes for reasons that have nothing to do with what you just wrote.

One scenario:

```sh
./gradlew :integration-tests:integrationTest -Dsympauthy.image=server:latest \
  --tests '*AuthorizationCodeGrantComplianceIT'
```

**A JVM image is not the image CI runs.** It exercises the code but none of the closed-world
constraints, so a green local run is necessary and not sufficient. What the tests are expected to
prove is [the testing standard](../standards/testing-standard.md).

#### Changing a flow-configuration response

The Testcontainers helper library parses the flow configuration the server returns, so changing the
shape of one of those responses breaks the integration tests in a way that looks unrelated to the
change. Those resources are a wire format shared with another repository, and altering one means
releasing that library and bumping it here in the same change.

---

← [How the system works](index.md)
