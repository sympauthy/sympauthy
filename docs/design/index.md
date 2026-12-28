# How the system works

What the server is and how each of its parts works, a document per part. This is the design
documentation, written the way [the design documentation
standard](../standards/docs-design-standard.md) asks: what the part does, what a reader has to open
to change it, and why it was settled that way. The rules a change is held to are the other half —
[how the code is written](../standards/index.md).

- **[Architecture](architecture.md)** — what makes something its own API surface and which of them
  carry a version, the layers and what cuts across them, and the project layout on disk.
- **[Technology](technology.md)** — the frameworks and runtime the server is built on, and why each
  was picked.
- **[The interactive flow](interactive-flow.md)** — the types of flow a session runs, the steps a
  person goes through one page at a time, the engine sequencing them over one session, and how a
  type or a step is added.
- **[The OAuth2 authorization](oauth2-authorization.md)** — the session a client's authorization
  request starts: what the request becomes, what a person goes through for it, how it hands them
  back with a code given out once, and what that code is good for.
- **[The provisional user](provisional-user.md)** — the account a sign-up has not finished creating:
  the rows it owns, what makes them count, and what collects them when nothing ever does.
- **[The consent](consent.md)** — what a person agreed a client may be told: which clients share a
  consent and which hold one of their own, when a person is asked on the consent page, what a
  consent records of how each scope was given, and what reads it.
- **[The claims](claims.md)** — what this server knows about a person: whose a claim is, who may
  read and write one and through which credential, which audience has it, and which places this
  server publishes it in.
- **[The identifier claims](identifier-claims.md)** — what a deployment identifies a person by:
  what it may declare, what makes a value belong to one account across the set rather than within a
  claim, what a sign-up has to collect, and how a value resolves to an account — when two values
  somebody typed are one value, how a row is found by one, and which of three reads a caller wants.
- **[The grants](grants.md)** — what a client was allowed, which every token is issued under: what
  opens one and what it records, how a revocation and a lifetime reach it rather than one token,
  what an administrator sees of it, and what collects it once it is finished.
- **[Security](security.md)** — what each surface's gate does and does not protect, what a scope is
  allowed to mean, how a credential becomes an authentication, what a token carries and how it is
  checked, and when a person was last active.
- **[Cryptography](cryptography.md)** — every signature the server makes and checks: the
  algorithm each uses, the post-quantum one it offers next, the ones it refuses, and what a quantum
  computer changes.
- **[Passwords](passwords.md)** — the credential a person chooses: the form it is compared in, the
  length it is held to, where that is checked and where it is not, and how a forgotten one is reset
  from the sign-in step.
- **[Passkeys](passkeys.md)** — the credential a person's device keeps: where an account enrolls
  one beside TOTP, how it signs a person in and passes the second factor at once, what a ceremony
  with one is held to, and what removing one revokes.
- **[SSL](ssl.md)** — where TLS ends and the scheme the server answers because of it, the `https`
  a root URL and an issuer are held to, the certificate and key a deployment mounts as PEM files,
  what it answers while they cannot be served, how a renewed certificate is picked up without a
  restart or a lost connection, and the TLS versions and suites it accepts.
- **[The security context](security-context.md)** — the address, the user agent and the location a
  request is believed to carry: which proxy a deployment names, what naming one promises and what it
  does not, and how long a place somebody signs in from is kept.
- **[The audit record](audit.md)** — the record of the server's security events: which are recorded
  and which are not, the OCSF event each is written as, who it names as its actor and where it says
  the request came from, how long it is kept, how each reaches a SIEM through the collector, and how
  an administrator reads it back.
- **[Delivery](delivery.md)** — what the server promised somebody not waiting on the request: when
  an item leaves, how long it is retried against its destination, how the instances share the work,
  and what an operator sees of it.
- **[Receivers](receivers.md)** — the servers of a deployment's this server calls about a client:
  what one declares once and a client references, whose credentials and whose failure policy each
  is, and why a receiver is one dependency whichever clients it serves.
- **[Shared Signals](shared-signals.md)** — what a client's risk platform is told through OpenID
  Shared Signals: which events exist and which clients hear of each, what an event says, where it is
  pushed and for how long, and what a client reads of its stream.
- **[Mail](mail.md)** — the mails the server sends: what each commits with and how long it stays
  worth sending, what the mail server's answers mean for one, and how a mail is drawn in the brand.
- **[Branding](branding.md)** — what a deployment's sign-in pages and admin show of it: the colours,
  images and name it configures, what `/branding` answers for them, and what an image host being
  down costs.
- **[Logging](logging.md)** — what the server says about itself while it runs: what an ERROR line
  means, the dependencies `/health` reports degraded, and why only an ERROR ever makes its caller
  wait.
- **[Telemetry](telemetry.md)** — what the server exports to an OpenTelemetry collector: the
  signals that leave and the query string that never does, what an authorization server counts and
  under which attributes, the runtime metrics a native image can fill, and what the collector
  failing costs.

## Neither a design document nor a rule

The documents below describe no part of the server, and [the design documentation
standard](../standards/docs-design-standard.md) governs none of them. Each says what shapes it
instead.

- **[Design FAQ](design-faq.md)** — decisions taken once, with the options that lost. Its own
  preamble says what belongs in it and what an entry carries.
- **[Running locally](running-locally.md)** — setting the project up, running it on the JVM and as a
  native image, and running both test suites.
- **[Releasing](releasing.md)** — the versions the project supports, how one run releases the server
  with the flow and the admin console, how a version's notes are prepared, and what to do with a run
  that fails.

---

← [Documentation](../index.md)
