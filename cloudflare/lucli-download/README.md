# lucli.lucee.org

Cloudflare Worker that serves every LuCLI version from one hostname:

- Snapshots are streamed from the `lucee-artifacts` R2 bucket (the same prefix `snapshot.yml` uploads to).
- Releases are a 302 to the matching asset on [GitHub Releases](https://github.com/lucee/LuCLI/releases). If the version or file does not exist, the Worker itself returns 404 (it never redirects you to a GitHub 404 page).

This Worker is not deployed by this pull request. The custom domain, R2 binding and first deploy are done in the Cloudflare dashboard (or with Wrangler) as described below.

## URL scheme

| Path | Behaviour |
| --- | --- |
| `/` or `/index.html` | 302 to `https://lucli.dev/`. |
| `/versions` or `/versions.json` | JSON list of releases (from the GitHub API) and snapshot versions (from R2). |
| `/snapshots/<version>/<file>` | Stream that object from R2. Long cache (`immutable`, one year). |
| `/snapshots/latest/<file>` | Stream the current snapshot from R2. Short cache (60 seconds). |
| `/snapshots` and `/snapshots/<version>` | JSON listing of versions or files. |
| `/releases/<version>/<file>` | 302 to `https://github.com/lucee/LuCLI/releases/download/v<version>/<file>` when that asset exists, otherwise 404. A leading `v` in `<version>` is accepted. |
| `/releases/latest/<file>` | Resolve the latest non-prerelease via the GitHub API (cached for 5 minutes), then 302 or 404 the same way. |
| `/releases` and `/releases/<version>` | JSON listing of versions or files. |
| anything else, or POST | 404 or 405. |

Only `GET` and `HEAD` are allowed. Version strings and file names are validated strictly: no path traversal, and only the file names LuCLI actually publishes.

### Snapshot files (R2)

Under `lucli/snapshots/<version>/` (the default `R2_PREFIX`):

- `lucli-<version>-linux`
- `lucli-<version>-macos`
- `lucli-<version>.exe`
- `lucli-<version>.jar`
- `SHA256SUMS`

Under `lucli/snapshots/latest/` the same objects are stored with the version replaced by `snapshot`, plus `version.txt`:

- `lucli-snapshot-linux`, `lucli-snapshot-macos`, `lucli-snapshot.exe`, `lucli-snapshot.jar`
- `SHA256SUMS`
- `version.txt` (the snapshot version string)

Snapshot objects are removed by the 30-day lifecycle rule on that prefix. Releases are never written to R2.

### Release files (GitHub)

The names actually published on recent tags, plus a few historical and documented ones:

- `lucli`, `lucli.exe`, `lucli.jar`, `lucli.bat`
- `lucli-<version>-linux`, `lucli-<version>-macos`, `lucli-<version>.exe`, `lucli-<version>.jar`, `lucli-<version>.bat`
- `lucli-windows.zip`, `lucli-windows.zip.sha256`
- `lucli_<version>_amd64.deb`
- `checksums_sha256.txt`, `SHA256SUMS`, `RELEASE.md`

A file that is allowed by this list but is not on that particular release still returns 404.

## Local development

Requires Node 22+.

```bash
cd cloudflare/lucli-download
npm ci
npm run typecheck
npm test
npm run dry-run
npx wrangler dev          # local R2 simulator; no Cloudflare credentials needed
```

`wrangler dev` does not see the production `lucee-artifacts` bucket unless you pass `--remote` and have Wrangler credentials. Tests populate a simulated bucket.

## Deploying (Cloudflare console)

Do this once, in the same Cloudflare account that already holds the `lucee-artifacts` R2 bucket and the `lucee-website` / `lucee-maven-bridge` Workers. The `lucee.org` DNS zone is already on Cloudflare (nameservers `tara.ns.cloudflare.com` and `zeus.ns.cloudflare.com`), so `lucli.lucee.org` can be a Worker custom domain on that zone. Do not change any other `lucee.org` records (especially mail).

### 1. API token (if you deploy with Wrangler or the GitHub Action)

Create a token at [Cloudflare API tokens](https://dash.cloudflare.com/profile/api-tokens) (or reuse the token already used to deploy `lucee-website` and `lucee-maven-bridge`). Suggested scopes:

- Account — Workers Scripts: Edit
- Account — Workers R2 Storage: Read (the bucket already exists; Edit is only needed if you also manage lifecycle rules)
- Account — Account Settings: Read
- Zone (`lucee.org`) — Workers Routes: Edit
- Zone (`lucee.org`) — DNS: Edit

Note the account ID (the same one already stored as `CLOUDFLARE_ACCOUNT_ID` on `lucee/lucee-data-provider`).

### 2. Create the Worker and bind R2

Either deploy from this folder (after a Wrangler login, or with `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID` in the environment):

```bash
cd cloudflare/lucli-download
npx wrangler deploy
```

Or in the dashboard: Workers & Pages → Create → Worker, name it `lucli-download`, then Settings → Bindings → Add → R2 bucket, binding name `ARTIFACTS`, bucket `lucee-artifacts`. Then replace the generated script by deploying this folder, so the binding in `wrangler.toml` matches.

Confirm `workers.dev` is enabled for the first test (it is on in `wrangler.toml`). The URL looks like `https://lucli-download.<subdomain>.workers.dev`.

### 3. Attach `lucli.lucee.org`

In the dashboard: open the `lucli-download` Worker → Settings → Domains & Routes → Add → Custom domain → `lucli.lucee.org`. Because the zone is on this account, Cloudflare will create the hostname record. Leave every other `lucee.org` record as it is.

`wrangler.toml` already lists `lucli.lucee.org` as a custom domain, so later deploys keep the hostname attached.

### 4. GitHub Action (optional)

The workflow `.github/workflows/lucli-download.yml` always runs the tests. It deploys only from a manual `workflow_dispatch` on `main` with `deploy` ticked, and only when these secrets exist on `lucee/LuCLI` (or as organization secrets):

- `CLOUDFLARE_API_TOKEN`
- `CLOUDFLARE_ACCOUNT_ID`

If those are already organization secrets (they are used by `lucee/lucee-data-provider`), you do not need to add them again. Do not tick `deploy` until the R2 binding and a first successful dashboard/Wrangler deploy have been confirmed, or until you are ready for this workflow to be the deploy path.

## Test checklist

Replace `ORIGIN` with the `workers.dev` URL first, then with `https://lucli.lucee.org` once the domain is attached. Pick a snapshot version that `snapshot.yml` has actually uploaded (see `lucli/snapshots/` in the bucket, or `/snapshots/latest/version.txt`).

```bash
ORIGIN=https://lucli-download.<subdomain>.workers.dev   # then https://lucli.lucee.org

# index
curl -sS -D- -o /tmp/lucli-index.txt "$ORIGIN/"
# expect 200, content-type text/plain, and the path list in the body

# latest snapshot (short cache, body from R2)
curl -sS -D- -o /tmp/lucli-snap-linux "$ORIGIN/snapshots/latest/lucli-snapshot-linux"
# expect 200, content-type application/octet-stream, content-length, etag,
# accept-ranges: bytes, cache-control: public, max-age=60

curl -sS -D- -o /dev/null "$ORIGIN/snapshots/latest/version.txt"
# expect 200, text/plain, body is the snapshot version

# versioned snapshot (long cache). Use the version from version.txt:
VERSION=$(curl -fsS "$ORIGIN/snapshots/latest/version.txt" | tr -d '\r\n')
curl -sS -D- -o /tmp/lucli-snap-ver "$ORIGIN/snapshots/${VERSION}/lucli-${VERSION}-linux"
# expect 200, cache-control with max-age=31536000 and immutable

# Range and HEAD
curl -sS -D- -o /tmp/lucli-range -H 'Range: bytes=0-15' "$ORIGIN/snapshots/latest/lucli-snapshot-linux"
# expect 206, content-range, 16-byte body
curl -sS -D- -o /dev/null -I "$ORIGIN/snapshots/latest/lucli-snapshot-linux"
# expect 200, content-length, empty body

# missing snapshot
curl -sS -D- -o /dev/null "$ORIGIN/snapshots/latest/no-such-file"
curl -sS -D- -o /dev/null "$ORIGIN/snapshots/0.0.0.0-SNAPSHOT/lucli-0.0.0.0-SNAPSHOT-linux"
# expect 404, no location header

# latest release (302 to GitHub, only when the asset exists)
curl -sS -D- -o /dev/null "$ORIGIN/releases/latest/lucli-0.6.1-linux"
# expect 302, location https://github.com/lucee/LuCLI/releases/download/v0.6.1/lucli-0.6.1-linux
# (the file name includes the latest version; check /releases/latest or /versions.json first)

# versioned release, including a v-prefix
curl -sS -D- -o /dev/null "$ORIGIN/releases/0.6.1/lucli-0.6.1-linux"
curl -sS -D- -o /dev/null "$ORIGIN/releases/v0.6.1/lucli.jar"
# expect 302 to the matching GitHub download URL

# missing release file or version: 404 from this host, not a redirect
curl -sS -D- -o /dev/null "$ORIGIN/releases/0.6.1/lucli_0.6.1_amd64.deb"
curl -sS -D- -o /dev/null "$ORIGIN/releases/9.9.9/lucli-9.9.9-linux"
curl -sS -D- -o /dev/null "$ORIGIN/releases/latest/no-such-file"
# expect 404, no location header

# junk and methods
curl -sS -D- -o /dev/null "$ORIGIN/foo"
curl -sS -D- -o /dev/null "$ORIGIN/snapshots/../README.md"
curl -sS -D- -o /dev/null -X POST "$ORIGIN/"
# expect 404, 404, 405

# version list
curl -sS "$ORIGIN/versions.json"
```

Follow a 302 with `curl -L` only after you have confirmed the `location` header. `curl -I` on a 302 shows the redirect without downloading the binary from GitHub.

## GitHub lookups

Release listings and redirects come from the GitHub API. A request is retried once on a transient failure (network error, 429, 403, or 5xx). A successful or 404 response is cached; if a later GitHub call fails, the Worker serves that stale entry for up to `STALE_CACHE_SECONDS` (24 hours by default).

If the per-tag lookup fails but the cached or freshly fetched release list does not contain that version, the Worker returns 404, not 502.

Unauthenticated calls share GitHub's 60 requests/hour/IP limit, and Cloudflare Worker colo IPs are shared, so the first request after a deploy can hit that limit. The Worker works without a token. To raise the limit, set a secret (a fine-grained or classic token with public-repo read is enough):

```bash
npx wrangler secret put GITHUB_TOKEN
```

## Configuration

`wrangler.toml` `[vars]`:

| Variable | Default | Meaning |
| --- | --- | --- |
| `R2_PREFIX` | `lucli/snapshots/` | R2 key prefix. Must match `LUCLI_R2_SNAPSHOT_PREFIX` in `snapshot.yml`. |
| `GITHUB_REPO` | `lucee/LuCLI` | Repository whose Releases are listed and redirected to. |
| `RELEASE_CACHE_SECONDS` | `300` | How long a GitHub lookup is treated as fresh. `0` always revalidates. |
| `STALE_CACHE_SECONDS` | `86400` | How long a previously successful lookup may be served if GitHub fails. `0` disables stale serving. |
| `LATEST_SNAPSHOT_CACHE_SECONDS` | `60` | `Cache-Control` max-age for `/snapshots/latest/*`. |
| `VERSIONED_SNAPSHOT_CACHE_SECONDS` | `31536000` | `Cache-Control` max-age for `/snapshots/<version>/*`. |

`GITHUB_TOKEN` is a Worker secret, not a `[vars]` value, and is optional.
