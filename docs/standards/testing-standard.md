---
description: What each kind of subject is tested with, where the test lives, what a test is
  expected to prove, and how little of that a comment has left to say.
paths:
  - "server/src/test/**"
  - "integration-tests/src/**"
---

# Testing standard

What each kind of subject is tested with, where the test lives, how it is named, what a test is
expected to prove, and how little of that a comment has left to say. The components being tested are
[the code standards](general-code-standard.md).

| Subject | Tested with | Where |
| --- | --- | --- |
| a mapper, a parser, a validator | JUnit, no doubles | `server/src/test` |
| a manager | JUnit and MockK doubles | `server/src/test` |
| a flow step or type handler | JUnit and MockK doubles | `server/src/test` |
| a repository, a migration | a real database per dialect, started by the test | `server/src/test` |
| a manager against a real transaction, lock or race | a context, started without the server | `server/src/test` |
| a rule holding two files to each other | JUnit, reading both | `server/src/test` |
| a controller, a filter | JUnit and MockK doubles | `server/src/test` |
| a whole flow, a protocol rule, an outage | the server in a container | `integration-tests` |

## Unit tests

**A test class is named for its subject and lives in the mirrored package.**

**A test class proving one class against a real transaction, lock or race is named
`<Class><Concern>Test`, beside that class's MockK test.** `QueueManagerTransactionTest` holds what a
commit proves, and `QueueManagerTest` holds the rest.

**A test is named `` `method - case` ``** — the method verbatim, then ` - `, then the case:

```kotlin
@Test
fun `findByIdOrNull - Return null when id is null`() { … }
```

**The method is spelled as the subject spells it today.** A change renaming the method renames its
tests.

**A case is written in the imperative.** `Refuse a code past its lifetime`, never `Refuses…` or
`Should refuse…`.

**A test with no method to name is named for the invariant it holds** — `` `Every code named in the
sources has a message in the bundle` ``. The subject of a rule holding two files to each other is
the pair, not a call, so there is nothing to put before the dash.

**A suspending subject is tested inside a coroutine test scope**, with suspending stubs and
verifications.

**Strict stubs are on for the module**, in the JUnit platform configuration, and a class using
doubles runs under the MockK extension.

**The extension clears the mocks between tests.** Leave the teardown to it so the unnecessary-stub
check still has something to report.

**A test verifies only what its assertions cannot prove.** Where a stub's return value or thrown
exception is what an assertion turns on, reaching the assertion is proof the call happened.

**A verification that a call did not happen is kept.** It is often the point of the test — that a
refused caller never reached the write, that a failure short-circuited before the side effect.

**A unit test whose point is the name a specification gives a field is not written.** Write the name
once, in the constant the code publishes it from, and assert what the code does with the value.

**Test the order as much as the result.** Prove that validation ran before the write, that a corrupt
row failed before anything acted on it, that a session was left untouched when the step was not
settled.

**A read answering what an operation would do is tested against the operation.** Run both over the
same states, the read first, and assert that it wrote nothing and answered what the operation then
did.

**A bundle message is not rendered in a test.** Assert the code and the values at the throw site; a
bundle is content, edited for editorial reasons, so a test reading one fails on a rewrite that broke
nothing.

**A bundle's keys are its contract rather than its content, and they are checked.**
[The exception standard](exception-code-standard.md#a-code-names-two-messages) holds the error
bundle's set of keys equal to the codes the sources name. Rewording a message leaves that set
untouched, which is what makes this rule and the one above compatible.

**A repository test proves what is not in the Kotlin** — that an array column binds as an array,
that a derived update method updates the row it was meant to. Prove its queries and its entity's
mapping; an index and a constraint are the database keeping its own promise.

**A derived query is the framework's, and is tested only where something about it is not.** That is
an array, binary or json binding, an empty `IN` list, an update naming some of the columns, or a
refusal a manager reads.

**A constraint is tested only where a manager reads its refusal, and the test names that manager.**

**A test spanning several tables calls the component that spans them.** Its statements rewritten in
the test prove a copy, and the copy drifts from the component.

**A helper a second repository test needs moves into `RepositoryFixture`.**

**A repository test runs against every dialect**, as a parameterized test over `Database`. The
spellings that differ are the ones a repository touches, so a query is proved against the dialects
it ran on and no others.

**A repository test deletes the rows it created, and never calls `deleteAll()`.** Each dialect's
database is shared by every class in the run, so a wiped table breaks whichever class the runner
schedules next.

**A repository test seeds inside the test**, through `withFixture`, because `@BeforeEach` cannot see
which database the parameter named. Register a deletion as the row is created and the fixture
unwinds them in order.

**A test that wants a datasource without naming a dialect asks for the `h2` environment.** The
`test` environment carries no `r2dbc.datasources.default`, because PostgreSQL's url holds a mapped
port and arrives programmatically; a context started without either has no repository bean at all.

**No context a test starts schedules anything.** A job scheduled at startup sweeps against the live
clock inside whichever test started the context, so `UnscheduledJobsConfigurer` leaves every
`…Cron` out of every context a test JVM builds and `application-test.yml` turns off the framework's
own. A sweep is proved by calling the manager that does the work.

**No test in `server/src/test` starts the server.** A context closed while the suite runs leaves
background work behind that throws into whichever coroutine test the runner schedules next, so a
full run fails an unrelated `runTest`. A test whose subject is the bean graph keeps its context and
sets `startApplication = false`.

**A context is started only when the bean graph, a transaction or a lock is the subject.** A bean
the test merely needs from it is a double.

**A key a test queries by names the test class**, so no other class's rows fall inside the query
under test.

## Integration tests

They live in their own module, run only when asked for, and boot the server as a container to drive
it over real HTTP. Running them is [running locally](../design/running-locally.md).

**An integration test covers what a unit test cannot: a feature that spans several controllers and
needs the whole instance live.** Driving the authorization flow is the case that keeps arising — a
client's authorize request, the steps a person walks, the callback, the token exchange — and no
double reproduces it, because what is being proved is the sequence itself.

**Booting the instance is the criterion, and it is the whole criterion.** A rejection one controller
decides, a filter resolved before anything is read, a status chosen from one manager's answer: each
is the controller's own behaviour, and a scenario asserting it in a container proves the same thing
more slowly and more flakily than the table above does.

**The criterion is applied to the last assertion, not to the setup.** A scenario walking a flow to
reach a refusal one class decides is that class's test, however many requests it took to get there.

**Each assertion is judged on its own.** A state the sequence passes through may be asserted, so the
scenario fails where it broke; a refusal, a filter or a mapping off the sequence's path is asserted
on the class deciding it.

**A scenario is written beside the unit test of the class it reaches, never in its place.**

**A security rule earns one only when the whole instance is what makes it true.** A signature, a
replay refused across two requests and a flow that must not resume after cancellation are properties
of the assembled server and of nothing smaller. A rule one class enforces is tested on that class.

**A `@Secured` annotation is not one of them, and no scenario is written to prove one.** What such a
scenario shows is that the framework enforces the annotation, which is the framework's behaviour and
identical on every endpoint here; what it cannot show is that the annotation names the right rule,
since a caller refused for holding the wrong scope is refused either way. That the gate matches the
surface is a property of the whole set of controllers, and it is checked by reading them — the row
this table gives to a rule holding two files to each other.

**A guard many controllers share is held by a test reading them all.** A scenario through one route
proves the guard works, not that every route takes it — the argument above, for a guard that is not
an annotation.

**Nothing an `application-*.yml` ships is tested by a scenario** — a
[configuration default](config-layer-code-standard.md#where-a-default-lives), a claim, a
scope-granting rule, a client. One would prove what the file holds rather than what the server does
with a value, and fail on an edit to the file that broke nothing; what the server does with it is
its parser's and its validator's, and tested there.

**A property only the native image holds earns one assertion, not a scenario of its own.** Assert
what reflection or resource inclusion decides in the scenario nearest it, and leave the rest of the
behaviour to the unit tests.

**Every scenario runs against every database**, as a parameterized test over them.

**A scenario stopping the database runs on each database outside the server's process.** H2 runs
inside it, where nothing can stop it under a running server, so the scenario names the dialects it
can stop.

**A run starts one PostgreSQL container, and each scenario creates its own database on it.** A
scenario stopping the database starts its own container.

**An integration test class is named `<Claim><Category>IT`**, the category being `Compliance`,
`Security`, `Feature` or `Condition`. The claim covers every claim its methods assert, not the
first.

**A scenario method is its display name in camelCase, without the database.**

**A parameterized display name is written without an apostrophe.** Say *another client* rather than
*the other client's*: the name is a `MessageFormat` pattern, so a `'` opens a quoted literal and
swallows the `{0}` naming the database. Every case then prints the same name, and a failing run does
not say which dialect it failed on.

**One class per requirement, feature or risk, with the happy path and the rejections together.**
Add a new class for a genuinely distinct requirement, feature or risk, and a new method for one more
rejection of an endpoint already covered.

**A second way of triggering a behaviour is a method or a parameter on the class already covering
it.** Search every category for that class before adding one.

**A class says what it is protecting, and cites it under `Source:`.** Name the RFC section or the
issue in its own documentation.

**A scenario sits in one category**, sorted by what requires the behaviour it asserts, or for
`condition` by what it does to the server.

| Category     | A scenario sits there when                              |
|--------------|---------------------------------------------------------|
| `compliance` | a section of a specification requires the behaviour     |
| `security`   | a rule this server sets itself requires it              |
| `feature`    | nothing requires it beyond this server offering it      |
| `condition`  | it makes a dependency of the server fail                |

**A scenario making a dependency fail is `condition`, whatever requires what it asserts.** Stopping
a database or a host under a running server is what no unit test can do, and what such a scenario
proves is one sequence: the dependency's condition degrading, its breaker opening where it has one,
what `/health` reports along the way, and the recovery. A reader asking how the server lives through
an outage reads for them in one package.

**A behaviour a specification requires is `compliance`, whatever failing it would cost.** A code
redeemed twice and the tokens of a revoked grant are each a requirement before they are a risk, and
a reader asking what this server conforms to reads for them.

**A requirement one class enforces is tested on that class, and no scenario is written for it.** Its
test cites the section the way a scenario would.

**The specification has to require the thing tested, not an analogous one.** A replayed flow state
cites RFC 6749 §10.5 by analogy, and what it replays is this server's signed state, which no
specification defines, so it is `security`.

**A class is sorted by the claim its documentation opens with.** A claim that is half a
specification's and half this server's is two classes.

**A class lives in the package its category names, and carries that name as its one JUnit tag.** Its
documentation opens with *Compliance scenario —*, *Security scenario —*, *Feature scenario —* or
*Condition scenario —*.

**A `compliance` scenario's source names the section requiring what it asserts.** That section is
why the scenario is in the category; a scenario of another category may cite an issue instead.

**Drive the server through the generated client.** A call through it proves the published document
describes the request as the endpoint reads it, which a request built by hand never does. Keep raw
HTTP for what the typed client cannot express — a malformed or forged request, an assertion about a
redirect or a header. A well-formed request carrying an unusual value is not one of them.

**A rejected call is inspected inside the client block.** The response buffer is released when the
context closes.

**A helper a second scenario needs moves into `AbstractSympauthyIT` when it reads a container or the
configuration of one, and into a top-level file of its package when it reads neither.** Make a
helper reading what one object holds, such as the records a mock collector took, a member of that
object.

**A wait that can be polled is polled.** A lifetime under test is configured to its shortest value.

**A green run against a JVM image is necessary and not sufficient.** The native run in continuous
integration is the source of truth for [the native-image rules](native-image-standard.md).

## Comments

**Silence is the standard.** [The comment standard](comment-standard.md) governs a test as it
governs everything else, and a test following the conventions above leaves it almost nothing to
carry: the name says the method and the case, the fixture says the setup, the assertion message says
the expectation. A test reading as though it needs explaining is usually one that needs splitting.

**A comment that repeats the test's own name is not written.** Restating the method, the case, or
the expectation the assertion message already states writes the sentence twice — and the copy
nothing runs is the one that drifts.

**A test file carries no section headers.** `// --- confirmEnrollment ---` over a run of tests each
named `` `confirmEnrollment - …` `` spells the method once more per group, and drifts on its own.
`@Test` is what marks a test, so a header separating the tests from the helpers around them says
nothing either. A file holding no test of its own — a shared base class — may still group its
helpers by family.

**An integration test narrates its scenario once, in the class documentation.** Repeating the steps
beside the calls writes the sequence three times — the documentation, the comment, the assertion
message — and only the failing one is checked.

**A rule these documents state is not restated in a test file.** That every repository test shares
one database per dialect, and that `deleteAll()` is forbidden because of it, is a rule of this
document; a file repeating it is one more place to edit the day the rule changes.

**A comment a test keeps carries what neither the name nor the code shows.** That is a stub left
out on purpose, where reaching the assertion is itself proof the call was never made; a fixture
value the assertion turns on that never appears; a departure a reader would take for a mistake.

## What this standard does not cover

**The name of a test class holding an invariant.** A class with no class to be named for — a rule
holding two files to each other, a bundle checked against the sources — is named for what it reads,
and no shape is set for it.

**A test of the tests.** No test reads `server/src/test` to hold a test to this standard — its name,
its mood, its shape. Such a test proves nothing the server does; what it would check is read by
every reviewer of the change that writes the test, and a rule here that drifts is answered there.

**Coverage as a gate.** Kover measures it and nothing turns on the number: the integration suite
drives the server out of process, so every protocol rule it proves reads as uncovered and the figure
understates by a margin nothing can compute. Read the report as a map of where no unit test reaches,
and let the table above decide what is worth testing.

**A dialect a test does not name.** `Database` holds the dialects the server supports, and adding
one is a change to it before it is a change to any test.

**Load and performance testing.** No benchmark, no budget, no regression gate.

**Fuzzing and property-based testing.** The parsers here are the obvious candidates and none has
one.

**Selecting a category in a run.** The integration task selects no tag, and no property filters
by one until a run needs it.

**An external conformance suite.** Running the OpenID Foundation's certification tests against this
server is a different check from a scenario this repository writes, and `compliance` covers only
the requirements a scenario here asserts.

**Contract testing against real clients.** The generated client proves this server matches its own
document.

**The interactive frontend in a browser.** The pages a person signs in through are their own
project, and an integration test drives the flow through the mock frontend
`testcontainers-sympauthy` provides: the sequence of steps and the values each one posts, never a
rendered page. That is the contract this server owns — what a browser would prove on top of it
belongs to the frontend that renders it.

---

← [How the code is written](index.md)
