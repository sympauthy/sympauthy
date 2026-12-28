---
description: Which exception each layer throws, what a failure carries instead of a sentence, and
  how an error code names its two messages.
paths:
  - "server/src/main/kotlin/com/sympauthy/exception/**"
  - "server/src/main/kotlin/com/sympauthy/platform/exception/**"
  - "server/src/main/resources/error_messages*.properties"
---

# Exception code standard

How a failure travels from the layer that notices it to what a caller finally sees. The components
doing the throwing are [the code standards](general-code-standard.md); the body the caller receives
is [the API standard](api-standard.md#errors).

## One root, a type per layer

**Every failure carries a code and the values to interpolate into it, in the type its layer
throws.** `LocalizedException` is the root the `business`, `api`, `config` and `platform` types
extend, adding an optional second code for the person's version and whether the caller could
recover; it is extended and rendered, never thrown. `OAuth2Exception` carries the protocol's code
beside the same keys and `ConfigurationException` the configuration key it refuses, and neither
extends the root.

| Layer | Throws | Meaning |
| --- | --- | --- |
| `business` | `BusinessException` | a rule refused, or the operation could not complete |
| `api` | `LocalizedHttpException` | the request itself is wrong, or the resource is not there |
| `api` | `OAuth2Exception` | a protocol error, whose code the specification names |
| `config` | `ConfigurationException` | a value in the deployment's YAML is wrong |
| `config` | `InvalidConfigException` | a configuration found invalid at startup is met where it is used |
| `platform` | `PlatformException` | a mechanism the server rests on failed |

**A failure `platform` raises is the server's own, and `PlatformException` has no other kind.** It
is built with `platformExceptionOf` and answered as an
[internal](#the-question-that-tells-the-business-failures-apart) business failure is, since
`platform` imports no `business` exception to throw one.

**A statement refused for a text the database cannot store is the one refusal `platform` raises.**
It is the caller's, so it is no `PlatformException`: `UnstorableTextException` carries no code, and
`api` answers it, wherever it was wrapped, as a recoverable `value.invalid_character`, as it answers
a call the database's breaker refused with `temporarily_unavailable`.

**A configuration found invalid is met as `InvalidConfigException`, never as a
`ConfigurationException`.** The second refuses one key of the file while the server reads it, and
the verdict at startup already wrote every one of them; the first is what a request requiring that
configuration fails with afterwards, so it names no key, is answered with a `500`, and is not
written again.

**A layer's type is subclassed where a caller has to catch one of its failures and not the others.**
`InvalidJwtException` is the three ways a token fails to decode, which a token endpoint answers with
`invalid_grant`, split from the key that will not load and travels out of the same call as a `500`.
The alternative is a list of codes at every catch: the contract restated once per caller, and wide
by default the day one caller stops restating it.

**A precondition is refused by a guard clause, where it is checked.** A function throws or returns
as soon as an input fails, so it carries as many of each as it has preconditions, and no check is
nested to reach a single exit.

## An exception carries keys, never a sentence

**A failure holds a code and its values, and rendering happens once, at the edge**, against the
caller's locale. A manager stays callable from a scheduled job with no `Accept-Language` behind it.

**A value that belongs in the message is passed as a value.** One code an alert can group on carries
the offending scope as data.

## The question that tells the business failures apart

| Factory | Recoverable | Becomes | For |
| --- | --- | --- | --- |
| `recoverableBusinessExceptionOf` | yes | `400` | the caller can change something and retry |
| `businessExceptionOf` | no | `400` | the request was wrong, and retrying it will not help |
| `internalBusinessExceptionOf` | no | `500` | the server failed, and the caller is not at fault |

**Ask the question from the caller's side: can they send something else?** A wrong password, a claim
that fails validation and a scope the client may not ask for are recoverable.

**A failure nothing the caller sent would have prevented is internal.** A key that will not load, a
row that cannot become a model and a provider that answered something unparseable are `500`.

**Recoverable and having something to say are separate questions.** Recoverable decides the status
and whether a retry is worth suggesting; the description decides what the reader is told, and a
`400` can take a second code for the person's message either way. A `500` takes none: the caller is
not at fault and has nothing to do but report it.

**Inside an interactive flow, recoverable decides whether the flow survives.** `handleException`
rethrows a recoverable failure to the caller, so the person stays on the step and can send
something else; a non-recoverable one fails the session and routes them to the error page, which
reads the two codes and their values and no status at all.

**A failure whose recoverability its caller decides is built with the constructor.** The flag is a
parameter of the method that throws, no factory takes it as one, and the method says so in
[its own KDoc](comment-standard.md).

**An `api` failure answers the same question, with the same pair of factories** —
`httpExceptionOf` and `recoverableHttpExceptionOf`. It names its status rather than recommending
one, and it names its description at the throw site: the layer holding the request is the one that
knows which caller is reading.

## A failure per property

**A failure refusing several properties of one payload carries a failure per property**, by the path
to it, and each of them is the exception that property failed with rather than a copy of part of it.
A value the failure carries then reaches the sentence the reader is shown, because the exception
carrying it is what gets rendered. The body is [the API standard's](api-standard.md#errors).

**A path is a wire path, so it is the `api` exception that carries them.** A manager refusing a
value does not know what the payload called the field, and one that did would be a manager holding
a request.

## The OAuth2 carve-out

**A manager in `business.grant`, `business.authorization` or `business.token` throws the protocol's
exception directly**, so that the code the specification names — `invalid_grant`, `invalid_request`,
`invalid_target` — reaches the client. This is the one place `business` imports an exception of
`api`.

**It applies to the managers of those packages and the packages under them, and nothing else.**
The grants the OAuth2 endpoints answer for are checked in the first, the authorization code they
exchange is the second's, and the tokens they issue, introspect and revoke are the third's;
everywhere else, the factories above are the contract.

**A rule shared with a caller outside them throws a business failure, renamed once on the way in.**
`withRefusalAs` answers the refusal under the protocol's code with its own details code and values,
and lets a failure of this server out as itself.

## A code names two messages

**An error code is a message-bundle key.** The code names the technical message an operator reads,
and the same code prefixed with `description.` names the one a person is shown.

**A code that is thrown has its technical message in the bundle, and one named with a description
has its `description.` message too.** A description the bundle does not hold renders as null and is
[dropped from the body](api-standard.md#json), so the caller is told nothing at all.

**The bundle holds a message for every code and no message besides**, and
`ErrorMessageBundleTest` [holds the two sets equal](testing-standard.md#unit-tests). Neither half
degrades visibly on its own: a missing message is dropped from the body, which reads exactly like
the flag that gates it being off, and a message nothing throws is invisible by construction.

**A code is written where it is named, as a literal**, so that the set of codes can be read off the
sources. A site forwarding a code another site named is the exception, and forwards one already
checked.

**A parameter carrying a code is named for what it carries** — `…DetailsId`, `…DescriptionId` or
`…MessageId`. The name is what the check reads, so a parameter named for anything else takes its
code out of the set.

**A placeholder a message names is supplied at every throw site of that code.** An unsupplied name
[reaches the reader as the bare word](i18n-standard.md#keys) rather than as a failure.

**A code is renamed as a breaking change.** A client branches on the key.

**The technical message is for troubleshooting; the description is for a person who cannot fix it.**
The first may name a scope, a claim, a provider or an algorithm; the second says what the reader
does next, in their own words.

**Anything about another person's account is named in the technical message and never in the
description.** The description is rendered for whoever tripped the failure, so a refusal that tells
them which account holds a value hands them an oracle over it — and the values both halves render
from are one map, so the restriction is on the message rather than on what the throw site supplies.
The technical message is an operator's: a caller reads one only where a deployment turned
`features.print-details-in-error` on, and [the surface the API standard
exempts](api-standard.md#errors) from that flag is read by whoever holds the scope gating it — who
can already read the account the message names.

**A code reads `<domain>.<thing>.<condition>`**, most general first. A code with no domain is one
the framework refused rather than a rule of ours, and where it refused one part of the request, that
part is the thing: `method.unsupported`, `parameter.malformed`.

**The condition names what failed.** The status is already in the response and in the handler table.

**A `5xx` tells the caller that the server failed.** Keep the row, the key, the provider and the
step in the log, behind the flag that gates them.

**A message in the bundle follows [the apostrophe rule](i18n-standard.md#the-apostrophe-rule)**,
which holds in every bundle.

## What this standard does not cover

**Retryability as a wire signal, but for one answer.** The status is the only signal, and no
header says how long to wait, except on `temporarily_unavailable`: a request the database's circuit
breaker cut is answered `503` with a `Retry-After`, because the server knows when it will next try
the database — see [logging](../design/logging.md#a-request-that-needs-the-database-while-it-is-not-called).

**A generic description that varies by status.** A failure with nothing of its own to say falls back
to one sentence, and `description.bad_request` holds the same sentence as
`description.internal_server_error`. Branching them apart would also not reach the reader this is
for: a failed interactive flow session persists the two codes and their values and no status, so the
failure the error page renders has none to branch on.

**Aggregating failures one pass did not compute together.** [A failure per
property](#a-failure-per-property) reports what a single validation refused. Two rules refusing two
different things in the same request are still two failures, and the first to throw wins — a claim
a client may not write is refused before any value is validated.

**Whether a placeholder is supplied.** The rule above is stated and nothing enforces it: the set of
codes is readable from the sources, the set of values each throw site passes is not, and a name with
no value fails silently exactly as a missing message did.

---

← [How the code is written](index.md)
