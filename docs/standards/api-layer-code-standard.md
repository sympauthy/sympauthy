---
description: The Kotlin an API surface is made of — resources, mappers, controllers, filters and
  error handlers.
paths:
  - "server/src/main/kotlin/com/sympauthy/api/**"
---

# The `api` layer code standard

One of the [code standards](general-code-standard.md). This one covers the Kotlin an API surface is
made of: the resource, the mapper, the controller, and the classes that sit around them. What those
classes turn into on the wire is [the API standard](api-standard.md).

## Where a class goes

**`api` gives each surface a package at its root, named for the surface**, with no package grouping
the surfaces by who calls them:

| Package | Serves |
| --- | --- |
| `api.oauth2`, `api.openid` | the relying parties; `openid` keeps its `discovery` |
| `api.openapi` | the OpenAPI document and the Swagger UI |
| `api.client`, `api.user` | the applications a deployment serves |
| `api.flow` | the person in an interactive flow, with the pages it is served from |
| `api.admin` | the operator, with the console it serves |

**A surface's package holds its controllers, its resources, its mappers and its utilities
together**, with no package of a role. The names pair a controller with its resources and its
mappers once the folder is sorted.

**A surface whose routes are about the concepts of `business` gives each concept a package under
it** — `api.admin.user`, `api.client.invitation`. A route goes to the concept
its path names first after the surface's prefix, so an account's claims, second factors and
provider links sit in `user`, beside the account.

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
controller sits in `api.admin` and the flow's pages in `api.flow`. Its routes stay outside
the surface's prefix.

**What every surface shares stays at the root of `api`**: the exceptions, the definition of the
OpenAPI document, and a resource, a mapper or a utility more than one
surface uses.

**A route no surface owns gets a package named for what it serves, at the root of `api`**, holding
its controller with its resources, as `api.branding` and `api.version` do.

**The error handlers sit together in `api.error`, with the error resources and their mappers.**
Turning a failure into a status and a body is one concern every surface shares, so it gets one
package rather than a handler package and a resource and a mapper at the root.

**A route on a surface is declared in that surface's package, or in a package under it.**
`SurfaceGateTest` fails on one that is not, unless it lists the route outside the surfaces, as it
does the console's routes, the OpenAPI document and the discovery documents.

## The resource

**A resource is one surface's request or response, and its suffix says which:**

| Suffix | Is |
| --- | --- |
| `…Resource` | a response, or a fragment reused inside several |
| `…InputResource` | a request body |
| `…ListResource` | a page of a collection, with its own count |
| `…FlowResource` | a flow step's response, which may carry a redirect instead of a body |

**A resource is a serializable data class, documented on the class and on every property.** That
text is the OpenAPI document an integrator reads and the integration tests generate their client
from.

**A wire name that differs from the Kotlin name is written twice, deliberately.** Set the
serialization annotation, which is what the server emits, and the schema annotation's name, which is
what the generated document says.

**Each surface owns its resources.** An administrator's view of a user carries fields the other
surfaces must never see.

**A resource is validated for shape** — required, length, range, pattern. A question that needs
another row belongs to a manager.

## The mapper

**A model becomes a resource in a mapper**, written the way
[the business mappers](business-layer-code-standard.md#the-mapper) are.

**An enum is published through the shared `wireName`, never through a spelling the mapper or the
enum repeats.** [The API standard](api-standard.md#json) fixes the published form at the lowercased
Kotlin name, so it is derivable, and one extension deriving it is the whole implementation of that
rule. A property carrying the same string on each enum is one copy per enum of an answer there is
only one of; `name.lowercase()` written at the mapper is the same copy with no name on it, and
neither is findable from the other when the rule changes.

The exception is where the rule cannot reach: a published name the Kotlin name does not lowercase
into is declared on the enum itself, and that declaration then reads as what it is — this value is
spelled differently on purpose. A declaration on every value says nothing, and the one that matters
is invisible among them.

**An enum holding such a value implements `PublishedUnderAnotherName`, and only that value
declares a name.** `wireName` reads the declaration before it derives anything, so a mapper and a
filter call the one extension whether the set holds an exception or not.

**An enum whose declared words are a specification's record keeps them on every value.**
`OAuth2ErrorCode` holds the status, the token and the default description RFC 6749 names together,
and deriving the token would let a rename of a Kotlin constant rename what a client branches on.
`CodeChallengeMethod` keeps its declaration because that is the form the flow session row stores and
PKCE parses back, rather than a published name.

## The controller

**Controllers route and translate.** Bind the request, resolve every record it names, call the use
case with them, map the result and return it.

**A controller resolves a record through its manager's `find…OrNull`, and refuses an absent one
itself.** It chooses the status and the code its surface answers with — `orNotFound()` where the
path names the record, a recoverable `400` naming the field where the body does.

**A collection's page is read by a manager, and its criteria are resolved before they reach it.**
The controller binds the paging pair and whichever of `sort` and `q` [its collection
declares](collection-standard.md#what-is-refused), resolves the bounds and maps the page it gets
back; the criteria, the order and the slice are the manager's.

**Criteria are resolved by `collectionCriteriaOf` against the fields that manager declared.** A
field, an operator or a value the collection does not admit is refused there, so what reaches the
manager is criteria it can answer — the grammar and every refusal are
[the collection standard's](collection-standard.md).

**Every handler is `suspend`**, for [the reason the general standard
gives](general-code-standard.md#concurrency).

**A route another part of the system names is a constant in the controller's companion.** Write a
route nothing else references inline.

**A route something below the `api` layer builds a URL for declares its constant with the concept**,
and the controller names its route from that constant.

**A route is written from its surface's prefix constant**, declared in `api/Surfaces.kt`, and so is
every filter path and test naming one. A prefix spelled in each controller is renamed in each, and
the one that is missed is a route on no surface.

**Security is declared on the class where its routes share a gate, and on the route where they do
not**, always naming a gate the surface admits. Take the roles and scopes from the constants in
`security/`, and put anything narrower than a scope in a manager check.

**A route gated otherwise than its surface admits is a departure, and its controller says why** in
its own documentation. `SurfaceGateTest` reads every controller and fails on a departure it does not
list, so the route and its gate are added there too.

**A parameter is documented on the parameter**, in an annotation on the method argument itself. The
type, whether it is required and its format are inferred from the Kotlin.

**A parameter with no argument to sit on is declared on the operation**, with the type and the
serialization the Kotlin no longer says. A collection's criteria and the fields a client filters on
are read off the request, so the operation is the only place they are declared.

**A form field is documented with `@Schema` on its argument, and named there a second time.** It is
a property of the request body rather than a parameter, so `@Part` is what the server binds and the
schema's name is what the generated document says — the pair [a resource](#the-resource) writes for
a wire name.

**A form field is bound even where nothing reads it.** An operation's parameters cannot hold one, so
a field the specification defines and this server ignores is an argument carrying its documentation
and nothing else.

**A description every surface would write the same way is a constant, named for what it
describes.** The paging pair, `sort` and `q` mean one thing wherever they are bound, and a
controller appends what is particular to its own collection rather than restating them.

## The flow controller

**Where a request came from is recorded by the controller's helper, never by a manager.** Every flow
handler goes through `InteractiveAuthFlowSessionControllerUtil`, which records the place before the
work runs, so a manager writing one too counts the same request twice. What a manager may add is
what only it knows — that a credential verified and resolved this session's user — by marking the
place that is already there.

**A flow controller names its `InteractiveFlowRoute` to `InteractiveAuthFlowSessionControllerUtil`,
and never decides for itself whether its route applies.** The helper reads the current step once
before the work, runs the work only where [the route is
served](../design/interactive-flow.md#which-step-a-route-answers), and hands the step down as a
parameter to whatever branches on it.

**A flow controller and the managers it calls read the current step from the request's answer,
and never ask the engine for it.** A route outside the gate whose work branches on the step goes
through the `…WithCurrentStep…` entry point instead. [The interactive
flow](../design/interactive-flow.md#the-engine) holds why one reading.

**A controller that starts an interactive flow session hands it to
`InteractiveAuthFlowSessionControllerUtil.observeStartedSession`**, before it asks the engine what
comes next. That call is what records where the session was started from, and the managers that
create one take no observed request — so a controller that skips it leaves that session saying
nothing about the browser it was started from.

## The utility

**A rule the controllers of a surface all apply identically, and that needs an injected
collaborator, is a bean they share.** Name it for what it resolves or refuses.

**A rule stated without the request or the response is a use case**, and belongs to
[a manager](business-layer-code-standard.md#the-manager). Resolving a query parameter, choosing a
status or reading a credential off a header is what earns a utility.

## Filters and error handlers

**A filter is a mechanism of `platform`, not a class of `api`.** The CORS filters sit in
`platform.cors` and the one reading where a request came from in `platform.telemetry`, each allowed
the imports [the general standard](general-code-standard.md#dependency-rules) lists for it.

**CORS is answered by this server's own filters, ordered ahead of everything else, and the
framework's own handling stays off.** A surface whose allow-list the configuration decides has a
filter of its own, the surfaces answering every origin share one, and a surface no browser calls
has none. Which origins each answers is [the API standard's](api-standard.md#cors).

**A failure becomes a status in one place.** Normalise every exception into the single localized
HTTP exception first, and render it from there — except a protocol error, which already carries the
code and the status its specification names, and which a handler of its own renders.

**An unrecognised exception is a `500` with a generic body.** Give every exception type that should
mean something else [its own answer](exception-code-standard.md).

## What this standard does not cover

**A request field no mapper reads.** A property of an `…InputResource` that nothing carries into
the model compiles, and the caller's value is dropped without an error. Review is what catches it.

**Content negotiation.** Everything is JSON, except the protocol endpoints the specifications
require to accept form encoding.

**Response caching and conditional requests.** No validator and no cache header, including on the
discovery document and the key set.

**Rate limiting.** Nothing here throttles anything; it is tracked as its own work.

---

← [How the code is written](index.md)
