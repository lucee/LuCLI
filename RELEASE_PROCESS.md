# LuCLI Release Process
This document describes how snapshots and releases are created. It follows the same pattern as the Lucee extensions:
every push to `main` publishes a snapshot automatically, and a release is a manual run of the `Release` workflow.

## Overview
- `main` always carries a development version `X.Y.Z.N-SNAPSHOT` in `pom.xml`: `X.Y.Z` is the upcoming release, `N` the build number (the same scheme as the Lucee extensions).
- Every push to `main` runs the `Snapshot` workflow (`.github/workflows/snapshot.yml`): it deploys the current snapshot and then commits the next build number to `main`.
- A release is made with `Actions > Release > Run workflow` (`.github/workflows/release.yml`), as a final or as a release candidate (`X.Y.Z-RC<n>`). After the tag is published, that workflow commits the next development version and pushes it to the branch it ran on.
- LuCLI is not published to Maven Central.

## Versioning Policy
Releases use `MAJOR.MINOR.PATCH`. Development versions are `MAJOR.MINOR.PATCH.BUILD-SNAPSHOT`.

- **Patch** (`x.y.Z`): bug fixes, docs, CI/tooling changes, and low-risk improvements.
- **Minor** (`x.Y.0`): new features or user-visible behavior additions.
- **Major** (`X.0.0`): breaking changes (removed/renamed commands, incompatible config/output changes, or runtime requirement changes).

When in doubt: if users/scripts should not need changes, use **patch**; if behavior/features expand in user-facing ways, use **minor**; if users/scripts must change, use **major**.
`./scripts/release.sh suggest-bump` suggests one from the entries under `## Unreleased` in `CHANGELOG.md` and from any files in `changelog.d/`.

## Changelog
Every user-facing change adds a file under `changelog.d/` (`<slug>.<type>.md`). Pull requests must not edit `CHANGELOG.md`. The Release workflow assembles the fragments (together with any bullets already under `## Unreleased`) into the section of the released version and deletes the fragment files. A release candidate does not: it keeps them and builds its release notes from them. Snapshot publishes do not assemble fragments and do not edit `CHANGELOG.md`. See [changelog.d/README.md](changelog.d/README.md).

## Snapshots (every push to main)
The `Snapshot` workflow runs CI (`ci.yml`, without macOS so a runner shortage cannot block the publish) and, when it is green, publishes a build of the tip of `main`:

| Where | What |
| --- | --- |
| Version | the `X.Y.Z.N-SNAPSHOT` in `pom.xml`, for example `0.7.0.2-SNAPSHOT`; `lucli --version` shows it |
| GitHub | the rolling `snapshot` prerelease, always the latest build of `main` (`lucli-snapshot-linux`, `-macos`, `.exe`, `.jar`, plus the same files with the short commit id) |
| R2 | every snapshot under `<prefix>/<version>/` (plus `<prefix>/latest/`), default prefix `lucli/snapshots/`. A lifecycle rule on that prefix deletes objects after **30 days**. Snapshots are not uploaded to S3. |
| Docker | `<DOCKER_IMAGE>:snapshot` and `<DOCKER_IMAGE>:<version>` |

After a successful publish a second job commits `Set version to X.Y.Z.(N+1)-SNAPSHOT` to `main`, so the next push is a new version. There is no loop: the bump is pushed with `GITHUB_TOKEN` (which starts no workflow run) as `github-actions[bot]`, and runs started by that bot or by a `Set version to` commit are skipped anyway. The build is the tip of `main`; runs are queued one at a time, so a queued run builds the version the run before it bumped to and a version is never published twice. A manual run of the workflow republishes the current snapshot without bumping.

The MainBranch ruleset must list the **GitHub Actions** app as a bypass actor, or those bump pushes are rejected. The GitHub Actions app id is `15368`; pushes appear as `github-actions[bot]`.

Releases never use the R2 snapshot prefix (and the prefix must end in `snapshots/`, the workflow refuses anything else), so the expiry can never hit a release.

## Releases (manual workflow)
Run `Release` from `main` or from the release branch named after the version (`1.0.0` for 1.0.0 and its RCs) with:

- `version`: the release version `X.Y.Z` (required, without an RC suffix)
- `qualifier`: `final` (default) publishes `X.Y.Z`; `RC` publishes `X.Y.Z-RC<n>`
- `rc_number`: the number `n` of `X.Y.Z-RC<n>` (required for `RC`, ignored for `final`)
- `next_version`: the next development version `X.Y.Z` (optional; a final defaults to release version + 1 patch and becomes `X.Y.Z.1-SNAPSHOT`; an RC defaults to putting back the version the branch had before the run)
- `dry_run`: build and run JReleaser with `--dry-run`, without tag, release, push or commit (may run from any branch)

The workflow:
1. validates the version (`X.Y.Z`, RC number, run on `main` or on branch `X.Y.Z`, no tag `vVERSION` or GitHub release yet, something to release: a `changelog.d` fragment, an Unreleased bullet, or an existing `## X.Y.Z` section) and runs the full CI
2. commits `Release VERSION` locally (`pom.xml` = `VERSION`). A final also assembles the changelog fragments and moves the `## Unreleased` entries to `## X.Y.Z`; an RC leaves `CHANGELOG.md` and the fragments as they are
3. builds the jar, launchers, Windows exe, `.deb` and checksums, and checks that the jar reports `VERSION`
4. tags `vVERSION` on that commit and runs JReleaser: for a final the GitHub Release, the Homebrew formula and the Scoop manifest; for an RC only a GitHub pre-release (not marked latest, notes built from the changelog fragments)
5. pushes the Docker image: `VERSION` and `latest` for a final, only `X.Y.Z-RC<n>` for an RC
6. commits the next version and pushes it, together with the release commit, to the branch the run started on (as `github-actions[bot]`, with `GITHUB_TOKEN`). If that branch moved during the run, the next version (and for a final the changelog assemble/move) is re-applied on top of the new tip (the tag stays on the release commit). This needs the GitHub Actions bypass on the ruleset of that branch.

| | final `X.Y.Z` | RC `X.Y.Z-RC<n>` |
| --- | --- | --- |
| Tag | `vX.Y.Z` | `vX.Y.Z-RC<n>` |
| GitHub Release | release, marked latest | pre-release, never latest |
| Homebrew, Scoop | yes | no |
| Docker | `X.Y.Z` and `latest` | `X.Y.Z-RC<n>` only |
| Changelog | fragments assembled into `CHANGELOG.md` and deleted | untouched, release notes are generated from the fragments |
| Maven Central | never | never (the run fails if the JReleaser config gets a deploy section) |
| Installer | `LUCLI_VERSION=X.Y.Z` | `LUCLI_VERSION=X.Y.Z-RC<n>` (`latest` never resolves to an RC) |

A release branch is created from `main` before the RC (`git push origin main:1.0.0`); afterwards `main` moves on to the next development version. The final is released from the same branch, which keeps the fragments an RC left in place; merge the branch back into `main` afterwards so `main` no longer carries those fragments.

A failed run can be started again with the same version as long as no tag `vVERSION` exists. If it failed after the tag was pushed, delete the tag (and any partial GitHub Release) first.

## Settings
Repository (or organization) settings used by the workflows:

| Name | Kind | Used for |
| --- | --- | --- |
| `R2_ENDPOINT`, `R2_BUCKET` | variables | Cloudflare R2 snapshot upload (the same names the other Lucee repos use) |
| `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` | secrets | R2 snapshot upload |
| `LUCLI_R2_SNAPSHOT_PREFIX` | variable, optional | R2 prefix of the snapshots, default `lucli/snapshots/` |
| `DOCKERHUB_USERNAME`, `DOCKERHUB_TOKEN` | secrets | Docker push |
| `DOCKER_IMAGE` | variable, optional | Docker image, default `markdrew/lucli` |
| `JRELEASER_GITHUB_TOKEN` (or `HOMEBREW_TAP_TOKEN`) | secret | Fallback token for the Homebrew tap and Scoop bucket repositories (a final only). The GitHub Release itself is published with `GITHUB_TOKEN` |
| `JRELEASER_HOMEBREW_GITHUB_TOKEN`, `JRELEASER_SCOOP_GITHUB_TOKEN` | secrets, optional | separate tokens for the tap and the bucket |
| `HOMEBREW_TAP_OWNER`, `HOMEBREW_TAP_REPO` | variables, optional | Homebrew tap, default `cybersonic/homebrew-tap` |
| `SCOOP_BUCKET_OWNER`, `SCOOP_BUCKET_REPO` | variables, optional | Scoop bucket, default `cybersonic/scoop-bucket` |

R2 not configured at all: the snapshot workflow skips the R2 upload with a warning. Configured only partly: it fails.

## Helper script
```bash
./scripts/release.sh status
./scripts/release.sh suggest-bump
./scripts/release.sh next-snapshot-version 0.7.0     # 0.7.1.1-SNAPSHOT
./scripts/release.sh bump-snapshot-version 0.7.0.1-SNAPSHOT   # 0.7.0.2-SNAPSHOT
./scripts/release.sh set-version <version>           # used by the workflows
./scripts/release.sh changelog-release <version>     # used by the workflow (assembles changelog.d fragments, then moves ## Unreleased)
./scripts/release.sh prerelease-notes <version> <file>   # used by the workflow for an RC (release notes from the fragments, nothing consumed)
./scripts/build-artifacts.sh <version> [--deb]       # the build the workflows use
```

## Troubleshooting
- Release refused with "already exists": a tag `vX.Y.Z` or GitHub Release for that version exists, pick another version.
- Release refused with "nothing to release": there are no `changelog.d` fragments, `## Unreleased` in `CHANGELOG.md` has no bullets, and there is no `## X.Y.Z` section.
- Snapshot red on `R2 is partly configured`: set all four R2 settings, or none.
- Snapshot or release bump push rejected by the MainBranch ruleset: add the **GitHub Actions** app (id `15368`) as a bypass actor. Pushes appear as `github-actions[bot]`.
- `APT Install Smoke` only checks an already published apt repository; it is skipped while `https://lucli.dev/apt/gpg.key` is not available and never blocks a snapshot or a release.
- Build failure: run `mvn test` locally and check the workflow logs.
