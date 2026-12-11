# Telemetry

What the server exports about itself to an OpenTelemetry collector: the metrics that come with the
requests it serves, the calls it makes and the runtime, the metrics an authorization server is run
by, every log record stamped with the trace it was written under, and — once a developer turns
traces on — a span per request it serves, per call it makes, per query a request sends its
database, and per wait and stage of a request its route does not name.
All of it leaves through one SDK, over one exporter, to one collector a deployment names, and none
of it leaves until one is named. [The record of security events](audit.md) reaches the same
collector over an exporter of its own, copied from the SDK's.

The rules a change is held to — what an exported attribute may carry, how an instrument is named
— are [the telemetry standard](../standards/telemetry-standard.md). What the server says on its
console when the collector stops answering is [logging](logging.md)'s, which this document only
adds a condition to.

## What a deployment gets

**Nothing is exported until a deployment turns telemetry on.** `application.yml` ships
`micronaut.otel.enabled: false`, which removes the integration whole: no SDK is built, no request
opens a span, no exporter thread starts and no socket is opened. That is what a self-hosted server
owes the person running it, who may have no collector at all, and whose server would otherwise be
degraded from its first export — see [the design
FAQ](design-faq.md#is-telemetry-turned-off-by-leaving-the-exporters-unset).

**A deployment turns it on with the flag and the collector's endpoint, and writes nothing else.**

```yaml
micronaut:
  otel:
    enabled: true
otel:
  exporter:
    otlp:
      endpoint: http://collector:4318
```

**One collector for every signal, configured under one prefix.** Every key but the flag is under
`otel`, the endpoint under `otel.exporter.otlp`, and the service is named `sympauthy` without a key
of its own; `otel.resource.attributes` is where a deployment adds its environment or its region. A
single backend of the deployment's choosing sits behind the collector, and this server ships no
integration with any of them — see [the design
FAQ](design-faq.md#why-the-opentelemetry-sdk-rather-than-micrometer).

**Each process exports as an instance of its own**, under a `service.instance.id` drawn at startup
unless `otel.resource.attributes` names one. Under one identical resource the instances' series
would merge at the collector, a gauge reading as whichever exported last.

**What does not depend on the deployment ships in `application.yml` with the flag.** The file
ships:

- every signal exported over OTLP, since the server sends to one collector or to none; a deployment
  that wants one of them alone sets the others' exporter to `none`;
- the protocol, `http/protobuf`, because it is the only one the server can send, while the SDK
  falls back to `grpc` when none is named and would then export nothing;
- a metric export every ten seconds, rather than the SDK's minute;
- traces turned off by the sampler, since a span is a developer's signal rather than an
  operator's — see [Traces ship off](#traces-ship-off);
- `/health.*` excluded from tracing, since a liveness probe every few seconds would otherwise be the
  most-traced route in a deployment that turns traces on.

## Logs

**Every record logback is handed is exported, at every level, carrying the trace and span it was
written under.** A line written while a request was served is read at the collector beside that
request's spans.

### What a record carries

**A log record carries what the line carries.** The record is the line, its level and its logger,
held to [the logging standard](../standards/logging-standard.md)'s rule that no line carries a
credential.

### How a record reaches the SDK

**The appender is OpenTelemetry's, and `logback.xml` places it beside the console's queue, not
behind it.** The tracing module installs the SDK into it once the application has started. The trace
a record is stamped with is read from the thread that logged it, so a record handed to the queue's
thread first would carry none. What it costs the caller is the record built there, with a logged
throwable's stack trace rendered as text, and one add to the SDK's queue. The same file silences the
SDK's own loggers, which write through `java.util.logging`, by setting the levels logback propagates
to them.

**With telemetry off, the server detaches the appender at startup.** `logback.xml` is read before
the flag can be, so the appender is always attached; with no SDK ever installed into it, it would
hold every record it is handed until its queue of a thousand filled, then say so on stderr.

## Metrics

**The duration of every request served and every call made arrives keyed by route, method and
status**, beside [what an authorization server counts](#what-an-authorization-server-counts) and
[the runtime metrics](#only-the-runtime-metrics-a-native-image-can-fill). Each is exported as its
running total, every ten seconds.

### What the framework measures

**The HTTP instrumentation is the framework's own.** The request durations come from the
instrumenters that open the spans, on the same resource and under the same attributes. What they
cannot say about an authorization server, the server counts itself.

### What an authorization server counts

**A request's duration by route does not answer what an operator is asked.** One route serves every
grant at the token endpoint, a flow page answers `200` whether the person moved on or was sent
back, and a password being guessed or a cleanup job that stopped leaves no trace in it. The server
counts each kind of event an operator watches with a metric of its own.

| Metric | What it answers |
| --- | --- |
| `sympauthy.token.request.duration` | which client is misconfigured; refreshes refused after a consent was revoked; a client failing once it starts using DPoP |
| `sympauthy.access_token.validation.duration` | what checking a token costs; a wave of revoked tokens presented |
| `sympauthy.grant.revocations` | grants revoked, and by what |
| `sympauthy.flow.sessions.started` | authorization requests refused before a person sees a page |
| `sympauthy.flow.session.duration` | how long a flow takes, and how often one fails or is cancelled |
| `sympauthy.flow.sessions.expired` | where people give up |
| `sympauthy.authentication.attempts` | password and second-factor guessing; sign-up waves; failures per provider |
| `sympauthy.validation_code.checks` | a validation code being guessed |
| `sympauthy.password.hash.duration`, `.active` | the CPU sign-ins cost, and the size of an attack |
| `sympauthy.condition.degraded` | what `/health` reports, as a number an alert can watch |
| `sympauthy.remote_call.duration` | a slow or failing provider, receiver or mail server |
| `sympauthy.mail.sends` | which mails go out, and a sweep of addresses through the password reset |
| `sympauthy.queue.pending`, `.oldest_age` | a destination that is not keeping up with what is queued for it |
| `sympauthy.queue.given_up` | what was promised and never delivered, because it expired or could not be built |
| `sympauthy.job.run.duration`, `sympauthy.job.deletions` | a cleanup job that fails or never runs; how fast its tables grow |
| `sympauthy.lock.wait.duration` | contention on the locks transactions take, by what was locked |
| `netty.eventexecutor.tasks.pending` | a Netty event loop falling behind, on the server's side or the database's |
| `executor.active` | how busy the pool `suspend` routes resume on is |
| `netty.allocator.memory.used` | the memory Netty holds off the heap, which a native image reports nowhere else |

**Every metric says how its event ended the same way**: `outcome` is `success`, `refused` where the
caller caused it, or `error` where the server or a dependency failed, and `error.type` is the error
code the caller was answered with, or the failure's class where it carried none — see [the design
FAQ](design-faq.md#does-a-metric-count-its-failures-beside-its-successes-or-under-an-attribute).
What an attribute may carry is [the telemetry standard](../standards/telemetry-standard.md)'s:
never a value a request sent, and `client_id` only once the client has been found.

**A flow session ends `completed`, `failed` or `cancelled`; an expired one is counted apart**, once
it is collected, under `stalled_step`, the first step it had not finished. Each of the three carries
the type of flow the session ran as `flow_type`.

**A password sign-in's refusals stay one code.** An unknown identifier, an account that is not
enabled and a wrong password are answered alike so that a response does not say which accounts
exist, and the metric keeps to the codes. A sign-up is an attempt under `kind` `sign_up`, a
provider's callback included when it created the account. A code typed to reset a password is one
under `kind` `reset`, a code typed for an identifier no account holds among the refusals, so a
rising refusal rate is a code being guessed; asking for a code is not one, and neither is a new
password the rules refuse.

**A mail is counted by which mail it is, beside the call carrying it.** The call is the dependency's
— whether the mail server answers, and how fast — and `sympauthy.remote_call.duration` answers it
under `condition` as it answers a provider's. The mail is this server's own event: `mail` says
which one went out, the notices of the password reset each under a value of their own, so that a
burst of notices to addresses no account uses shows rather than folding into the codes. The mail
kinds are `Mail`'s values. A send is one attempt, counted by how that attempt ended: a mail
[retried](mail.md#what-the-mail-server-answers-decides-whether-a-mail-is-tried-again) is counted
once per attempt, a temporary refusal as `error` under its reply code — the mail server answered,
so its call is `refused` and its condition stays well — and a refusal for good as `refused`. A mail
that never reached the mail server, because it could not be built, is no send. An item a previous
build queued under a kind this build sends no `Mail` of cannot be built either, and is given up
unsent and counted under no kind, since every kind is counted under the set this build ships.

**What waits to be delivered is counted by `destination` and `kind`.** For a mail, `destination` is
`mail` and `kind` is the value `mail` carries on a send; for a logout token, `destination` is the
receiver's, `receiver:<id>`, named as its condition is, and `kind` is `backchannel_logout`; for a
Shared Signals event, the destination is the receiver's too, and `kind` is the event's —
`session_revoked`, `credential_change` or `verification`; for a security event, `destination` is
`collector` and `kind` is `audit`.
`sympauthy.queue.pending` and `sympauthy.queue.oldest_age`, in seconds and `0` when nothing waits,
are read by each poll and published as it read them; every instance reads the same backlog, so a
dashboard takes the largest value across instances rather than their sum. A backlog alone degrades
nothing: the destination's condition says when the destination is down. `sympauthy.queue.given_up`
counts what no other metric does — an item that expired, under `error.type` `expired`, one whose
receiver, callback, client or the reference between them the configuration no longer offers, under
`unconfigured`, and one that could not be built or failed in no listed way, under the class of what
failed rather than of the mail sender's wrapper around it — and a mail refused for good is on its
send instead. The notice that a password changed, meeting temporary refusals for its week, keeps
`oldest_age` growing under a condition that is well, which a stream of `error` sends under a `4xx`
reply code tells from an outage. [The design
FAQ](design-faq.md#is-a-mail-sent-counted-on-the-call-carrying-it) holds the shape that lost.

**A use case is counted by its manager, never by a controller**, so that it is counted whichever
caller ran it; the token endpoint's work past the HTTP layer is `TokenRequestManager`'s for that
reason. A request refused before a manager is called, such as a client that fails to authenticate
or an unsupported grant type, is left to `http.server.request.duration` — see [the design
FAQ](design-faq.md#is-a-use-case-counted-by-its-controller-or-by-its-manager). An access token's
check is the exception, counted by the validator in `security`, which makes it before any route.

**A condition is published by its state, and a remote call by its report.**
`sympauthy.condition.degraded` is `1` exactly while `/health` reports the condition degraded, its
breaker open or not, under its name there — a provider's as `provider:<id>`, a receiver's as
`receiver:<id>`, whichever client a call to it was made for. A call made outside the process goes
through `RemoteCallMonitor`, which times it and reports how it ended to its condition: a remote call
is always a condition's, and a condition such as the console's queue is not always reached by a call
— see [the design FAQ](design-faq.md#are-a-condition-and-the-calls-reported-to-it-one-metric).
`error` is exactly a call that degraded its condition, and `refused` an answer to what was sent,
which recovers it as a success does. `error` is typed by the status — a `3xx` a receiver answered a
callback with included — `timeout` or `connection`; `refused` by the `4xx`, or by the error code of
an answer that could not be used; either by the failure's class where none of these applies. A call
a provider's or a receiver's [circuit breaker](logging.md#when-a-dependency-keeps-failing) refused
is recorded under `rejected`, with the condition and the operation it would have carried, no
`error.type`, and the time the refusal took: those calls appearing is what tells an open breaker
from a degraded one, and no metric family is added for the breakers. The collector's exports report
to its condition alone, since it recovers only once every signal has. A provider's id token is
checked locally, and only the fetch of its key set is a call, `jwks`, which the JWT library makes
outside the HTTP client the framework instruments.

**The database is only a condition, and no metric times a query.** A query's span says how long it
took, once traces are on; whether a histogram over every query earns its series is left open below.
A call its breaker refused is therefore on no metric of its own: a request it cut is counted by
`http.server.request.duration` as the `503` it is answered with, an authorization request sent back
to its client as the `303`, and every cut authorization request by `sympauthy.flow.sessions.started`
under `error.type` `temporarily_unavailable`.

**A scheduled job's run ends `success`, `error`, or `skipped` where another instance holds its
lease, and a failing run is reported rather than thrown.** Thrown, it would reach the scope the job
was launched in, which carries no handler, so neither the log nor a metric would see it.

**A technical metric takes the name an existing convention gives it**, so that an operator reads it
with what they already know: OpenTelemetry's first, then a major library's — see [the design
FAQ](design-faq.md#is-a-technical-metric-named-by-this-server-or-by-an-existing-convention). The
`sympauthy.` metrics are the business ones and those about this server's own notions.

**Where work waits is measured where it queues.** Each event loop reports its backlog under its
thread's name, as Micrometer's binder does; a loop keeps its connections for life, so one blocked
loop stalls only its own share. The thread count says nothing, since every pool reaches its size at
idle; the pool `suspend` routes resume on is measured by the tasks running on it, as Micrometer's
`executor.active` under `name` `request`.

### Only the runtime metrics a native image can fill

**The production artifact is a native image, and most of what the platform's management beans
report is empty there.** A probe built with GraalVM 25, its Serial collector and no monitoring
options, compared each reading against a JVM run:

| Read from | In a native image | Exported |
| --- | --- | --- |
| heap usage, per pool | real values | `jvm.memory.used`, `.committed`, `.limit` |
| non-heap pools | always `0`: code is compiled into the image | no |
| garbage-collection notifications | registered, never sent | no `jvm.gc.duration` |
| each collector's count and accumulated time | real values | `jvm.gc.collections.count`, `.elapsed` |
| thread count, daemon or not | real values | `jvm.thread.count` |
| threads per state | nothing | no |
| classes loaded, JIT compilation | always `0`, or absent | no |
| buffer pools | no bean at all | no |
| process CPU time, processor count | real values | `jvm.cpu.time`, `jvm.cpu.count` |

**A metric that is always zero is not exported.** A permanently empty `jvm.class.loaded` reads as a
fact about the server, and it is not one. The JVM run exports the same set, so development and
production are read the same way.

**Garbage collection is read from the collectors themselves.** It says how many collections there
were and how long they took in total, and never how long one pause took: nothing a native image
fills can say more. The names are OpenTelemetry's JMX metrics', since the semantic conventions'
only GC metric is the per-pause duration.

**The server reads these itself rather than through OpenTelemetry's runtime instrumentation.** That
instrumentation registers all of its readings or none, and the empty non-heap pool is a series of
the heap metrics rather than an instrument that could be left out — see [the design
FAQ](design-faq.md#are-the-runtime-metrics-read-through-opentelemetrys-runtime-instrumentation).

### Where the instruments live

**The instruments are in `platform/telemetry/`, one class per subject.** They
are built on the `OpenTelemetry` bean, OpenTelemetry's no-op while telemetry is off, so the code
recording them has one path either way. `Throwable.toOutcome()`, in `exception/`, is the one place a
failure becomes an `outcome` and an `error.type`; `RemoteCallMonitor`, in
`platform/health/`, is the one place a remote call is timed and reported to
`ConditionMonitor`.

## Traces

**Traces ship off, and a developer turns them on with one key.** Once on, a server span arrives per
request, named by its route, with a client span under it per call to a provider or a webhook and per
query sent to the database, and a span of the server's own wherever the request waited on something
no other span measures or passed a stage its route does not name. A request reads as one timeline,
from its route down to every call and query it waited on, and the requests one sign-in is made of
can be found together.

### Traces ship off

**A span is a developer's signal, so `application.yml` ships `otel.traces.sampler: always_off`.**
A span says what one request waited on and in what order, which is what somebody changing the
server asks. An operator runs it from aggregates, which the metrics and the log records already
are. Under the shipped sampler every span the server would open is non-recording, the request's, a
call's and a query's alike, so none reaches the SDK's queue — see [the design
FAQ](design-faq.md#are-traces-shipped-on-and-what-turns-them-off).

**A developer turns traces on with `otel.traces.sampler: parentbased_always_on`**, the SDK's own
default, which [running locally](running-locally.md#watching-the-telemetry) writes beside the
collector. A deployment that wants traces writes the same key, and pays for a span per request, per
call and per query. Every rule below holds once they are on.

**With traces off, a deployment loses the spans and nothing else.** The framework's instrumenters
time a request whether its span is sampled or not, so every metric is recorded; what a histogram
loses is its exemplar, which the SDK keeps only from a sampled span. A log record still carries a
trace and a span id, which the SDK draws for a span it does not sample, so the lines one request
wrote can still be read together. The collector's condition is unaffected, since a signal that
exports nothing fails no export.

**A caller's sampled trace does not turn them on.** `always_off` follows no parent, so a
`traceparent` header anybody can send decides nothing an operator's server records.

### What a trace holds

**`/health.*` is excluded, and an exclusion a deployment writes replaces the shipped one rather than
adding to it.** `otel.exclusions` is a list of regular expressions, and a list in a deployment's
file replaces the list it overrides, so a deployment excluding a route of its own keeps `/health.*`
by writing it again.

**A trace survives the `suspend` boundaries of a request.** The tracing module carries it on
Micronaut's propagated context rather than in a thread local, and that is what puts the client span
of a webhook call under the server span of the request that made it; a flat trace is the symptom of
it breaking. A coroutine bridged to a reactive type is handed the trace by [the general code
standard](../standards/general-code-standard.md#concurrency).

### The queries a request makes

**Every query a request makes is a client span under the span of that request.** A sign-in then
reads as its route, the queries it waited on in the order it made them, and the provider or webhook
calls between them, on one timeline. See [the design
FAQ](design-faq.md#is-a-query-traced-as-a-span-or-read-from-the-databases-statistics).

**A span carries what the semantic conventions name for a database call, under their names.**
`db.system.name` is `postgresql`, or `h2database` for H2; `db.namespace` is the database's name,
and `server.address` and `server.port` its server's, which H2, running inside the server, has none
of; `db.query.text` is the statement and `db.query.summary` the operation and the tables it names,
which the span is named by. A call carrying several statements has no summary, and its span is
named by `db.system.name`. A statement bound to several rows at once carries their number as
`db.operation.batch.size`. The database's user is not exported.

**A query that did not finish says why.** One the database refused carries its SQL state as
`db.response.status_code` and `error.type`. One cancelled before it produced any result — its
request timed out, or its caller went away — ends as an error; one cancelled once it had, read as
far as its caller wanted, does not.

**A query made outside a request opens no span.** A scheduled job's sweep and the work the server
does at startup have no request around them, so each would open a trace of its own, and a job
sweeping a table every few seconds would be the most-traced thing at the collector — the reason
`/health` is excluded. What a job does is [counted](#what-an-authorization-server-counts) instead.
See [the design FAQ](design-faq.md#is-a-query-made-outside-a-request-traced).

**The migration is not traced.** It runs before the server serves anything, over a JDBC connection
of its own, and its outcome is the startup log's.

**A deployment turns database spans off alone with `otel.instrumentation.r2dbc.enabled: false`**,
the key OpenTelemetry's own R2DBC instrumentation is turned off by, and keeps the rest of the
telemetry on. The connection and transaction spans below are database spans too, and go with them.
With telemetry off, nothing stands between a repository and its driver, as nothing stands in front
of a request. The database's condition is reported alike, telemetry on or off.

### What a request waited on, and the stages it passed

**A span of the server's own names a wait no other span measures, or a stage its route cannot tell,
and nothing else.** Between a request's queries and calls are gaps where most of its time can go,
and a run of twenty queries under one route says nothing of which step made which. A span per
method would bury those under a tree of spans taking no time, each costing about what its method
does — see [the design
FAQ](design-faq.md#is-a-span-opened-per-method-or-where-a-request-waits). Work that is always short
and the same length, signing a token or evaluating a rule, is left to the gap it leaves.

**Every such span opens only under a request's span, and only while that span is recorded.** A job,
the work at startup and the mail queue's sends open none, as a query outside a request opens none;
with traces off, the work runs as it would with no tracing at all.

**The waits are the time a request spends that can be long or unbounded:**

| Span | What it covers |
| --- | --- |
| `hash password` | the queue for the threads reserved for hashing, and the scrypt; `operation` is `create` or `verify` |
| `connect` | the connection a transaction or a query waits for |
| `BEGIN`, `COMMIT`, `ROLLBACK` | a transaction's round trips that are not statements; a PostgreSQL commit waits for the disk |
| `GET` | the fetch of a provider's key set, which the JWT library makes outside the framework's HTTP client |
| `load signing_key` | a request waiting for a key the server has not read since it started, with `generate signing_key` under it when the key does not exist yet |

**`hash password` is where the queue shows.** `sympauthy.password.hash.duration` times the
computation alone, so under a burst of sign-ins the span grows past the metric, and the difference
is the wait for a thread.

**The database's round trips carry what a query's span carries**, and a failure its SQL state;
the key set's fetch carries what the HTTP semantic conventions name, its query redacted as every
URL's is. A request finding its signing key already held opens no span for it.

**The stages are steps a request goes through that its route does not name:**

| Span | What it covers |
| --- | --- |
| `validate access_token` | the check before every route of `/api/v1/client`, `/api/v1/user` and `/api/v1/admin`, carrying `scheme`, `outcome`, `error.type`, and `client_id` once found |
| `validate state` | the check every `/api/v1/flow` request and a provider's callback make of the signed state: the session it names read, and where the request came from recorded, carrying `outcome` and `error.type` |
| `advance flow` | the walk every `/api/v1/flow` request ends with |
| `resolve <step>` | under it, each step the walk reaches, carrying `step` as `stalled_step` spells it |
| `complete flow` | the completion that ends the walk, so an authorization webhook reads as what it waited on |
| `establish account` | deciding which account a provider's new identity is, carrying `provider_id` and `kind` |
| `issue access_token`, `issue refresh_token`, `issue id_token` | one per token issued, whatever the grant, the id token's holding the claim reads it needs and its wait for the access token it names in `at_hash` |

**A stage a caller's mistake refused is not an error.** A token or a state refused carries `outcome`
`refused` and the code it was refused with, and its span ends without the error status, which is
kept for a failure of the server or a dependency — as `outcome` reads on every metric.

**The tokens of one response are issued concurrently, and their spans are what say which token
each query belongs to.** Without them, three tokens' queries overlap under one route.

### The requests of one flow session

**Every request acting on an interactive flow session carries `session.id` on its own span**: the
request starting the session, each flow request, a provider's callback, the client's token request
redeeming the session's code, and each refresh of the grant the session opened. One search on the
session's id returns a sign-in from the authorization request to its tokens, in order. The id is an
identifier and not a credential: the signed state is what holds the session.

**Each of them links to the span of the request that started the session.** The session keeps that
span's trace and span id, and the grant it opens [keeps a
copy](design-faq.md#does-the-grant-keep-the-span-that-started-its-session), so that a refresh made
long after the session was collected still links. A session started while its request was not
recorded keeps none. A trace per request rather than one trace for the session is [the design
FAQ](design-faq.md#is-a-flow-session-one-trace-or-a-trace-per-request-linked-to-the-first)'s.

**The attribute and the link are set on the request's server span**, never on the stage the code
setting them runs under, so that a search lands on the request.

### What a span carries

**No query string leaves.** A query is replaced whole with `REDACTED`, both in `url.query` and in
the query half of `url.full`. This server's URLs carry credentials there — the invitation token an
authorization request binds to a flow, the code and the state a provider redirects back with — and
a list of the parameters safe to keep would go stale the next time a specification adds one, in
silence. Nothing is lost that matters: the route names the endpoint, and the path says what was
asked for. See [the design FAQ](design-faq.md#is-a-query-string-redacted-parameter-by-parameter).

**It is redacted where the request's attributes are gathered, not where spans are exported.** The
span and the request's duration are both recorded from those attributes, and a histogram's
exemplar keeps the ones its series is not keyed by: a rule applied to spans alone still exports the
query, inside the metric.

**A statement leaves with every value in it replaced by `?`.** The server binds its values, so what
it sends the database holds none; a literal written into a statement is replaced too, since a
token's hash, an email address and a claim's value are what a query compares against, and nothing
tells a value written there apart from one of them. A quoted identifier is kept, so a statement
still says what it read. See [the design
FAQ](design-faq.md#is-a-statement-exported-with-a-query-span).

**The statement is kept rather than dropped.** It is what says which query a slow span was, and
with its values replaced it says nothing the server's source does not.

**It is replaced before the span is started**, when the query is described, so the statement as
sent never reaches the SDK.

**The path stays, and the distinction is the point.** A path under `/api/v1/admin/users/{userId}`
names a person, and it is kept: an identifier names somebody the operator can already look up in
their own database, while a credential lets whoever reads it act as them. An operator running the
collector already holds the users table; they should not also hold a working authorization code.

**A header is exported only when a deployment names it.** `otel.http.server.request-headers` and
its client and response twins copy a named header onto every span, and on this server the
interesting-looking ones are `Authorization`, `Cookie` and `DPoP`. None is named by default.

**An exception carries what a log line carries.** An exception a failed request recorded on its
span carries its message and stack trace, written by this server under [the logging
standard](../standards/logging-standard.md)'s rule that no line carries a credential.

### How the spans are opened

**The tracing module's filters open the spans of the HTTP server and client, and the server's own
extractors redact their query.** There are two, one for the server and one for the client, ordered
after the framework's own, and they overwrite rather than remove because the builder they
are handed cannot remove an attribute once it is set.

**A query is traced by an instrumenter of the server's own, over r2dbc-proxy.**
`DatabaseCallTracingConnectionFactoryFactory` replaces the framework's connection factory, under the
flag and `otel.instrumentation.r2dbc.enabled`, with the driver's factory behind a proxy that calls
back before and after each query. The span is opened through OpenTelemetry's instrumentation API,
and the statement replaced by OpenTelemetry's own SQL analyzer. Neither Micronaut's R2DBC tracing
module nor OpenTelemetry's R2DBC library is used — see [the design
FAQ](design-faq.md#are-database-spans-opentelemetrys-r2dbc-instrumentation-or-the-servers-own). The
migration's data source is built from the driver's factory, which `driverConnectionFactory` reads
through every factory wrapped in front of it.

**A query reads its trace from the propagated context the reactive chain carries**, which is its
request's, and from the thread it is sent from only where the chain carries none. On PostgreSQL that
thread may be one of the driver's event loops, which holds no trace at all.

**A connection being opened and a transaction beginning or ending are traced by the same
listener**, from the proxy's callbacks around the factory's and the connection's methods, under the
same instrumenter and the same attributes as a query.

**Every other span of the server's own is opened through `CustomSpanTracer`**, in
`platform/telemetry/` beside the instruments, one method per span so that its
name and its attributes are written once. It opens a span as a child of the request's, carried on
the propagated context the coroutine holds, so that what the stage queries and calls is under it; it
marks a flow session on the request's local root span. The key set's fetch is opened by
`LibraryHttpCallTracer`, on the thread the library fetches on, with the HTTP semantic conventions'
own extractors. Neither is the framework's span annotations, which reach no private method and no
call a library makes on its own thread.

## When the collector does not answer

**The collector is a condition**, reported the way
[logging](logging.md#when-the-server-is-not-fully-operational) reports any dependency: the first
failed export writes the ERROR, every failure after it is counted, and an export that succeeds
followed by the quiet period recovers it in one line. `/health` lists it as `collector`. One
condition stands for every signal, since a deployment names one collector for them all.

**It recovers only once every signal whose last export failed has exported again**, [the record of
security events](audit.md#each-event-leaves-in-an-export-of-its-own) counted as a signal of its
own. A deployment may still send a signal to an endpoint of its own, and the metrics leave every ten
seconds while a span leaves only once a request is served: their successes alone would recover the
condition in every lull in traffic while every span export still failed.

**Every failed export counts, whatever the collector answered.** The request is composed by this
server alone, so a refusal says the collector, or what this server was configured to reach it with,
is wrong — the reason a `4xx` answering the authorization webhook counts too.

**The recovery line says what the outage lost.** It counts the spans and log records in every export
that failed. A metric loses nothing worth counting, since each is exported as its running total and
the next export that succeeds carries what a failed one did not, and neither does a security event,
whose failed export is retried.

**What the SDK's own queues drop is not counted on the console.** The SDK calls nothing back when a
queue is full; the drop is in its own metrics, visible at the collector and nowhere on the console.

**The SDK's own report of a failed export is silenced.** It writes one per failure, to stderr, on
its own schedule, which is a second and unbounded account of an outage the condition states once.

**Nothing the collector does can slow a request.** A span and a log record go to the SDK's bounded
queues, which drop rather than wait, and a metric aggregates in memory until it is read. The
exporting threads compete for the CPU as equals, [as the console's writer
does](logging.md#what-this-document-does-not-settle), bounded by the sampling ratio and the export
interval.

**The ERROR about the collector cannot feed itself.** It is exported like any record and lost with
the rest while the collector is down, and the failure to export it writes nothing, because only a
change of state does.

## What implements it

**Micronaut's tracing module builds the SDK.** Its factory reads every `otel` key and hands the
result to the SDK's own autoconfiguration. Every bean of it is conditioned on
`micronaut.otel.enabled` not being `false`, and so is every bean the server adds.

**What the server adds to the framework's integration is in `platform/telemetry/`, beside the
instruments.** A customizer
wraps every exporter the SDK builds so that each export is reported to the collector's condition,
and hands the log exporter to `AuditRecordExporter`, which copies it for [the record of security
events](audit.md); a second adds the instance's id to the resource the SDK builds, which that
record is exported under too; the signals' own additions are
under each of them above. They report on the server rather than serve anything, which puts them
where [no audience sees them](architecture.md#a-mechanism-no-audience-sees).

**The exporter sends over the JDK's HTTP client.** The default sender is OkHttp, a second HTTP stack
and a second Kotlin runtime in a distroless image for one POST the JDK already makes. It speaks
`http/protobuf` alone: no sender for `grpc` ships with the server.

## What this document does not settle

### Every signal

**A key under `otel` written wrong.** It is ignored in silence, where a key under a prefix the
server declares takes readiness down — [the `config` layer
standard](../standards/config-layer-code-standard.md) says why the framework's keys cannot be held
to that.

**A scenario checking the operational signals at a collector.** The integration suite runs a server
against a collector of its own, which checks [the record of security events](audit.md) and the
collector's condition alone. The unit tests prove the redaction, a query's span and the reports to
the condition, piece by piece; the trace across a webhook call, and nothing at all leaving with the
flag off, no test checks.

### Logs

**The appender after a refresh.** A context refresh reloads `logback.xml` and attaches an appender
that is neither handed the SDK nor detached, so until a restart its records stop reaching the
collector, or are held until its queue fills. Nothing in the server refreshes its context.

### Metrics

**The database's connection pool.** The server opens none, so `db.client.connection.*` waits for
one.

**The metrics left for later.** Consents and grants opened, signing times,
refused claim writes, invitations, and the introspection and revocation endpoints.

**A metric of query duration.** No hook could time a query without wrapping the connection factory,
and it is now wrapped to trace each one. Whether a histogram over every query earns its series is a
decision of its own, and until it is taken the database stays only a condition.

**A scrape endpoint.** A metrics endpoint would be a new surface, with an audience and a gate of its
own; this server pushes, so there is nothing new to gate.

**A GraalVM release filling different readings.** The exported set is the one the probe found on
GraalVM 25 with the Serial collector, and nothing notices a reading that falls silent after an
upgrade.

### Traces

**Whether a trace context a client sends is trusted once traces are on.** The sampler a developer
turns traces on with makes the request's span the child of the caller's whenever a `traceparent`
header names one. On a server whose callers include the public, that is a choice for a deployment
turning traces on to make rather than a default to inherit, and the server ships no answer to it.

---

← [How the system works](index.md)
