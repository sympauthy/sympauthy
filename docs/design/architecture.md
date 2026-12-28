# Architecture

SympAuthy is an OAuth2 and OpenID Connect authorization server. It owns accounts, decides what a
token may carry, and drives the browser flow a person actually signs in through.

It is organised into three layers, each owning its own model, with packages cutting across all of
them. A request flows down through the three and back:

```
  OAuth2 clients   discovery     flow pages    client apps    person's apps  admin console
        │              │             │              │               │              │
   /api/oauth2    /.well-known  /api/v1/flow  /api/v1/client  /api/v1/user   /api/v1/admin
   /api/openid         │             │              │               │              │
   /api/ssf            │             │              │               │              │
        ▼              ▼             ▼              ▼               ▼              ▼
  ┌───────────────────────────────────────────────────────────────────────────────────────┐
  │ api        oauth2/  openid/  client/  user/  flow/  admin/      + error/  exception/  │
  ├───────────────────────────────────────────────────────────────────────────────────────┤   c  s  p
  │ business   scope/  grant/  token/  flow/  user/  …   each: managers, models, mappers  │   o  e  l
  ├───────────────────────────────────────────────────────────────────────────────────────┤   n  c  a
  │ data       user/  grant/  token/  flow/  lock/  …   each: entity, repository          │   f  u  t
  └───────────────────────────────────────────────────────────────────────────────────────┘   i  r  f
                                    │  R2DBC, non-blocking                                    g  e  o
                                    ▼                                                               r
                          PostgreSQL   or   H2                                                      m
```

- **`api`** — the HTTP boundary, with a package per [surface](#surfaces) at its root: `oauth2/` and
  `openid/` for the relying parties, `ssf/` for the risk platforms a client's Shared Signals stream
  is pushed to, `client/` and `user/` for the applications a deployment serves, `flow/` for the
  interactive flow and the pages it is served from, and `admin/` for the back office and the console
  it serves. A surface's package holds its Micronaut controllers, with `suspend` handlers, beside
  the DTOs that are its public contract and the mappers turning a business model into one; a surface
  whose routes are about the concepts of `business` gives each concept a package of its own, named
  as `business` names it. What every surface shares stays at the root of `api`: the translation of a
  failure into a status and a body, and a resource or a mapper more than one surface uses; the
  filters every request passes are `platform`'s. What a class here looks like is [the `api` layer
  standard](../standards/api-layer-code-standard.md); what it serializes to is [the API
  standard](../standards/api-standard.md).
- **`business`** — the logic, laid out by concept. A concept's package holds its managers for the
  use cases, the domain types managers exchange, and the mappers that turn an entity into one,
  together and with no package named for a role; what more than one concept shares sits at the
  root. Nothing here is reached
  from a request rather than called: a manager takes what it needs as a parameter, and a model
  naming an HTTP type does so because the concept it describes is one a protocol defines — the
  credentials a provider is called with, the headers an edge writes about a caller. See [the
  `business` layer standard](../standards/business-layer-code-standard.md).
- **`data`** — persistence against **PostgreSQL or H2** over [Micronaut Data
  R2DBC](https://micronaut-projects.github.io/micronaut-data/latest/guide/#r2dbc), whose
  non-blocking driver is what lets a repository be `suspend`. A table's entity, its repository and
  each dialect's implementation sit together, in a package named for the concept owning the table;
  the dialect's condition and datasource, the migrations' runner and the connection's monitoring are
  `platform/database/`'s. See [the `data` layer standard](../standards/data-layer-code-standard.md)
  and [the database standard](../standards/database-standard.md).

**`config`** turns the deployment's YAML into validated, typed models before anything can use it,
each configuration domain in a package of its own, and **`security`** turns a credential into an
`Authentication` the controllers can be gated on. **`platform`** holds the mechanisms every layer
rests on and no audience sees, as [a mechanism no audience sees](#a-mechanism-no-audience-sees)
describes. All three are drawn across the layers because all of them are consumed by every one: [the
`config` layer standard](../standards/config-layer-code-standard.md) and [security](security.md).

## Surfaces

SympAuthy answers to several very different callers, and the split is visible in the route. **A
surface is a route prefix with one audience and one gate** — which is also the test for whether
something is a new surface or a route on an existing one: a caller authenticated differently, or one
a whole prefix should be refusable for in one place, is its own surface.

The routing is the source of truth for which exist. Today they run from the protocol endpoints under
`/api/oauth2`, `/api/openid` and `/api/ssf`, through the flow the sign-in pages drive under
`/api/v1/flow`, to the server-to-server and back-office prefixes under `/api/v1/client` and
`/api/v1/admin`, and the prefix a client calls on behalf of the person signed in to it, under
`/api/v1/user`.

### How a surface is gated

**A gate is never one check.** The OAuth 2.0 and OpenID Connect endpoints are guarded by the
protocol itself — client authentication, PKCE, a signed `state` — rather than by a role; the Shared
Signals stream endpoints are gated on a client scope, the scheme their protocol leaves to the two
parties and this server publishes as RFC 6749; discovery is public by specification; the flow prefix
is gated on a signed session token that is emphatically not a user's access token; the application
prefixes are gated on scope, but for the client's claim routes, which a claim's ACL decides; and the
user prefix is gated on an access token issued for a person, a claim's ACL deciding what it reads
and writes. [Security](security.md) is where each is spelled out.

**The prefix is a security boundary, not only a routing convention.** It is what the gate of every
route a controller declares is held to: such a route gated on anything its prefix does not admit
fails the build, unless `SurfaceGateTest` lists it as a departure. So does a route on no surface
that the test does not list with its gate, and a listing no controller declares any more. So does
a route on a surface declared outside that surface's package, so that the package a reader opens is
the surface the route answers on. A management endpoint such as `/health` is no controller's, and
is gated by its own entry under `endpoints` instead. What each gate does and does not protect
against is [security](security.md).

### When a surface carries a version

**A surface carries a version when its contract is ours to break.** The protocol prefixes do not:
their routes are named by RFC 6749, RFC 7009, RFC 7662 and the OpenID Connect Core and Discovery
specifications, or found through OpenID Shared Signals' discovery, and a client that finds them by
reading `/.well-known/openid-configuration` or `/.well-known/ssf-configuration` never sees the path
we chose anyway. Everything else we design ourselves is versioned, but for
[`/branding`](branding.md#the-brand-is-answered-outside-the-apps), which is no surface: it has no
gate, and `brand.json` shares a prefix with the stylesheet and images it changes together with.

**Versioned surfaces freeze on different schedules**, which is why each is its own prefix rather
than one API with sections. The admin console ships alongside the server; a client integration may
be years old; the sign-in pages are replaced whenever the front end is. One shared version would
chain them together and force a bump on one surface for another's benefit.

## The interactive flow is an engine, not a script

Signing in to a client, enrolling a second factor, linking an identity provider: each is a
**type** of flow, what a session is for. Signing in, confirming an action, re-proving who you are,
giving claims: each is a **step**, one page a person goes through, and any type puts the steps it
needs in its list. A single engine sequences the steps over one `InteractiveFlowSession` — which is
why a session can carry several, why the list grows as the server learns what else is needed, and
why the server, never the client, decides which page comes next.

This is the one subsystem where reading the code in file order does not explain it, so it has its
own document: [the interactive flow](interactive-flow.md).

## The layers

The layers are `api`, `business` and `data`, and the rules below decide what belongs inside one,
what is shared between them, and what sits beside them.

### A model per layer

Each layer defines its **own** model and translates at the boundary — the API resources, the
business models, and the persistence entities are separate types even when they describe the same
concept. Keeping them apart means each changes for its own reasons: a column can be added without
touching a published contract, and the domain is never shaped by either.

The rule that enforces it is that **a manager never returns an entity**. When the boundary is
broken, it is broken there first, by a method that returns a `…Entity` because it was quicker.

### The split stops at `api`

`business` and `data` are shared whole. Revoking a consent is the same use case over the same domain
model whether an administrator asked for it or the person did, so managers are divided by **domain**
— user, client, consent, token, flow — never by caller. An `admin/` package below the HTTP boundary
would be a second copy of the domain, and the two copies would drift.

### A mail a use case sends

**A mail sits beside the use case that sends it, and the mechanism carrying it is `platform`'s.**
The sender of a validation code sits in `business/validationcode/`, beside the
`ValidationCodeMediaSender` it implements, the sender of a password reset in
`business/password/`, and the brand a mail is drawn in in `business/branding/`.
What queues a mail, draws its template, hands it to the mail server and reads a failed attempt is
`platform/mail/`, which would work unchanged under another product and names the brand only
through `MailBrandSource`. A reader looking for what a mail says finds it beside the use case that
sends it, and one looking for how a mail leaves the server opens one package, as [mail](mail.md)
describes.

### A mechanism no audience sees

**A mechanism every subject rests on, and that no audience sees, is a package of `platform/`.** A
lock held for a transaction, an item delivered after the commit, a condition reported to `/health`
and a scope cancelled when the server stops are what the subjects and the layers are built on, and
none of them is what a deployment chose SympAuthy for. The package tree says which are there; three
show what the test looks like.

- **`platform/lock/`** — the lock a transaction holds over an object and the lease a scheduled job
  takes, which [the locking standard](../standards/locking-standard.md) holds.
- **`platform/queue/`** — what the server promised somebody not waiting on the request: writing an
  item with the change it reports, and delivering it through the deliverer its destination's
  package implements, as [delivery](delivery.md) describes. It knows no destination:
  `platform/mail/` hands it a payload and reads it back.
- **`platform/health/`** — the conditions `/health` reports, as [logging](logging.md) describes,
  beside `platform/telemetry/`, which exports them to a collector as [telemetry](telemetry.md)
  describes.

**A package owning no layer's model is a subject when it knows authentication, and `platform` when
it does not.** The test is read off the package itself, so it settles where a package goes before a
second caller exists to show which layer would have used it. `platform` imports nothing that knows
authentication but what the CORS filters and the filter reading where a request came from read, and
every other package may import it.

**`platform` names a product concept as a value, never by import**, but for what the CORS filters
and the filter reading where a request came from read. The jobs it leases, the rows it locks and the
dependencies it watches are each listed by name or identifier, in a sealed type a `when` is still
checked over. Its rows are `data`'s and its routes `api`'s, as a subject's are. [The code
organization standard](../standards/code-organization-standard.md) holds the rules, and [the general
standard](../standards/general-code-standard.md#dependency-rules) which way each package depends.

### Beside the layers

Some packages sit next to the three rather than inside one of them, and the test is the same in
every case: **a package belongs beside the layers when it owns no layer's model.** The package tree
is what says which are there; what the test looks like in practice is easiest to read off two of
them.

- **`client/`** — requests *leaving* this server, one package per protocol, each holding its
  response types beside the client reading them. Those types are a foreign contract, exactly as a
  database row is, and they get the rule `data` already lives under: a client's response type does
  not reach a manager unmapped. It is beside the layers because it owns none of theirs.
- **`expression/`** — the small language a deployment writes its rules in: the functions an
  expression may call, and the compiler that turns one into a boolean or a failure. It is beside the
  layers because `config` refuses an expression when the file is read and `business` evaluates one
  when a request is served, so putting the grammar in either would force the other to import it.

The same test puts the failure root and its mapper beside the layers — `business` and `api` both
throw and neither may depend on the other, which [the exception
standard](../standards/exception-code-standard.md) holds — and it puts the health indicators in
`platform/health/`, since configuration must not depend on the thing that publishes its
verdict.

## One schema, more than one database

Every repository interface has an empty implementation per dialect, and every migration a file in
each dialect's folder. A condition on the configured datasource selects the implementation, and
Flyway is given only the folder named for that datasource's driver. PostgreSQL is what a deployment
runs; H2 is what a developer runs with nothing to install.

The cost is real — a schema change is a file per dialect, and a raw query has to be expressible in
each of them — and it is paid deliberately, so that trying SympAuthy out needs no database at all.
The [database standard](../standards/database-standard.md) holds the rules that keep them in step.
What stops them diverging in practice rather than in principle is that [both suites run against
each](../standards/testing-standard.md): a repository test starts a real database of every dialect,
and an integration test boots the server against every dialect. The repository tests are where a
spelling is caught, and starting a PostgreSQL for them is why `test` needs Docker.

**A text one of them cannot store is refused before any of them is sent it.** PostgreSQL refuses a
NUL character in every text value, where H2 stores it, so `platform.database` checks every statement
and every value bound to it on its way to the driver, and refuses one holding a NUL. The value came
from outside the server, so the request carrying it is answered `400 value.invalid_character`, on
either database, from whichever path it took to a query. Two answers stay ahead of it: the authorize
endpoint refuses its own parameters, because RFC 6749 hands that refusal back through the client's
redirect URI, and a claim refuses a value per property, or reads a provider's as absent. [The design
FAQ](design-faq.md#where-is-a-value-the-database-cannot-store-refused) holds where else it could have
been refused.

## Project layout

```
sympauthy/
├── server/
│   ├── src/main/kotlin/com/sympauthy/
│   │   ├── api/
│   │   │   ├── oauth2/         the relying parties: the protocol's endpoints
│   │   │   ├── openid/         the relying parties: OpenID Connect, with its discovery/
│   │   │   ├── openapi/        the OpenAPI document and the Swagger UI
│   │   │   ├── client/         the applications a deployment serves: a client's own routes
│   │   │   ├── user/           the applications a deployment serves: a person's token
│   │   │   ├── flow/           the interactive flow's routes, and the pages it is served from
│   │   │   ├── admin/          the back office, with the console it serves
│   │   │   ├── branding/       the brand, answered outside every surface
│   │   │   ├── version/        the server's version, answered outside every surface
│   │   │   ├── error/          exception → status and localized body, with its resources
│   │   │   └── exception/      the HTTP and OAuth2 exceptions
│   │   ├── business/
│   │   │   ├── <concept>/      its managers, models and mappers together — scope/ flow/ token/ …
│   │   │   └── exception/      BusinessException and its factories
│   │   ├── data/
│   │   │   └── <concept>/      a table's entity, its repository and each dialect's implementation
│   │   ├── config/
│   │   │   └── <domain>/       a domain's properties, parser, validator, factory and model
│   │   ├── security/           the authentications and the token validator
│   │   ├── client/             outbound HTTP, one package per protocol
│   │   ├── exception/          LocalizedException and its mapper
│   │   ├── expression/         the rule language, with its exception/
│   │   ├── platform/           lock/ queue/ database/ mail/ cors/ … — what no audience sees
│   │   ├── cron/               every scheduled job
│   │   └── Application.kt
│   └── src/main/resources/
│       ├── databases/          Flyway migrations, postgresql/ and h2/
│       ├── views/mails/        FreeMarker mail templates
│       ├── META-INF/native-image/   reflection and resource metadata
│       ├── *_messages.properties    a bundle per audience
│       └── application*.yml    defaults and the environment overlays
├── integration-tests/          the server in a container, over real HTTP
├── config/                     the local deployment's configuration
└── docs/
    ├── design/                 a document per part of the server
    └── standards/              the rules a change is held to
```

Two directories in that tree are not written by hand. `server/src/main/resources/sympauthy-flow/`
and `sympauthy-admin/` hold the built single-page applications, injected by CI from their own
repositories, and the OpenAPI document the integration tests generate their client from is produced
at build time and never committed.

Which bundles sit under `resources/` is [the internationalization
standard](../standards/i18n-standard.md#a-bundle-per-audience)'s question rather than this tree's: a
bundle serves one audience, and naming each of them here would be a second list to keep in step with
the rule that decides them.

## What this document does not settle

**Whether a surface may ever be split across processes.** Every surface is a route prefix in one
deployable, and the admin console in particular is gated by scope rather than by being unreachable.
A deployment wanting the back office on its own port or its own binary has no answer here.
`api/admin/` is where such a split would start, and what it would cost the shared `business`
layer is unexamined.

**What a second major version of a versioned surface looks like.** Each carries a version so that
its contract can be broken independently, and none has been. Whether a new one is a parallel prefix
served beside the old, or a replacement with a deprecation window, is decided the first time one is
needed.

---

← [How the system works](index.md)
