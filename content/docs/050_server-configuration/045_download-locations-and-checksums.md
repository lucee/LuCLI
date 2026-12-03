---
title: Download Locations and Checksums
layout: docs
---

When LuCLI needs a Lucee runtime it downloads it for you: the Lucee Express zip (`runtime.type=lucee-express`) or the Lucee loader jars (`lucee`, `lucee-light`, `lucee-zero`, used by the Tomcat and Jetty runtimes). The list of available versions comes from the Lucee update provider.

This page explains how to change those locations (for a mirror, an offline cache or a CI proxy) and how LuCLI verifies what it downloaded.

## Checksum verification

Every download is checked against the checksum Lucee publishes for that file. The check happens while the file is being written, so nothing is read a second time. The file only gets its final name once it is complete and verified, so a failed or corrupt download never ends up in the cache.

LuCLI looks for the published checksum in this order:

1. A `<file>.sha256` or `<file>.sha1` next to the download. Only used when you set a custom download location (see below), so your own mirror can publish its own checksums.
2. The `.sha256` / `.sha1` files of the Lucee Maven repository (loader jars only).
3. The SHA-256 digest of the file in the matching Lucee release on GitHub (all files, including the Express zip).

If the checksum does not match, LuCLI stops with a clear error, deletes the partial file and does not replace an existing copy.

| Mode | Behaviour |
|------|-----------|
| `warn` (default) | Verify when a checksum is found. If none can be found, print a warning and continue. |
| `strict` | Always verify. If no checksum can be found, fail before downloading. |
| `off` | Do not look up or verify checksums. |

## Configuration options

Each option can be set as a Java system property, an environment variable or in `~/.lucli/settings.json`. The first one that is set wins, in that order.

| Option | System property | Environment variable | `settings.json` (`downloads` block) | Default |
|--------|-----------------|----------------------|-------------------------------------|---------|
| Download location for Lucee files | `lucli.lucee.downloadUrl` | `LUCLI_LUCEE_DOWNLOAD_URL` | `baseUrl` | `https://cdn.lucee.org` |
| Version list | `lucli.lucee.versionListUrl` | `LUCLI_LUCEE_VERSION_LIST_URL` | `versionListUrl` | `https://update.lucee.org/rest/update/provider/list` |
| Maven repository (checksums) | `lucli.lucee.mavenUrl` | `LUCLI_LUCEE_MAVEN_URL` | `mavenUrl` | `https://maven.lucee-services.com` |
| Checksum mode | `lucli.download.checksum` | `LUCLI_DOWNLOAD_CHECKSUM` | `checksum` | `warn` |

Example `~/.lucli/settings.json`:

```json
{
  "downloads": {
    "baseUrl": "https://mirror.example.com/lucee",
    "checksum": "strict"
  }
}
```

One-off use from a shell or CI:

```bash
LUCLI_LUCEE_DOWNLOAD_URL=https://mirror.example.com/lucee \
LUCLI_DOWNLOAD_CHECKSUM=strict \
lucli server start --prewarm
```

### Layout of the download location

LuCLI appends the file name to the base URL:

| File | Path below the base URL |
|------|-------------------------|
| Lucee Express | `lucee-express-<version>.zip` |
| Lucee loader jar | `lucee-<version>.jar` |
| Light loader jar | `lucee-light-<version>.jar` |
| Zero loader jar | `lucee-zero-<version>.jar` |

If the base URL contains `{version}` it is replaced with the Lucee version. That makes it possible to use a location with one folder per version, for example the GitHub releases:

```bash
export LUCLI_LUCEE_DOWNLOAD_URL='https://github.com/lucee/Lucee/releases/download/{version}'
```

These are the same files documented in [Downloading Lucee and Extensions for CI, Docker and Offline Installs](https://docs.lucee.org/recipes/downloading-extensions.html).

### Using your own builds or a mirror

- A mirror that serves the same files needs nothing else: LuCLI verifies them against the official checksums.
- If you serve **different** files (for example your own build), publish a `<file>.sha256` next to each one and LuCLI will verify against that, or set the checksum mode to `off`.

### Cached files

Downloaded files are cached under `~/.lucli/express/` and `~/.lucli/jars/`. An already cached file is not downloaded or verified again. The cached list of Lucee versions is refreshed when the version list location changes.
