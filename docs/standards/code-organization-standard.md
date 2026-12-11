---
description: Where a package and a class go, in every layer — the top of the tree, the concept
  packages inside a layer, and what each layer keeps at its root.
paths:
  - "server/src/main/kotlin/**"
---

# Code organization standard

Where a package and a class go, written once for every layer. [The general
standard](general-code-standard.md) holds what a feature is made of and which package may import
which, and each layer's standard holds what its components look like; none of them restates a rule
of this one.

## The top of the tree

**`business` holds authentication**: the accounts and their claims, the clients and what they were
granted, the tokens, and the flows a person signs in through.

**A subject the server needs that is not authentication, but knows it, is a top-level package of
its own**, named for the subject. It sits beside `business` rather than inside it, so that
`business` stays the one place a reader looks for what the server is for.

**A mechanism the server needs and no audience sees is a package of `platform`** — `lock`, `queue`,
`health`. A lock held for a transaction, an item delivered after the commit, a condition reported
to `/health` and a scope cancelled when the server stops are what every subject rests on, and none
of them is what a deployment chose SympAuthy for.

**What tells a subject from a mechanism is whether the package knows authentication.** One that
names an account, a client, a token or a flow by import is a subject; one that would work unchanged
under another product is `platform`.

**A layer holds what is about its subject, and what wires it, observes it or connects it is a
mechanism of `platform`.** `api` holds the routes, resources and mappers of its surfaces, while the
filters every request passes before it is routed sit in `platform.cors` and `platform.telemetry`.
`data` holds the entities, the repositories and what they use, while the dialect's condition and
datasource, the migrations' runner and the connection's monitoring sit in `platform.database`.

**A mail a use case sends sits beside that use case, and the mechanism carrying it is
`platform.mail`'s.** `ValidationCodeMailSender` sits in `business.validationcode`, beside the
`ValidationCodeMediaSender` it implements; the queue, the templates, the deliverer and the reading
of a failed attempt are `platform.mail`, which names the brand only through `MailBrandSource`.

**A subject's routes are controllers in `api` and its tables are entities and repositories in
`data`, and so are `platform`'s**, so that every surface is gated in one tree and every schema is
one set of migrations.

**`platform` names a product concept as a value, never by import**, but for what [the dependency
rules](general-code-standard.md#dependency-rules) let the filters of `platform.cors` and
`platform.telemetry` read. `LeasedJob` lists the jobs, `LockKey` the rows locked and `Condition` the
dependencies watched, each by name or identifier, and each stays sealed, so that a `when` over one
is checked and a new member is one place to edit.

**Every scheduled job is in `cron`, and so are `platform`'s**, as its routes are in `api`. A job
keeping a mechanism running, as `RenewJobLeaseCron` does, hands the work to that mechanism the way a
sweep hands a domain's to its manager.

**The layer stays the first segment of every package**, so that [the dependency
rules](general-code-standard.md#dependency-rules) are read off an import.

## Inside a layer

**`business`, `config` and `data` are laid out by concept, and so is a surface of `api` whose routes
are about the concepts of `business`.** A concept's package is named as `business` names the
concept, in every layer that has one: a reader following claims opens `business.claim`,
`config.claim`, `data.claim` and `api.admin.claim`. A package for something `business` has no
concept of — a configuration domain such as `advanced` or `urls`, a table of `platform`'s such as
the lock's — is named for what it holds, as `platform` names it.

**No package is named for a role: there is no `manager`, `model`, `mapper`, `entity`, `repository`,
`controller`, `resource` or `util` package.** A concept's package keeps its classes together, and
so does a step or a type of the flow and a surface of `api` without concepts. The suffix of a class
names its role, as [the general standard](general-code-standard.md#what-a-feature-is-made-of) has
it, so a package of one role adds nothing a reader cannot see in the file list, and parts a class
from what it works with.

**A part of a concept is a package under it, laid out the same way** — `business.scope.granting`.

**What more than one concept shares sits at the root of its layer** — `Expirable` in `business`,
`SessionScoped` in `data`, `PaginationUtil` in `api`. A layer's exceptions sit in an `exception`
package of its own — `business.exception`, `api.exception`, `config.exception`.

**A subject's package is laid out as one concept of `business` is.** [The `business` layer
standard](business-layer-code-standard.md) holds its components as it holds `business`'s.

**A package of `platform` is flat: every class sits in it, whatever its role.** Most of what a
mechanism holds is what the framework calls — an appender, a customizer, a health indicator — and
plays no role of `business`, and the few classes that do sit beside what they work with. What more
than one of them uses sits at the root of `platform`.

**A class the framework calls to put a subject in place sits at the root of the subject's package.**
A logback appender, an SDK customizer, a bean factory and a health indicator neither model the
subject nor run one of its use cases, so none of them is named as a manager.

## `api`

**`api` gives each surface a package at its root, named for the surface**, with no package grouping
the surfaces by who calls them:

| Package | Serves |
| --- | --- |
| `api.oauth2`, `api.openid` | the relying parties; `openid` keeps its `discovery` |
| `api.ssf` | the risk platforms a client's Shared Signals stream is pushed to, with its discovery |
| `api.openapi` | the OpenAPI document and the Swagger UI |
| `api.client`, `api.user` | the applications a deployment serves |
| `api.flow` | the person in an interactive flow, with the pages it is served from |
| `api.admin` | the operator, with the console it serves |

**A surface's package holds its controllers, its resources, its mappers and its utilities
together.** The names pair a controller with its resources and its mappers once the folder is
sorted.

**A surface whose routes are about the concepts of `business` gives each concept a package under
it** — `api.admin.user`, `api.client.invitation`. A route goes to the concept its path names first
after the surface's prefix, so an account's claims, second factors and provider links sit in `user`,
beside the account.

**A resource or a mapper goes to the concept it describes**, even where another concept's routes
read it, as the grants read `AdminUserResource`. What describes none of them stays at the surface's
root, as the admin surface's collection resources do.

**A protocol surface gives no concept a package.** Its routes are the endpoints its specification
names, and each cuts across concepts — the token endpoint reaches authorizations, grants, tokens,
clients, scopes and claims — so the specification is its layout. `openid` keeps `discovery`, which
is a document of its own.

**The flow surface answers each step's page from a package of its own, `api.flow.step.<step>`**,
holding the step's controller with its resources and mappers beside it. What frames every page, and
what more than one step's page uses, stays in `api.flow`; a type has no package there, since its
start is a route of the surface of whoever starts it.

**What the server serves to drive a surface sits with that surface**, as the admin console's
controller sits in `api.admin` and the flow's pages in `api.flow`. Its routes stay outside the
surface's prefix.

**What every surface shares stays at the root of `api`**: the definition of the OpenAPI document,
and a resource, a mapper or a utility more than one surface uses.

**A route no surface owns gets a package named for what it serves, at the root of `api`**, holding
its controller with its resources, as `api.branding` and `api.version` do.

**The error handlers sit together in `api.error`, with the error resources and their mappers.**
Turning a failure into a status and a body is one concern every surface shares, so it gets one
package rather than a handler package and a resource and a mapper at the root.

**A route on a surface is declared in that surface's package, or in a package under it.**
`SurfaceGateTest` fails on one that is not, unless it lists the route outside the surfaces, as it
does the console's routes, the OpenAPI document and the discovery documents.

## `business`

**A manager sits in the package of the one concept it serves.** Name the concept's package in the
word the design documents use for it — `grant`, `claim`, `securitycontext` — and split one a
sentence can only describe with *and*.

**A concept's subpackage holds a part of it**: a way a scope is granted, a part several steps share.

**The flow gives each type a package under `business.flow.type` and each step one under
`business.flow.step`.** A type's holds its handler, its manager, its record where it keeps one and
the mapper building it; a step's the same, and the component applying a credential where it takes
one. What several steps share without being any one of them is a part of its own under
`business.flow`, and the engine stays in `business.flow` itself.

**A mapper sits in the package of the concept whose model it builds**, beside that model rather
than beside the entity it reads.

**Every `…CollectionManager` sits in `business.collection`**, whichever concept it reads, beside the
criteria, the fields and the `Page` it answers, so that what answers the same question for every
collection is in one place and the next one has an obvious package to join.

## `data`

**A table's entity, its repository and each dialect's implementation sit together, in a package of
`data` named for the concept owning the table** — `data.user`, `data.lock`. A column added to a
table touches all of them, so a reader opens one folder.

**A table an interactive flow session's type or step owns sits in the package named for its
owner** — `data.flow.step.confirm`, as `business.flow` names the step. The session's own table sits
in `data.flow` itself, and a part several steps share in `data.flow.<part>`.

**What wires a dialect is `platform.database`'s, not `data`'s**: the condition selecting it, its
datasource factory, its migration support and the connection's monitoring. A dialect's
implementation of a repository is chosen by the annotation and the condition it carries, never by
its package.

## `config`

**A domain's artifacts sit together, in a package of `config` named for the domain** —
`config.claim`, `config.urls`. A setting is changed in all five, in the order [the `config`
standard](config-layer-code-standard.md#the-artifacts-of-a-configuration-domain) gives them, so a
reader adding a key opens one folder.

**A domain's package holds every section of the file that configures its concept** — the claims and
the claim templates in `config.claim`; the scopes, their templates and the rules granting them in
`config.scope`. Name it for the concept its model describes, not for the key a section sits under.

**What more than one domain uses sits at the root of `config`** — the parser, the readiness, the
declared keys, a check several validators run such as `validatePositiveDuration`.

## What this standard does not cover

**Which package may import which.** [The general standard's dependency
rules](general-code-standard.md#dependency-rules) hold it, and the exceptions `platform` makes.

**What a component is named and what it holds.** [The general
standard](general-code-standard.md#what-a-feature-is-made-of) holds the suffixes, and each layer's
standard what its components look like.

**Where a test goes.** [The testing standard](testing-standard.md) puts it in the mirrored package.

**The resources beside the code.** The templates and bundles are [the internationalization
standard's](i18n-standard.md), and the migrations [the database standard's](database-standard.md).

---

← [How the code is written](index.md)
