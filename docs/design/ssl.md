# SSL

Where TLS ends, whether the server answers HTTPS itself, the certificate it answers with, and how a
renewed certificate reaches it while it runs. TLS ends at the server, at the deployment's proxy, or
nowhere, and the configuration says which. [RFC 9700
§4.13](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.13) requires the link from a proxy that
ends TLS to the authorization server to be protected against eavesdropping, injection and replay,
and in Kubernetes that link crosses the cluster network: with TLS at the server, a proxy re-encrypts
to it, checking its certificate, or passes TLS through untouched.

The keys are spelled `ssl` after Micronaut's own, and the protocol they turn on is TLS.

## The configuration says where TLS ends

**`server.ssl.termination` names where TLS ends, and three values cover every deployment.**
`server` is a server answering HTTPS itself; `proxy` is a server behind a proxy that ends TLS and
forwards plain HTTP; `none` is a server nobody reaches over TLS, run on a developer's machine, in
Docker Compose on one machine or by the Testcontainers module. A deployment ending TLS at its proxy
writes that down, so the startup log can name it and no deployment answers plain HTTP without having
chosen to — see [the design FAQ](design-faq.md#how-does-a-deployment-say-where-tls-ends).

**Every deployment writes it, and no value is shipped.** Where TLS ends is a fact of the
deployment's network that the server cannot know, so a shipped value would be the server guessing it
for every deployment that forgot — see [the design
FAQ](design-faq.md#is-where-tls-ends-shipped-as-a-default). A deployment that writes none is refused
with `config.missing`.

**The key alone chooses the scheme.** The certificate's keys only supply what `server` serves; they
turn nothing on — see [the design FAQ](design-faq.md#does-writing-a-certificate-turn-https-on).

**A refused `server.ssl.termination`, missing or holding another word, is read as `server`.** The
server answers, and its other keys are checked, as under `server`: it is the value that answers
nothing in the clear, as Keycloak's production mode refuses plain HTTP unless `http-enabled` is set.

**The ready banner names it**: TLS ends at the server, at a proxy, or nowhere. An operator reading
the startup log knows which without opening the configuration.

## The server answers one scheme, on its port

**Under `server`, the server answers HTTPS, and only HTTPS, on `micronaut.server.port`; under
`proxy` and `none`, plain HTTP on that port.** A request in plain HTTP to a server answering HTTPS
gets no HTTP answer. The port is the one deployments write today, 8080 by default, so the image, the
probes and a proxy's upstream keep it whichever scheme is answered, and only the scheme changes.
Plain HTTP is never answered beside HTTPS: the key names one place where TLS ends — see [the design
FAQ](design-faq.md#is-plain-http-kept-answering-beside-https).

**The URLs the server hands out do not change.** Every one is built from `urls.root`, never from the
request, so whether a request reached the server over TLS changes none of them.

## The certificate's keys follow where TLS ends

**Under `server`, `server.ssl.certificate-path` and `server.ssl.key-path` are required, and so is
`server.ssl.refresh-interval`.** A path missing is refused with `config.missing`, as is the interval
where a deployment runs without the `default` environment that ships it. An interval the deployment
writes is checked whether or not a path is written, since it is the one the certificate will be read
again by.

**Under `proxy` and `none`, each of the certificate's keys a deployment writes in its own files is
refused as unnecessary**, against the key written, under a code of its own such as
`config.server.ssl.certificate_path.unnecessary`. Plain HTTP is answered whatever they name, so that
code is the only one each of them gets: the files are
not read, and no key beside them is reported missing. The interval the `default` environment ships
is accepted, as [a line it ships always
is](../standards/config-layer-code-standard.md#the-artifacts-of-a-configuration-domain).

## An `http` root URL or issuer is accepted only when TLS ends nowhere

**Under `server` and `proxy`, `urls.root` must be an `https` URL, and so must `auth.issuer`.**
[OAuth 2.1 §1.5](https://datatracker.ietf.org/doc/html/draft-ietf-oauth-v2-1#section-1.5) has
protocol URLs not use the `http` scheme, and [OpenID Connect Core
§16.17](https://openid.net/specs/openid-connect-core-1_0.html#TLSRequirements) requires TLS wherever
tokens or credentials travel, so the refusal holds whatever the host: there is no exemption for a
local one. An `http` root is refused with `config.urls.root_not_https`, an `http` issuer with
`config.auth.issuer_not_https`, each naming the value refused.

**Under `none`, both may be `http` or `https`.** A setup on one machine reaches the server at
`http://localhost`, and the deployment has said nobody reaches it over TLS. That departs from OAuth
2.1 §1.5 and [OpenID Connect Core
§2](https://openid.net/specs/openid-connect-core-1_0.html#IDToken), which ask for `https`, and is
the value written for a setup on one machine or a test: no client in production reaches a server
without TLS.

**An issuer is an `http` or `https` URL naming a host, whatever the value**, as `urls.root` is. One
that is no such URL, such as `sympauthy` or `ftp://auth.example.com`, is refused with
`config.invalid_url`, and only that: OpenID Connect Core §2 makes the issuer a URL, and its scheme
cannot be checked otherwise — see [the design
FAQ](design-faq.md#is-an-issuer-that-is-no-url-accepted). The issuer is kept as written, which is
what a token carries.

**The issuer and `urls.root` stay independent.** Neither has to share the other's scheme or host —
see [the design FAQ](design-faq.md#is-the-issuer-held-to-the-scheme-and-host-of-urlsroot).

**A receiver declaring `shared-signals` still refuses an `http` root or issuer under `none`.** That
refusal is [Shared Signals'](shared-signals.md) own, and holds whatever TLS ends at.

## The certificate and its key are PEM files

**`server.ssl.certificate-path` names the certificate followed by the intermediate certificates of
its chain, and `server.ssl.key-path` its private key, each a PEM file.** cert-manager writes a
Kubernetes Secret in PEM, so a deployment mounts the Secret and names its `tls.crt` and `tls.key`.
Keycloak, Ory and ZITADEL serve TLS from PEM too.

**The key is an unencrypted RSA key of 2048 bits or more, or an unencrypted ECDSA key on P-256,
P-384 or P-521, in every encoding cert-manager writes**: PKCS#1 for RSA and SEC 1 for ECDSA, which is
its default, or PKCS#8. Those are the keys cert-manager issues. A smaller key or another curve would
pass a check of the file and then fail every handshake, so it is refused. A key of another
algorithm is refused too, Ed25519 included: under TLS passthrough a browser is the TLS client, and
no browser accepts an Ed25519 certificate.

**The certificate file holds the chain in order**: each certificate followed by the one that issued
it, and none of them twice, as the TLS engine holds it. A chain in another order is refused, since
it would pass every other check and then fail when the server put it in service.

**The key file holds one private key.** Any other block beside it — the `EC PARAMETERS` block
`openssl ecparam` writes, a certificate — is ignored, and a file holding two private keys is refused,
since nothing says which to serve.

**The paths are SympAuthy's own keys, so a mistake in them is reported as every other mistake in
the configuration is.** Micronaut's own `micronaut.server.ssl` keys would read the files only when
the listener binds, and end the process on a missing one before readiness could say anything — see
[the design FAQ](design-faq.md#does-a-deployment-configure-tls-with-micronauts-own-keys).

## A file the server cannot serve

**At startup, a file that is missing, cannot be read, does not hold what its key names, or a key
that is not the certificate's is a configuration error.** It is reported with the configuration's
other errors and takes readiness down, as [every configuration error
does](../standards/config-layer-code-standard.md#configuration-errors-take-readiness-down). So is
a path missing, the other written or not: neither file serves TLS alone.

**While TLS ends at the server and the server cannot serve the configured pair, it answers HTTPS
with a certificate it signed itself at startup**, whether a path is refused or neither is written.
A Kubernetes probe over HTTPS does not check the certificate, so it reaches `/health` and reads the
server unready; a proxy that checks it sends the server no traffic; and the operator reads every
error in the startup log at once. Plain HTTP is not answered in its place,
since that would send in the clear what the deployment configured TLS to protect — see [the design
FAQ](design-faq.md#what-does-the-server-answer-while-its-certificate-cannot-be-served).

**Where both files pass and the configuration is refused for another reason, the configured
certificate is served**, and readiness is down for that other reason.

**While the configuration is refused, the files are not read again, whatever it is refused for.**
The reload is work the server repeats, and [repeated work asks readiness before it
runs](../standards/config-layer-code-standard.md#configuration-errors-take-readiness-down) and
says once in the log that it did not run. A restart with corrected files fixes a refused
configuration, as it fixes every other — see [the design
FAQ](design-faq.md#are-the-certificate-files-read-again-while-the-configuration-is-refused).

## A renewed certificate is served without a restart

**While the configuration is valid, the server reads both files again every
`server.ssl.refresh-interval`, and serves new connections with what it read.** A connection already
open keeps the certificate it was opened with, so a proxy holding connections to the server loses
none of them. cert-manager renews a certificate every few weeks or days, and a restart for each
renewal would cost the deployment its availability.

**The files are read on a period rather than watched.** The kubelet updates a mounted Secret by
writing a new timestamped directory and swapping the `..data` link both files are reached through,
so the files the server names never change themselves, and a watcher on them sees nothing — see
[the design FAQ](design-faq.md#are-the-certificate-files-watched-or-read-on-a-period).

**The two files are read as one pair.** The certificate is read again after the key, and both are
read again where it changed in between. cert-manager issues a new key with every renewal by default,
so a swap landing between the two reads would otherwise pair the certificate being replaced with
the key replacing it, and report a renewal as a key that is not its certificate's.

**A renewal is served long before the certificate it replaces expires.** cert-manager renews a
certificate two thirds of the way through its lifetime by default, and the kubelet writes the
renewed Secret within a minute or two, so the interval only bounds how much of that margin a
renewal waits. A Secret mounted through `subPath` is never updated in the container, and the server
cannot tell it from a certificate nobody renewed.

**A reload putting a certificate of another serial number in service writes it at DEBUG, with its
expiry.** One that reads what is served writes nothing, nor does the first load at startup, so INFO
stays [the server's lifecycle](logging.md#what-an-operator-reads). A reload reading a new chain under
the same certificate puts it in service without a line.

## A reload that fails keeps the certificate served

**A reload runs the checks the startup runs, and one that fails keeps the certificate served.** The
failure is the `certificate` condition's, which degrades, writes its ERROR and recovers as [every
condition does](logging.md#when-the-server-is-not-fully-operational), and which `/health` publishes
with the impact `none`: requests are served as before, with the certificate read earlier. Readiness
is not taken down. The indicator appears once the configured certificate is served, and not while
a self-signed one is.

**The files are the one exception to the configuration not being a condition**, which
[logging](logging.md#when-the-server-is-not-fully-operational) argues.

## The TLS versions and cipher suites are the server's

**The server accepts TLS 1.3 with the three suites [RFC 8446
§9.1](https://www.rfc-editor.org/rfc/rfc8446.html#section-9.1) names, and TLS 1.2 with only the four
[RFC 9325 §4.2](https://www.rfc-editor.org/rfc/rfc9325.html#section-4.2) recommends**:
`TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256`, `TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256` and their
AES-256 counterparts. They cover a certificate with an RSA key and one with an ECDSA key. RFC 9325
is what BCP 195 holds a TLS server to, and no key changes the list — see [the design
FAQ](design-faq.md#are-the-tls-versions-and-cipher-suites-configurable).

## What implements it

**`ConfiguredServerSslBuilder` is what the listener is built from**, in `platform.ssl`: it replaces
what Micronaut builds from its own keys, puts HTTPS on `micronaut.server.port` wherever TLS ends at
the server, fixes the versions and the suites, and names the certificate provider the listener
reads.

**`ServerCertificateProvider` is that provider.** It publishes the pair read at startup, or a
self-signed one, and the listener builds the context of every new connection from what it last
published. It runs the reload, through `SslConfigParser.parseFiles` and
`SslConfigValidator.validateFiles` — the parser and the validator of the `server.ssl` domain — so the
checks a reload runs are the startup's own.

**`SslConfig` is the one domain whose disabled variant carries values.** It says where TLS ends,
`server` while the key is refused, and which pair passed its checks, whatever else was refused,
since the listener needs both while the configuration is refused. The factories of `urls` and
`auth` hand where TLS ends to their validators, which refuse an `http` root or issuer by it.

**The PEM is decoded by `Pem.kt`, and the keys built by the JDK's key factories**, so that the key
checked is the key the TLS engine signs with.

## What this document does not settle

**Redirecting plain HTTP to HTTPS** is open.

**Refusing `http` on the other URLs the configuration holds** — a flow's pages, a client's redirect
URIs, a receiver's endpoints — is open.

**An allow-list of the proxies that may send plain HTTP**, such as Hydra's
`serve.tls.allow_termination_from`, is not offered: [the security
context](security-context.md#what-is-believed-and-on-whose-word) rejects a list of addresses in the
configuration, and closing the server's port to everything but the proxy is the deployment's job.

**A port of its own for `/health`** is not offered.

**A client certificate from the proxy.** The server asks for none, and [keeping it reachable only
through its proxy](security-context.md#what-is-believed-and-on-whose-word) is the deployment's to
guarantee.

**An encrypted key, with its password, or a key of another algorithm** is not served.

**The caller's address under TLS passthrough.** The proxy can set no header there, so the address
recorded is the proxy's own unless an edge further out ends TLS; the PROXY protocol is not read.

**A warning before the certificate expires** is not given, and nothing checks that
`server.ssl.refresh-interval` is shorter than the margin cert-manager leaves.

**What Micronaut's own TLS and listener keys do when a deployment writes them** is not designed, as
[the configuration standard](../standards/config-layer-code-standard.md#what-this-standard-does-not-cover)
leaves every key a framework owns.

---

← [How the system works](index.md)
