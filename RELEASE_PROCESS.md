# LuCLI Release Process
This document describes how snapshots and releases are created. It follows the same pattern as the Lucee extensions:
every push to `main` publishes a snapshot automatically, and a release is a manual run of the `Release` workflow.

## Overview
- `main` always carries a `X.Y.Z-SNAPSHOT` version in `pom.xml`.
- Every push to `main` runs the `Snapshot` workflow (`.github/workflows/snapshot.yml`).
- A release is made with `Actions > Release > Run workflow` (`.github/workflows/release.yml`). There are no release PRs and no manual steps.
- LuCLI is not published to Maven Central.

## Versioning Policy
LuCLI uses `MAJOR.MINOR.PATCH[-SNAPSHOT]`.

- **Patch** (`x.y.Z`): bug fixes, docs, CI/tooling changes, and low-risk improvements.
- **Minor** (`x.Y.0`): new features or user-visible behavior additions.
- **Major** (`X.0.0`): breaking changes (removed/renamed commands, incompatible config/output changes, or runtime requirement changes).

When in doubt: if users/scripts should not need changes, use **patch**; if behavior/features expand in user-facing ways, use **minor**; if users/scripts must change, use **major**.
`./scripts/release.sh suggest-bump` suggests one from the entries under `## Unreleased` in `CHANGELOG.md`.

## Changelog
Every change adds a bullet under `## Unreleased` in `CHANGELOG.md`. The Release workflow moves those bullets to the section of the released version.

## Snapshots (every push to main)
The `Snapshot` workflow runs the full CI (`ci.yml`) and, when it is green, publishes a build of that commit:

| Where | What |
| --- | --- |
| Version | `<pom version without -SNAPSHOT>-SNAPSHOT_<run number>`, for example `0.7.0-SNAPSHOT_123`. It is set in the build only, nothing is committed back to `main`. `lucli --version` shows it. |
| GitHub | the rolling `snapshot` prerelease, always the latest commit on `main` (`lucli-snapshot-linux`, `-macos`, `.exe`, `.jar`, plus the same files with the short commit id) |
| R2 | every snapshot under `<prefix>/<version>/` (plus `<prefix>/latest/`), default prefix `lucli/snapshots/`. A lifecycle rule on that prefix deletes objects after **30 days**. Snapshots are not uploaded to S3. |
| Docker | `<DOCKER_IMAGE>:snapshot` and `<DOCKER_IMAGE>:<version>` |

Releases never use the R2 snapshot prefix (and the prefix must end in `snapshots/`, the workflow refuses anything else), so the expiry can never hit a release.

## Releases (manual workflow)
Run `Release` from `main` with:

- `version`: the release version `X.Y.Z` (required)
- `next_version`: the next development version `X.Y.Z` (optional, default: release version + 1 patch; `-SNAPSHOT` is added)
- `dry_run`: build and run JReleaser with `--dry-run`, without tag, release, push or commit (may run from any branch)

The workflow:
1. validates the version (`X.Y.Z`, no tag `vX.Y.Z` or GitHub release yet, something to release in `CHANGELOG.md`) and runs the full CI
2. commits `Release X.Y.Z` (`pom.xml` = `X.Y.Z`, the `## Unreleased` entries moved to `## X.Y.Z`)
3. builds the jar, launchers, Windows exe, `.deb` and checksums, and checks that the jar reports `X.Y.Z`
4. tags `vX.Y.Z` on that commit and runs JReleaser: GitHub Release, Homebrew formula, Scoop manifest
5. pushes the Docker image `X.Y.Z` and `latest`
6. commits the next `-SNAPSHOT` version to `main`. If `main` moved during the run, only the changelog move and the next version are re-applied on top of the new `main` (the tag stays on the release commit).

A failed run can be started again with the same version as long as no tag `vX.Y.Z` exists. If it failed after the tag was pushed, delete the tag (and any partial GitHub Release) first.

## Settings
Repository (or organization) settings used by the workflows:

| Name | Kind | Used for |
| --- | --- | --- |
| `R2_ENDPOINT`, `R2_BUCKET` | variables | Cloudflare R2 snapshot upload (the same names the other Lucee repos use) |
| `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` | secrets | R2 snapshot upload |
| `LUCLI_R2_SNAPSHOT_PREFIX` | variable, optional | R2 prefix of the snapshots, default `lucli/snapshots/` |
| `DOCKERHUB_USERNAME`, `DOCKERHUB_TOKEN` | secrets | Docker push |
| `DOCKER_IMAGE` | variable, optional | Docker image, default `markdrew/lucli` |
| `JRELEASER_GITHUB_TOKEN` (or `HOMEBREW_TAP_TOKEN`) | secret | GitHub Release; must also be able to write to the Homebrew tap and Scoop bucket repositories |
| `JRELEASER_HOMEBREW_GITHUB_TOKEN`, `JRELEASER_SCOOP_GITHUB_TOKEN` | secrets, optional | separate tokens for the tap and the bucket |
| `HOMEBREW_TAP_OWNER`, `HOMEBREW_TAP_REPO` | variables, optional | Homebrew tap, default `cybersonic/homebrew-tap` |
| `SCOOP_BUCKET_OWNER`, `SCOOP_BUCKET_REPO` | variables, optional | Scoop bucket, default `cybersonic/scoop-bucket` |

R2 not configured at all: the snapshot workflow skips the R2 upload with a warning. Configured only partly: it fails.
`github-actions[bot]` must be allowed to push to `main` (the commit of the next version).

## Helper script
```bash
./scripts/release.sh status
./scripts/release.sh suggest-bump
./scripts/release.sh next-snapshot-version 0.7.0     # 0.7.1-SNAPSHOT
./scripts/release.sh set-version <version>           # used by the workflows
./scripts/release.sh changelog-release <version>     # used by the workflow
./scripts/build-artifacts.sh <version> [--deb]       # the build the workflows use
```

## Troubleshooting
- Release refused with "already exists": a tag `vX.Y.Z` or GitHub Release for that version exists, pick another version.
- Release refused with "nothing to release": `## Unreleased` in `CHANGELOG.md` has no bullets and there is no `## X.Y.Z` section.
- Snapshot red on `R2 is partly configured`: set all four R2 settings, or none.
- `APT Install Smoke` only checks an already published apt repository; it is skipped while `https://lucli.dev/apt/gpg.key` is not available and never blocks a snapshot or a release.
- Build failure: run `mvn test` locally and check the workflow logs.
