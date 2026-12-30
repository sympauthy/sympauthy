# Releasing

How a version of SympAuthy is released: the versions the project supports, how a release is
started, what one run checks and writes in `sympauthy`, `sympauthy-flow` and `sympauthy-admin`, how
a version's notes are prepared ahead of it, and what to do with a run that fails. The run is
`.github/workflows/release.yml`, and the steps of it that are more than a command are
`.github/scripts/release.py`.

## Which versions are supported

**Before 1.0, the project patches no version but the latest: a defect is fixed in the next
release.** There is no long-term support, and no fix is carried back to an older version.

**Every release, patch or not, is therefore cut from `main`, and no release branch is kept.** A
branch kept for a version's patches would never receive one. The run refuses any branch but `main`.

**Every release moves the Docker image's `latest` tag.** With every release cut from `main`, the
latest release is always the newest version.

## What one release covers

**One run releases the server and, when whoever starts it asks, `sympauthy-flow` and
`sympauthy-admin`.** The three repositories are versioned independently. The server embeds the
other two, so its release is the one an operator installs. A repository whose version is left blank
is not released, and the server embeds that repository's latest version. Whoever starts the run
decides which repositories to release; the run does not look at whether one changed.

**A repository's versions are its tags `vX.Y.Z`.** Any other tag, such as the server's `nightly`, is
not one. Its latest version is the highest of those tags, and its previous version, for the notes,
is the highest below the one being released.

## Starting a release

**Start the Release workflow by hand in `sympauthy`, on `main`**, from the Actions tab or with the
command line:

```sh
gh workflow run release.yml --repo sympauthy/sympauthy --ref main \
  -f server-version=0.5.1 -f flow-version= -f admin-version=
```

| Input | Accepts | Default |
| --- | --- | --- |
| `server-version` | a version `X.Y.Z` | none; required |
| `flow-version` | a version `X.Y.Z`, or blank | blank: `sympauthy-flow` is not released |
| `admin-version` | a version `X.Y.Z`, or blank | blank: `sympauthy-admin` is not released |

**One release runs at a time.** A release started while another is running waits for it to end, and
then runs its checks against what that one left on `main`. GitHub keeps one run waiting, not a
queue: a third started meanwhile cancels the one waiting.

### What the run checks before it writes anything

- that it runs on `main`;
- that each version given is a version `X.Y.Z`, higher than its repository's latest version, and not
  yet a tag of its repository;
- that `sympauthy` has no GitHub release for the server's version;
- that a repository left blank has a version to embed;
- that a repository being released for the first time, with no version before it, has its notes
  file written on `main`;
- that, when the server's version requested differs from the one its code declares and that one is
  not released, no migration is named with the version the code declares;
- that, for `sympauthy-flow` and `sympauthy-admin` when they are released, [the GitHub
  App](#the-github-app) gives a token that writes to the repository.

**The run reports every check that fails, naming the repository, and stops before any repository is
changed.** The failures are in the job's log and in the run's summary.

## What the run writes

### The release commit

**At the start of the run, each repository being released is brought to the version requested and
given its notes.** The version is the one the server's `build.gradle.kts` declares, and the one
`sympauthy-flow` and `sympauthy-admin` declare in their `package.json`. The change and the notes
file are pushed to `main` as one commit, the release commit, which is the commit built, tested and
tagged: the tag carries the version it names and the notes it published.

**Where neither changes, no commit is made**, and the head of `main` the checks read is the commit
built, tested and tagged. **Where `main` has moved since the checks read it, it refuses the release
commit**, and the run fails before building; start it again.

**A release commit pushed to `sympauthy-flow` or `sympauthy-admin` runs that repository's own
workflow on `main`** — the flow's tests, the admin console's lint and build. It does not hold the
release. One pushed to `sympauthy` runs no workflow, since the token a workflow receives starts
none; the release runs the server's tests itself.

### The builds, before anything is published

**The release commits are built and tested before anything else is written**, because a tag and an
image are what an operator installs, and neither can be taken back once pulled. The server is built
with the flow and the admin console of their release commits, or of their latest version's tag where
none is being released: the server's unit tests, the native binaries for Linux on x64 and arm64,
the integration tests against the Linux x64 binary, the OpenAPI document, and the Docker image for
amd64 and arm64 built from those binaries, which is kept as an artifact of the run and pushed
nowhere. Any of them failing stops the release.

### Publishing

**Only once everything is built and tested does the run publish, in this order:**

1. it tags each release commit `vX.Y.Z`;
2. it publishes the GitHub release on `sympauthy`;
3. it pushes the Docker image `ghcr.io/sympauthy/sympauthy` as `X.Y.Z` and `latest`;
4. it moves each repository released to its next patch.

**Publishing the GitHub release is what marks the version released**, and from then on its
migrations are no longer edited in place ([the database
standard](../standards/database-standard.md#migrations)). It comes before the image, so no image is
pulled of a version whose migrations are still open.

**The GitHub release `vX.Y.Z` is titled `SympAuthy X.Y.Z`, and is the release of all three
repositories.** It carries the server's notes; for `sympauthy-flow` and `sympauthy-admin`, the
version the server embeds, and their notes when this run released it; the native binaries with
their platforms; the OpenAPI document, with a link to it; and the Docker image's `docker pull` line.

### The version in the code is always the next one to release

**At the end of the run, each repository released moves to its next patch: 0.5.0 becomes 0.5.1.**
The nightly built afterwards reports a version that has not been released, rather than the one that
has. The commit changes the version alone, starts no test run, and is made on `main` as it stands at
the end of the run, only where `main` still declares the version released: a version raised by hand
in the meantime is left as it is.

**Whoever plans a minor or a major raises the version on `main` by hand before its first migration
is written.** A migration is named with the server version the change ships in ([the database
standard](../standards/database-standard.md#migrations)), which is the version the code declares
when it is written. After 0.5.0 the code declares 0.5.1, so a migration written next is named 0.5.1;
released as 0.6.0, it would ship under a version it does not belong to. The run never renames a
migration, so it refuses a server version other than the code's once a migration carries the
code's, unless the code's is already released and its migrations frozen under it. Without such a
migration, it brings the code to the version requested.

## A version's notes

**Each repository holds `docs/release-notes/X.Y.Z.md` for each version it released.** The notes stay
with the code they describe, and read the same whether they are opened in the repository or in the
GitHub release. The folder is neither half of `docs/`, and no documentation standard governs it: a
notes file is written by a person and by the release.

**A notes file may be written by hand before its release, to carry what the generated list cannot**:
an upgrade step, a change of default, a summary of a large version. Write it on `main` as
`docs/release-notes/X.Y.Z.md` before starting the run. The run keeps what is in the file and adds
its own sections below it, between two HTML comments that set them apart and that the GitHub release
leaves out. A run started again replaces only what is between them; edit above them.

**A repository's first release is written by hand.** With no previous version there is no range to
list pull requests from, so the run generates nothing and the file holds only what a person wrote.
The run refuses a first release whose file is not written.

### What the run generates

**Under Changes, each pull request merged since the previous version, except Renovate's, is listed
by its title, linked to it.** The project titles its pull requests as declarative sentences saying
what is true once they are merged, so they read as release notes already. They are grouped by the
labels of the issues each closes: under Features when one of them is labelled `feature`, otherwise
under Fixes when one is labelled `bug`, otherwise under Other, which takes an issue labelled
`enhancement` and a pull request that closes no issue.

**Renovate's pull requests are listed under Dependencies only, each dependency once, at the last
version merged.** One dependency is often bumped several times between two versions, and only the
version it ends at matters to an operator. A title `Update <subject> to <version>` — a version or a
range, read past a `chore(deps):` prefix, a `(major)` suffix and a `- autoclosed` or `- abandoned`
Renovate added — is grouped with the others of its subject, and the last merged gives the line
`<subject> → <version>`. Any other title Renovate gives — a group update, a pin, a digest, a
replacement, lock file maintenance, a `[SECURITY]` update — is listed as it stands, once per title.

**A section with nothing to list is left out.** A repository with nothing merged since its previous
version has notes holding only what a person wrote, and otherwise a line saying nothing changed.

## When a run fails

### Before publishing

**A run that fails before publishing leaves its release commits on `main`, untagged; start it again
with the same versions.** The checks still pass, since no tag was pushed. The versions already
match, so no new commit is made for them, and the generated sections are replaced rather than added
twice.

**Start a new run; do not re-run the failed one's jobs.** A job run again reuses what the checks
read when the run began, so once a release commit is on `main`, its push is refused every time.

**A run started again with other versions leaves the abandoned version's notes file on `main`.**
Remove it in a pull request; the version in the code is brought to the new one by the run.

### Once publishing has begun

**A run that fails once publishing has begun is finished by hand**, from the step it stopped at, in
the order above. The run's artifacts hold what it built: download them with
`gh run download <run id> --repo sympauthy/sympauthy`.

1. **Tagging.** Tag each release commit the run's *Write the release commits* job pushed — or, for a
   repository whose version already matched, the head of `main` its *Check the release* job read —
   with `gh api repos/sympauthy/<repository>/git/refs -f ref=refs/tags/vX.Y.Z -f sha=<commit>`.
2. **The GitHub release.** Build its body from the `release-notes` artifact with
   `python3 .github/scripts/release.py body` and create it with `gh release create vX.Y.Z
   --verify-tag --title "SympAuthy X.Y.Z" --notes-file <body>`, attaching every `sympauthy-*` file
   of the binary and OpenAPI artifacts.
3. **The image.** For each platform, `docker load` the `docker-image-<platform>` artifact and
   `docker push ghcr.io/sympauthy/sympauthy:X.Y.Z-<platform>`; then create `X.Y.Z` and `latest`
   over both with `docker buildx imagetools create`.
4. **The next patch.** Raise the version on `main` of each repository released to the next patch,
   in a pull request.

## The GitHub App

**The run writes to `sympauthy-flow` and `sympauthy-admin` through a GitHub App installed on the
`sympauthy` organization.** The token a workflow receives writes only to the repository it runs in;
the App's is scoped to the repositories it is installed on, and belongs to no person. What the run
writes to `sympauthy` itself goes through the token the workflow receives, so a release of the
server alone does not need the App. An App's token lasts one hour, less than a release takes, so
each job writing to another repository creates its own.

**Creating it**, once, by an owner of the organization:

1. In the organization's settings, under Developer settings, create a GitHub App. Its webhook is
   turned off; it may be installed only on this account.
2. Give it read and write access to repository **Contents**, and nothing else beyond the Metadata
   every App reads.
3. Generate a private key, and note the App's ID.
4. Install it on the organization, for `sympauthy-flow` and `sympauthy-admin` only.
5. In `sympauthy`'s Actions settings, store the ID as the variable `RELEASE_APP_ID`, and the private
   key's file as the secret `RELEASE_APP_PRIVATE_KEY`.

**A missing or wrong ID or key, or an App that cannot write to a repository being released, is one
of the checks the run reports** before writing anything.

## What this leaves open

**The Helm chart.** `sympauthy-helm` is released on its own, and this run does not move it.

**Support after 1.0.** Which versions are patched once there is a 1.0 is not decided, and nothing
here keeps a release branch for it.

**A macOS binary.** A release ships native binaries for Linux alone, the ones its Docker image is
built from. GitHub's free arm64 macOS runner is too small for a native-image build, which spends
most of its time collecting garbage until it is aborted, and the nightly had already stopped
building macOS on it; without arm64, a macOS binary would serve Intel Macs alone. One would come
back on a runner large enough to build it, a paid one, which the project does not pay for today. On
macOS, SympAuthy runs from the Docker image.

**A protected `main`.** No repository protects `main` today, so the run pushes to it directly. A
rule protecting it would have to let the run's token and the App through.

---

← [How the system works](index.md)
