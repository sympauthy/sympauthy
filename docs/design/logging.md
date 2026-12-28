# Logging

What the server says about itself while it runs: the lines it writes to the console, and what it
publishes on `/health` about the dependencies it cannot work without. Both rest on one rule, that a
log line below ERROR costs the code writing it almost nothing and never makes it wait, and on one
meaning, that an ERROR says the server needs an operator: it is not fully operational, said once, or
it met a bug, said every time.

The rules a call site is held to — which level a line takes, how its message is built, what it may
never carry — are [the logging standard](../standards/logging-standard.md). The configuration's own
verdict, the one thing that takes readiness down, is [the `config` layer
standard](../standards/config-layer-code-standard.md)'s.

## What an operator reads

**An ERROR line means the server is not fully operational, or met a failure nothing in it
anticipated.** A dependency stopped answering, a queue is dropping what it was handed, the
configuration leaves the server unready, or a request failed in a way no code names. Nothing else is
an ERROR: a request refused is not, and neither is a person typing a wrong password a thousand
times.

**A failure no code names is a bug, and its ERROR asks for an issue.** A `5xx` the server chose a
code for was anticipated, and is a WARN. One it chose none for is most likely a bug in SympAuthy,
and the line says so and links the tracker. It is written every time it is met, on the request's
thread, even where a caller can provoke it at will, which departs from [the logging
standard](../standards/logging-standard.md#levels). A bug that repeats is accepted as a line that
repeats: the line is what gets the bug reported, and fixed — see [the design
FAQ](design-faq.md#is-a-failure-no-code-names-a-warn-or-an-error-written-every-time).

**An outage costs two lines, however long it lasts.** The ERROR is written when a dependency first
fails, and one line at INFO when it has recovered, saying for how long it was degraded and how many
failures it absorbed. Every failure in between is counted and writes nothing, so an outage under
load says what an outage on an idle server says.

**`/health` says what is degraded now.** Each dependency is an indicator of its own, saying what
its outage does to serving and, once degraded, since when, and the response stays `200`. The console
is where the server announces a change; this is where somebody arriving later reads the state.

**Below ERROR, a level says how far an operator has to be looking.**

| Level | What it carries |
| --- | --- |
| WARN | one operation failed for a reason the server names, and an operator would act on it |
| INFO | the server's lifecycle: startup, a recovery |
| DEBUG | the decisions an operator turns on to investigate |

**What a caller caused is not logged.** A wrong password, a refused grant, a stale `state`: the
response says it, and a line for each would let anybody fill the log on demand. A decision any
caller can provoke is written at most at [the level the logging standard
sets](../standards/logging-standard.md#levels) for one.

## When the server is not fully operational

**A dependency the server cannot fully work without is a condition, operational or degraded.** It is
anything reached outside this process on a request's behalf — the database, the mail sender, a
provider, a [receiver](receivers.md) — the console's own queue, whose dropping a line is the
server failing to say what it was asked to, and the collector its telemetry is exported to, whose
refusing an export is the same failure on the other channel. So is the host of an image a
deployment configured, though no request waits on it, because a sign-in page showing the wrong brand
is the server not fully working. So are the certificate files the server reads again while it runs,
though nothing is sent anywhere: a renewal it cannot read is one it will not serve. The declaration
of the conditions is the authority on which exist;
what the collector's condition counts is
[telemetry](telemetry.md#when-the-collector-does-not-answer)'s.

**The first failure degrades a condition, and writes the ERROR.** A failure while it is degraded
only counts. That is what keeps the cost of an outage flat: written per failure, a provider down
under a thousand requests a second would be a thousand synchronous writes a second, at the moment
the server can least afford them — see [the design
FAQ](design-faq.md#is-an-error-written-per-failure-or-per-change-of-state).

**A condition recovers on a success followed by a quiet period without a failure.** A dependency
failing one call in two would otherwise flip on every call, and bring back by another route the line
per failure the first rule removed. The quiet period bounds the ERROR lines a condition writes to
one per period.

**Only a failure that says the dependency is unwell counts.** A connection refused, a timeout, a
`5xx`, a database connection that cannot be obtained or is lost. A `4xx` caused by what was sent — a
provider refusing a code somebody replayed — says nothing about the provider, and counting it would
let anybody degrade the server with bad input. It is an answer all the same, and starts a degraded
condition's quiet period as a success does. A `408` and a `429` are the exception where waiting is
what they ask for: an image host's, which
[branding](branding.md#an-image-host-being-down-does-not-take-sign-ins-down) argues, and a
receiver's logout endpoint's, which [the grants](grants.md#how-a-client-is-told-a-grant-was-revoked)
argue.

**A `4xx` or a `3xx` answering a receiver's callback counts.** The request is composed by this
server alone, from what it has already validated, so a refusal says the receiver or what it shares
with this server is wrong, and a redirect that the endpoint the deployment declared is not the one
answering; not counting either would let a receiver answering every call with a `401` deny every
authorization, or lose every logout, in silence. A receiver refusing one person's claims degrades
its condition for everybody, at most once per quiet period.

**A provider that cannot be reached at startup starts degraded**, and recovers like any other
condition once it answers. A failed resolution at startup is otherwise a line nothing ever follows
up.

**The configuration is not a condition, and neither is an answer this server cannot use.** The
configuration is read once and never recovers while the server runs, and an invalid one already
takes readiness down — a stronger answer than degraded, and the right one, because a restart with a
corrected file is what fixes it. A request meeting it is answered `config.invalid` and writes
nothing, since the verdict at startup already said it once. A provider or an image host that
answered with something unusable is the same case: [one ERROR, and a restart](#what-implements-it).

**The certificate files are the exception to both.** Their paths are configuration, read once; the
files they name are read again on a period, and what a reload reads, usable or not, is the state of
a dependency a later reload can find fixed, as cert-manager fixes it at its next write. A restart
would only read the same files again, so a reload that fails is a failure of `certificate`, and
the certificate read before it stays served — [SSL](ssl.md#a-reload-that-fails-keeps-the-certificate-served)
says what a reload checks.

### What `/health` publishes

**Each dependency is an indicator of its own, named as its condition**: `database`, `mail`,
`console`, `collector`, `providers`, `receivers`, `brand-images` and `certificate`. `database` and
`console` always appear, and every other once the configuration declares a dependency of its kind —
a mail server, an exported telemetry, a provider, a receiver, an image fetched from a host, a
certificate served from the files it names.
Each reports `UP` until its dependency fails, whether or not it has been called.

**Each indicator publishes what its dependency's outage does to serving**, under `impact`, fixed by
the server rather than by the deployment:

| Indicator | `impact` | What its outage does |
| --- | --- | --- |
| `collector`, `console`, `certificate` | `none` | nothing: requests are served as before |
| `providers`, `receivers`, `mail`, `brand-images` | `feature` | the feature that uses it fails |
| `database` | `requests` | requests are cut |

**Beside `impact`, an indicator says what is degraded.** One holding a single dependency carries
`degraded-since`; `providers`, `receivers` and `brand-images` list each degraded one by its id, or
by the name the image is configured under, with its own. A provider and a receiver may share an id,
which is one reason each kind is an indicator of its own. Neither may be named `impact`, which the
configuration refuses: listed beside the indicator's own `impact`, it would be hidden by it.

**An indicator reports one of three statuses, and every one of them answers `200`.**

| Status | When |
| --- | --- |
| `UP` | its dependency is operational |
| `DEGRADED` | its dependency is degraded, or its breaker is open, and requests are still served |
| `UNAVAILABLE` | the database's breaker is open or making its test call, and requests needing it are cut |

`UNAVAILABLE` ranks above `DEGRADED` and below `DOWN`, so `/health` reports it whenever the database
cuts requests and `DOWN` whenever the configuration is invalid. Only `database` reports it.

**A degraded dependency takes neither `/health` nor readiness down, and neither does the database
cutting requests.** A provider that is down is down for every instance at once, and so is the
database, so taking readiness down would pull every instance out of the load balancer: one broken
sign-in method would become an outage, and discovery and the key set, which need no database, would
stop answering with the rest. Restarting fixes nothing somebody else is running, so liveness does
not report a condition at all. The configuration is the one thing that takes readiness down — see
[the design FAQ](design-faq.md#does-a-degraded-dependency-take-readiness-down).

**A deployment that wants its load balancer to stop sending traffic while the database cuts
requests writes Micronaut's own `endpoints.health.status.http-mapping.unavailable: 503`.** The
server ships no key of its own for it, and does not ship the mapping, because with it every instance
is taken out at once. An instance taken out still makes its test call through its own work, such as
the delivery queue's poll, and is put back once the test call succeeds.

**Readiness reports what `/health` reports, because the framework builds readiness from every
indicator not marked for liveness.** Keeping them out would mean replacing the framework's health
endpoint, and a probe that reads the status code, as a load balancer's does, already reads a
degraded readiness as ready.

**A condition is published by name and state, never with its failure.** The details of `/health` are
visible anonymously, and an exception message carries hostnames, internal addresses and response
bodies. The names are a provider's id, a receiver's id, the name an image is configured under and
fixed names such as `database`, and the failure is in the ERROR line, for whoever reads the console.
All but a receiver's say nothing the sign-in pages do not, and a receiver's is published so that one
server is reported once, [whatever clients it serves](receivers.md#a-receiver-is-one-dependency).

**Each instance publishes what it observed itself.** Two instances may disagree for the length of a
quiet period, each answering for the calls it made.

## When a dependency keeps failing

**A dependency a request waits on has a circuit breaker, and every call to it goes through it**,
whoever makes it — [the general code standard](../standards/general-code-standard.md#calls-outside-the-process)
holds which dependencies those are. The database has one whatever its dialect, H2 in the server's
own process included; each provider and each receiver has its own, so one provider down cuts the
sign-ins through it alone, and one receiver down opens one breaker for every client referencing it.
A dependency no request waits on keeps its condition and nothing more.

**A breaker is its condition's next state, not a second one.** A dependency with one goes through
one sequence, read by everything that reads its condition — the ERROR line, the recovery line,
`/health` and `sympauthy.condition.degraded`:

1. **Operational.** Every call is made.
2. **Degraded**, on the first failure, which writes the ERROR. Every call is still made.
3. **Open**, once `failure-threshold` failures have come in a row. No call is made; what would have
   made one fails at once.
4. **One test call**, made by the first call after `open-duration` has passed, whoever makes it — a
   request, or the instance's own work. Every other call is refused while it is in flight. A failure
   opens the breaker again for another `open-duration`, a success returns it to degraded, and a test
   call that ends with neither, because what made it was cancelled, hands the test to the next call.
   So does one still in flight after `open-duration`, which no longer moves the breaker when it ends:
   a call holding its connection long, or never releasing it, cannot keep every other call refused.
5. **Operational again**, on a success followed by the quiet period, as any condition recovers.

**A breaker and a degraded condition are not one threshold.** A dependency failing one call in two
never fails `failure-threshold` times in a row, so its breaker never opens; it is still degraded
from its first failure, written once and listed on `/health`.

**What fails a call is what fails its condition**, as [the rules above](#when-the-server-is-not-fully-operational)
say, so nobody opens a breaker with bad input any more than they degrade a condition with it. A
refusal is an answer: it ends a run of failures as a success does, and a refused test call returns
the breaker to degraded.

**A call made before the breaker opened, and ending after, does not move it.** Its failure neither
restarts `open-duration` nor counts toward a new run, and its success does not close the breaker;
its failure is still counted among those the condition absorbed.

**A call the breaker refused is no failure.** It fails as that call fails when the dependency
fails, without waiting: a sign-in through a provider fails at the callback as one does when the
provider cannot be reached, an authorization follows the client's `on-failure` policy at once, a
job's run fails and the next tries again, a poll or a lease renewal is tried at its next turn, a
discovery fetch at the next quiet period. The recovery line does not count it.

**A database call runs from obtaining its connection to releasing it**, and succeeds only if it
ends without a failure; obtaining the connection is no success of its own. A database that accepts
connections and drops every query would otherwise never open its breaker. A connection lost, or a
query timed out, after the connection was obtained is one failure of that call, and counts toward
the run while the database is degraded.

**Each instance keeps its own breakers**, as it keeps its own conditions: two instances may disagree
for as long as one has seen failures the other has not.

**`advanced.circuit-breakers.<id>.failure-threshold` and `.open-duration` are the operator's**, for
each of `database`, `providers` and `receivers`, the values under `providers` holding for every
provider's breaker and those under `receivers` for every receiver's. A breaker
can bring a server down — the database's cuts every request that needs it — so how many failures
that takes, and for how long, is the operator's to fit to the dependencies they run. While a key
under `advanced` is refused, the breakers keep running on the values the `default` environment
ships, so a wrong key does not leave the database without a breaker.

## A request that needs the database while it is not called

**A request is cut where it first reaches the database, and is answered at once.** Nothing decides
at the door which requests are cut, so no list of routes can fall out of step with what each route
does; what a request did before that call it has done. A write a request goes on without when the
database fails — where a flow request came from, where a credential was proven, the fold after a
completion — is skipped as it is then, and the request goes on.

**It is answered `503` `temporarily_unavailable`, with a `Retry-After`** giving, in whole seconds
rounded up, the time left before the breaker lets its test call through, and `1` while the test call
is in flight. It is the code [RFC 6749 §4.1.2.1](https://www.rfc-editor.org/rfc/rfc6749#section-4.1.2.1)
gives a server "currently unable to handle the request", spelled as the protocol spells it on every
surface, and it carries a description of its own saying to try again shortly. `Retry-After` is
exposed beside `WWW-Authenticate` to every origin a surface answers.

**At the authorization endpoint, it is sent back to the client** once the client and its
`redirect_uri` are validated, which needs no database: a redirect carrying
`error=temporarily_unavailable` and the request's `state`, since a `503` would reach the person
rather than the client. One whose client or `redirect_uri` is not validated is answered the `503`.
Either way the request becomes no session, which [the OAuth2
authorization](oauth2-authorization.md#what-a-request-becomes) says.

**A flow request that is cut never fails its session.** The session stays where what the request
committed before the refused call left it, and a step sent again once `Retry-After` has passed is
answered as a step sent to a session in that state is.

**What needs no database keeps answering**: discovery, `/branding` and `/health` from what the
instance holds in memory, and the key set once the instance has read both its keys. A resource
server holding a key set it already fetched keeps validating tokens.

## What a log call costs the caller

### Where the caller is running

**Every thread a request runs on is one the server cannot afford to block.** A `suspend` handler
starts on the Netty event loop and, from its first suspension on, resumes on the coroutine pool
Micronaut gives a route that names no executor — as many threads as there are cores. A repository
call runs partly on the database driver's I/O threads under PostgreSQL, and entirely on the caller's
thread under H2, whose driver runs a statement where it is subscribed. A line written to stdout on
any of them stalls everything sharing it whenever stdout is slow, which in a container is whenever
the log driver is.

### The queue

**A log call decides and captures, and writes nowhere.** The caller checks the level and captures
what only it can see — the arguments, the time, its thread — and hands the line to a bounded queue.
One writer thread takes it from there: the layout, the encoding and the write to stdout are its.

**A full queue drops a line rather than make its caller wait.** INFO and below go first, once the
queue is four fifths full, so that a burst of them leaves room for a WARN; a WARN is dropped only
when the queue is full. Nothing below ERROR is worth a request waiting for — see [the design
FAQ](design-faq.md#does-a-full-log-queue-make-its-caller-wait).

**The writer competes for the CPU as an equal of the threads serving requests.** It is not
deprioritized, so under contention it takes a share of a core like any other runnable thread; what
bounds that share is how much it is handed, which is the level a deployment logs at. A writer that
falls behind costs lines, never requests: the queue fills and drops.

**A dropped line is counted, and the first drop degrades the console's condition.** A queue that
drops is the backpressure an operator has to hear about, and it says so the way any condition does.

**On shutdown, the queue is drained for up to a second and the rest is abandoned.** A rolling
redeploy is not held for lines that are, by their level, not critical; the ones that are were never
queued.

### The ERROR path

**An ERROR is written synchronously, straight to the console, on the caller's thread.** It is the
one line that must not be lost, and it is written exactly when it would be: when the server is
degraded, the queue may be full, and a crash may follow — see [the design
FAQ](design-faq.md#is-an-error-written-through-the-log-queue). It is the one path that can wait on
stdout, which is why it is taken only by a condition changing state, and by a bug the server would
rather wait on than leave unreported.

**An ERROR may overtake a line queued before it.** Every line carries its timestamp, which is what
orders them; holding an ERROR until the queue drained would undo the reason it does not queue.

## What implements it

**`logback.xml` is where the two paths are wired**: the queue every level below ERROR goes through,
in front of the console, and the console written to directly for ERROR. The OpenTelemetry appender
sits beside both, on the caller's thread, for [the reason telemetry
gives](telemetry.md#how-a-record-reaches-the-sdk). The queue's size, its drop
thresholds and its drain on shutdown are fixed there rather than in the server's configuration — a
deployment supplying its own logback file in place of the shipped one keeps whichever of these
guarantees it reproduces.

**The appender in front of the queue is the server's own**, a subclass of logback's that counts what
it drops. Logback builds it from that file, outside the application context, so it cannot be handed
the conditions it reports to; the count it keeps is the one static bridge in the design, and a job
running every second hands it to the console's condition. That job is also what ends a quiet period,
so a condition recovers up to a second after its quiet period has run out.

**The conditions and their breakers live in `platform/health/`.** `business` reports the
dependencies its managers call, `data` puts `DatabaseCallMonitor` in front of the connection factory
every repository obtains its connections from, and the console's appender reports itself, so they
belong to none of them, and [no audience sees them](architecture.md#a-mechanism-no-audience-sees).
`ConditionMonitor` holds each condition's state, its breaker's included, and lets a call through or
refuses it. The health indicators beside them
read them, the way one reads the configuration's verdict, each learning which dependencies the
configuration declares from the subjects that implement `ConditionDeclarer`, and Micronaut's
own R2DBC indicator is turned off: it answers `503` when the database cannot be reached, and
publishes the exception. A call the managers make outside the process reaches its condition through
`RemoteCallMonitor`, which lets it through the breaker and times it as
[telemetry](telemetry.md#what-an-authorization-server-counts) says. A database call reaches its
condition through `DatabaseCallMonitor`, which admits the call as a connection is obtained and
follows the connection behind r2dbc-proxy until it is released, reporting the first failure the
database's condition recognises on it. Where telemetry already put the factory behind a proxy, the
monitor listens on that one rather than adding a second.

**A failure caught on its way to a WARN, or to the ERROR of a bug, is handed to the monitor
first.** It recognises the database failing in whatever surfaced it — a `500`, a security context
that could not be recorded — reports it to the database's condition unless that is already
degraded, and the line is not written. Nor is it for a failure a condition was already reported
with, or one that failure caused: a provider's or a webhook's reaches the request after
`RemoteCallMonitor` reported it. Every `5xx` a request is answered with is caught in
`LocalizedExceptionHandler`, which every failure but an `OAuth2Exception` reaches. A
condition already degraded is not reported to again, since whatever degraded it may have counted
that very failure on its way up. A failure a call already reported, a connection lost mid-query
included, is recognised as reported and counted once; a call a breaker refused is recognised as no
failure at all.

**A provider whose discovery could not be fetched is tried again every quiet period** until it
resolves. Its condition counts every attempt that fails, and the provider is served from the attempt
that does not. A provider that answers with something it cannot be resolved from is a configuration
error rather than an outage: it answered, so its condition recovers, and it writes one ERROR and
stays disabled until a restart.

**An image whose host does not answer follows the same rules**: tried every quiet period until it
resolves, and where its host answers with something other than an image, the condition recovers and
the image stays unresolved until a restart, with one ERROR.
[Branding](branding.md#an-image-host-being-down-does-not-take-sign-ins-down) says what is answered
until then.

**A message is built only when its level is enabled**, because the server's own `Logger`, in
`platform/log/`, takes a message as a lambda and nothing else. It wraps SLF4J's rather than
extending it, so the overloads taking a built string are not there to be called.

## What this document does not settle

**A record of security events.** It is not a log line, and nothing here is its delivery: a queue
that drops under pressure is the wrong home for a record somebody will be held to, and [the audit
record](audit.md) goes through [delivery](delivery.md) instead.

**The security context.** Its writes stay on the request path, in the order a later step of the
same flow reads them; [the security context](security-context.md) is their design, and nothing here
moves them.

**The console's format.** Lines are written for a person to read. A structured format for a
deployment shipping them to a log store is not offered.

**A stdout that stops being read.** The queue fills and says so, but an ERROR written while stdout
is blocked waits with it, and nothing here detects that.

**The numbers.** The queue's size, the drop threshold, the drain and the quiet period are fixed, and
none was measured against a benchmark; nor were the breakers' shipped values.

**What the flow pages show a person answered `temporarily_unavailable`.** The pages are their own
application, and rendering it is theirs.

**Reading the keys at startup.** An instance started while the database is down answers its key set
`503` until it has read both keys.

**Deprioritizing the writer.** Yielding the CPU to requests under contention is not done. Java's own
thread priority cannot do it: the native image discards it, and the JVM ignores it on Linux by
default. What would is the thread lowering its own `nice` through a native call, on Linux only, and
the cost of a binding per runtime was not taken.

---

← [How the system works](index.md)
