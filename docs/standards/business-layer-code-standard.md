---
description: What the `business` layer contributes — the model, the mapper, and the manager that
  owns the transaction — and every package laid out as it is.
paths:
  - "server/src/main/kotlin/com/sympauthy/business/**"
  - "server/src/main/kotlin/com/sympauthy/platform/mail/**"
  - "server/src/main/kotlin/com/sympauthy/expression/**"
  - "server/src/main/kotlin/com/sympauthy/platform/lock/**"
  - "server/src/main/kotlin/com/sympauthy/platform/health/**"
  - "server/src/main/kotlin/com/sympauthy/platform/telemetry/**"
  - "server/src/main/kotlin/com/sympauthy/platform/queue/**"
---

# The `business` layer code standard

One of the [code standards](general-code-standard.md). This one covers the components the
`business` layer contributes: the model, the mapper, and the manager. A subject's package is held
to it too, and so is a model, a mapper or a manager in [a package of
`platform`](general-code-standard.md#where-a-package-goes), all but where it puts them.

## The model

**A model is plain Kotlin, valid by construction, and carries no framework annotation.** Make every
closed set of values an enum and every identifier present, so that nothing downstream re-checks it.

**A concept with more than one shape is a sealed hierarchy.** A scope that came from consent, one
granted by a rule and one only a client may hold each become a type under one supertype.

**A configured item that failed validation is a disabled variant carrying the reason.** The caller
then has to say what it does about the disabled case in order to compile.

**A model one manager alone builds is declared inside it.** `ScopeCollectionManager.ScopeWithClaims`
is a row of that manager's answer and nothing else assembles one, so the model package keeps what
more than one caller shares.

**A model another component takes as a parameter is in the model package, whoever builds it.** The
ACL's doors are built by `ClaimAclManager` alone and handed on to the managers that read through
them, and a signature naming one of them then names a model rather than another manager's insides.

## The mapper

**The mapper is the only door into a model, and the only place a row is rejected.** A column outside
its enum, a document that will not deserialize and a reference whose target is gone fail here, under
an error code naming the mapper and the property.

**A row this door refuses is the server's own failure**, so it is
[internal](exception-code-standard.md#the-question-that-tells-the-business-failures-apart) rather
than merely non-recoverable. The row was written by this server, and nothing the caller sent would
have made it read back.

**A row it cannot read is refused, never dropped.** Answering null hands the caller a record it
treats as whole, and the absence then travels as far as whatever reads it next — a token, a
response, a rule keyed on the missing field — with nothing logged where it was decided. Throw the
code naming the mapper and the property.

**Answering null is for a row nothing is asking for.** Where the configuration no longer declares
what a row describes, absence is the right answer and an operator chose it. A mapper that can answer
both says in its contract which case each answer is.

**Mapping toward the domain validates; mapping back is a translation.** The input in that direction
is already valid, and the table's constraints remain the backstop on write.

**A mapper is a singleton written by hand, and it builds its target through the constructor.**
Collaborators arrive through its own constructor. Nothing generates one: see [the
build](../design/technology.md#the-build) for why.

**A mapper names every constructor parameter, including one it leaves at its default.** The
compiler refuses a parameter left out only where it has no default, so `id = null` written out is
what shows a reviewer the column was considered rather than forgotten.

**A mapper is a function of the rows it is handed.** Where a mapping needs a second row, the manager
fetches it and passes it in.

## The manager

**The manager is the use case, and it is the transaction boundary.** It is a singleton, its
dependencies arrive through the constructor, and every method is `suspend`.

**`@Transactional` belongs on the manager**, imported from Micronaut's own package. Its method's
KDoc says why it needs the transaction — see [the comment standard](comment-standard.md).

**A class carrying a transactional method is `open`, and so is the method.** See
[the general standard](general-code-standard.md#rules-that-compile-and-then-fail).

**A manager keeps the entity type inside its own method bodies.** It never returns one, accepts one
as a parameter, or puts one in a model's field.

**A `find…` or `list…` over a session-scoped table answers committed rows only.** Call the
repository's `…AndSessionIdIsNull` reader. A row an interactive flow session is still writing is not
one this server has finished creating, and a reader that hands one out has published an account that
does not exist yet — see [the provisional user](../design/provisional-user.md).

**Two signatures are exempt: one taking the session, and one taking the user id of a row belonging
to a user.** A session is entitled to the rows it is writing, and a row an account owns is exactly
as visible as the account the caller resolved through a reader that did filter. The account itself
is therefore never exempt, and neither is a read keyed by the row's own identifier.

**A method writing a row that outlives the session, against a user, calls
`UserManager.checkPromoted` first.** A token, a consent, a consumed invitation, a provider link and
a second factor all attach to an account, so each refuses one an interactive flow session is still
signing up. The session's own rows are not this: they are gone when it is.

**It is a defence, not an assertion.** The caller naming that account may be doing it on purpose —
an account still being signed up is one whose owner decides what it becomes, so a credential hung on
it is one the owner of that session inherits when they promote. Reject before writing anything, and
rely on nothing about where the id came from.

### Naming

The verb says what kind of work the method does:

| Verb | Does |
| --- | --- |
| `find…` | looks a row up by criteria; may match nothing |
| `fetch…` | reads a row attached to one the caller already holds |
| `list…` | reads many |
| `count…` | reads how many, without reading them |
| `get…` | derives, computes or reads configuration rather than querying |
| `create…`, `save…` | writes a new row |
| `mark…` | moves an existing row to a new state |
| `revoke…`, `delete…` | ends something |
| `parse…` | turns untrusted input into a domain type |
| `validate…`, `check…` | throws when a rule is broken, and returns nothing |
| `is…`, `are…`, `can…` | answers a question as a `Boolean` |
| `with…` | runs a block inside something it takes and gives back |

**A record the configuration declares, resolved from a row the caller holds, is read with `get…`.**
The client an OAuth2 record names is configuration rather than a row, so the method resolving it is
no `fetch…`; looked up by its identifier, it is a `find…` like any other.

**The `…OrNull` rule from [the general standard](general-code-standard.md#naming) applies on top of
any of them.** The throwing twin delegates to the nullable one, so one error code covers every
caller.

**`validate…` throws.** Where a caller needs the answer as a value, write a `can…` beside it and
have the assertion call it.

### Visibility

| Visibility | For |
| --- | --- |
| public | the manager's API, what other managers and controllers call |
| `private` | a helper that exists to keep a public method readable |
| `internal` | a helper another class or a test reuses, or is meant to |
| `open` | public, and transactional |
| `internal open` | a helper that is its own transaction |

**A helper is `private` unless it is reused, or meant to be.** A test driving it directly reuses
it, and so does a second class; widen it to `internal` when one does, rather than ahead of one. A
helper that is its own transaction is `internal open` whoever calls it, since the proxy that opens
the transaction cannot reach a `private` one.

### Composition

**Managers are split by domain and compose by injection.** One manager per concept, and a use case
spanning two injects the other rather than reaching into its repository.

**A manager sits in the `manager` package of the one concept it serves.** Name the concept's
package in the word the design documents use for it — `grant`, `claim`, `securitycontext` — and
split one a sentence can only describe with *and*.

**A concept's subpackage holds a part of it**: a way a scope is granted, a part several steps share.
It holds a `manager` and a `model` package of its own, as `business.scope.granting` does, since
[`config` may import the `model` packages of `business`](general-code-standard.md#dependency-rules)
and that rule is read off the package.

**The flow gives each type a package under `business.flow.type` and each step one under
`business.flow.step`, and each keeps its classes together**, with no package of a role. A type's
holds its handler, its manager, its record where it keeps one and the mapper building it; a step's
the same, and the component applying a credential where it takes one. What several steps share
without being any one of them is a part of its own under `business.flow`, and the engine stays in
`business.flow`'s own packages.

**A type and a step have one manager each, `<Type>InteractiveFlowTypeManager` or
`<Step>InteractiveFlowStepManager`, and it alone reads and writes the record.** Another step needing
that record asks the owner's manager for it, never the repository.

**A mapper sits in the `mapper` package of the concept whose model it builds**, beside that model
rather than beside the entity it reads.

**Reading a collection a surface pages is one method.** It takes the criteria a caller asked for
plus the `PageParams`, and answers a `Page` it ordered itself, so that the criteria, the order and
the slice can become one query.

**A collection that is a concept of its own is a `…CollectionManager`**, composing the manager that
owns the concept or reading the repositories where it is that manager. A manager whose whole subject
is that one collection reads it itself, the way `ClientUserManager` does.

**Every `…CollectionManager` sits in `business.collection.manager`**, whichever concept it reads,
beside the criteria, the fields and the `Page` it answers in `business.collection.model`. What one
declares, what its criteria mean and what it publishes about itself are [the collection
standard's](collection-standard.md).

**A row a `…CollectionManager` assembles is read one at a time by that same manager.** A surface
publishing one of those rows on its own calls its `find…OrNull`, rather than fetching the concept
and what the row carries beside it apart and pairing them itself.

**A manager method takes the records it acts on, never their identifiers.** The caller resolves each
one and passes the model, narrowed to the variant the method needs — an `EnabledClaim`, an
`OnGoingInteractiveFlowSession` — so the method neither looks it up again nor re-checks what the type
says.

**A `find…` is where an identifier becomes a record, and it is the method that takes one.**
`…OrNull` leaves the refusal to its caller; the throwing twin owns one code for the callers with
nothing better to say, such as a manager resolving an identifier read from a row it already holds.

**A `list…` or a `count…` of a parent's rows takes the parent.** Write `listClaims(user)`: the
caller that refused an unknown user is holding it.

**An identifier the method only records stays an identifier.** A reference written into a new row,
stored on a session or signed into a token names a record the method never reads.

**A manager trusts the identity of a record it is handed, never its state.** A state checked before
a write is checked by the write — an update conditional on it, or a read inside the transaction or
under the lock the write holds.

**These use cases resolve an identifier inside the manager instead:**

| Use case | Why |
| --- | --- |
| a flow step, once the session is bound | the refusal stays a business failure, so the flow decides between the step and the error page |
| a protocol endpoint | the specification names the answer to a value that does not resolve |
| a sign-in by identifier and password | an unknown identifier, a disabled account and a wrong password are one answer |

**A cycle between two managers is broken with field injection, and it is a smell.** The two usually
share a concept that wants to be a third manager.

## What this standard does not cover

**A model property no mapper writes.** A property added to a model and never carried into its
entity compiles, and so does one an entity column has no use for. Nothing checks the source side of
a mapping; review does.

**Authorization as a component.** A manager checks what it must inline and the surface gate does the
rest; a second caller needing the same row-level rule is what would force the question.

**Domain events.** A manager's effects all happen inside its own call. See
[the general standard](general-code-standard.md#what-this-standard-does-not-cover).

---

← [How the code is written](index.md)
