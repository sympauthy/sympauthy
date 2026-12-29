# CLAUDE.md

Guidance for Claude Code (claude.ai/code) when working in this repository.

## What this is

SympAuthy is a self-hosted OAuth2 and OpenID Connect authorization server: it owns the accounts a
set of applications share, issues the tokens they trust, and serves the interactive flow a person
signs in through. Kotlin and Micronaut, coroutines throughout, R2DBC against PostgreSQL **and** H2,
compiled to a GraalVM native image.

**`docs/` is the authority** (start at [`docs/index.md`](docs/index.md)), and it is in two halves:
[`docs/design/`](docs/design/index.md) describes each part of the server, and
[`docs/standards/`](docs/standards/index.md) holds the rules a change is held to. Read the document
governing a change before the code it governs, and put a new design decision there before or
alongside its code. `docs/release-notes/` is neither half: a version's notes, written by a person
and by the release ([`docs/design/releasing.md`](docs/design/releasing.md)). The standards are
symlinked into `.claude/rules/`, each loaded when a file it governs is read, so a rule one of them
states is not restated here — it would be a second copy, and the copy that drifts.

**A bug fix is not a design decision.** It brings the code back to what `docs/` or a specification
already says, so it adds no design FAQ entry and no sentence to a design document. What it weighed
on the way, and what it changes for a caller, is its pull request's to say.

**Rules, not inventory.** What exists is answered by the package tree, `git log` and `docs/`. What
belongs here is what no symlinked standard carries: how the project is run, and the shape of the
system the design documentation in `docs/design/` holds. Never a status report.

**Treat an absence as a decision, not an oversight.** Every standard ends with what it deliberately
does not cover. If you end a deferral, say there why.

## Commands

```sh
./gradlew test                   # unit tests; the repository ones start a PostgreSQL container
./gradlew compileKotlin          # compile only
./gradlew build                  # compile, test, package
./gradlew nativeCompile          # the production artifact; slow
./gradlew detekt                 # static analysis; `test` skips it, CI does not
./gradlew detektAutoCorrect      # fixes what detekt can (the import order), then analyses the rest

MICRONAUT_CONFIG_FILES=$(pwd)/config/application.yml \
  MICRONAUT_ENVIRONMENTS=default,admin ./gradlew :server:run

./gradlew test --tests 'com.sympauthy.business.scope.ScopeManagerTest'
```

Integration tests never run in `build`/`check`/`test`. They point at an image tag, not at your
source, so **rebuild the image after every code change**:

```sh
./gradlew :server:dockerBuild
export GITHUB_ACTOR=$(gh api user --jq .login) GITHUB_TOKEN=$(gh auth token)
./gradlew :integration-tests:integrationTest -Dsympauthy.image=server:latest
```

Full setup is `docs/design/running-locally.md`.

## Issues

**A milestone is named by the version it releases, in full: `X.Y.Z`**, the tag `vX.Y.Z` without its
`v` — `0.6.0`, never `0.6`. `Future` holds what no release is planned for yet; it is not a version.

## Pull requests

**A pull request is merged by squash, and leaves no branch behind**: `gh pr merge <n> --squash
--delete-branch`, then delete the local branch, check out `main` and pull it. From a worktree, `gh`
fails its local cleanup because `main` is checked out in the main clone: the merge has still landed,
so confirm it with `gh pr view <n> --json state`, delete the remote branch with
`git push origin --delete <branch>`, remove the worktree and its branch, and pull `main` in the main
clone.

## Documentation

**A change an operator or an integrator can observe is documented in
`sympauthy/sympauthy.github.io`, on the branch of the version it ships in: `sympauthy/X.Y.Z`**, named
like the issue's milestone. The site's `main` documents the released version and is deployed on
every push, so a documentation pull request for a change not yet released targets that branch —
created from the site's `main` when it does not exist yet — and its documentation issue goes in the
milestone of the same name there. Only a correction to what is already released targets `main`.

**Once a release is published, its branch is merged into the site's `main`**, by a merge commit, so
the pages of the version go live with it. [Publishing](https://github.com/sympauthy/sympauthy.github.io/blob/main/docs/design/publishing.md)
says how each step is done.

## Architecture — `docs/design/architecture.md`, `docs/standards/code-organization-standard.md`

- **`api`** — HTTP boundary, a package per surface: `oauth2`, `openid`, `client`, `user`, `flow`,
  `admin`.
- **`business`** — laid out by concept, each package holding its managers (use cases + transaction
  boundary), models and entity mappers together: no package is named for a role.
- **`data`** — R2DBC entities and repositories, with a PostgreSQL and an H2 twin for each.
- **`config`** — properties → parser → validator → factory → model.
- **`security`** — the authentications and the token validator.
- **`platform`** — what every layer rests on and no audience sees: the lock, the queue, health,
  telemetry, the log, the database wiring, the request filters, the mail mechanism.

**Every API surface is gated differently**: `/api/oauth2` and `/api/openid` by the protocol's own
rules, `/api/v1/flow` by `ROLE_STATE`, `/api/v1/client` by a client scope — except its claim
routes, which any client token reaches and each claim's ACL decides — `/api/v1/user` by an access
token issued for a person, each claim's ACL deciding what it reads and writes, `/api/v1/admin` by an
admin scope. A surface carries a version only where the contract is ours to break — the protocol
prefixes are named by their specifications and are not versioned.

**A model per layer, translated at every boundary.** A manager never returns an entity.

**Dependency rules**: `api` never imports `data`; `business` never imports `api` *except* the OAuth2
exception carve-out and the `/branding` path a mail links to; `data` imports neither.
