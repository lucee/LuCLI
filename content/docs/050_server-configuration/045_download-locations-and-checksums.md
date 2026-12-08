---
title: Download Locations and Checksums
layout: docs
---

LuCLI builds its own Lucee runtime rather than downloading a pre-built Express pack. It takes:

- the official Tomcat distribution (`org.apache.tomcat:tomcat`) from Maven Central
- the Lucee loader jar (`org.lucee:lucee`, plus the `light` and `zero` classifiers when you ask for those variants) from the Lucee Maven repository
- a lean layout: unused Tomcat web applications are dropped, and the Lucee jar is installed as `lib/lucee.jar`

The list of available Lucee versions comes from that same Lucee Maven repository (`org/lucee/lucee/maven-metadata.xml`). SNAPSHOT versions are resolved through the version's own `maven-metadata.xml`, so a timestamped jar is used when the repository publishes one.

By default LuCLI uses the **latest final** Lucee version from that metadata: versions with an `-RC`, `-BETA`, `-ALPHA` or `-SNAPSHOT` qualifier are skipped, and versions are compared numerically (so `8.0.0.310` is newer than `8.0.0.99`). The resolved version is cached briefly. If the repository cannot be reached, LuCLI falls back to the newest final version already installed under `~/.lucli/express/`. Pin a version in `lucee.json` (`lucee.version`) or with `--version`.

The minimum Lucee version is **6.2.0.0**. The default Tomcat version is **11.0.29**, and it is configurable. LuCLI itself requires **Java 21 or newer**.

Lucee 6.2.x still uses the javax API internally. On Tomcat 11 LuCLI therefore installs the Jakarta wrapper servlet classes (`lucee.loader.servlet.jakarta.CFMLServlet` and `RestServlet`) and adds the javax servlet, JSP and EL API jars from Maven Central to the runtime classpath, as documented in the Lucee [javax vs jakarta](https://docs.lucee.org/recipes/javax-vs-jakarta.html) and [Servlet Configuration](https://docs.lucee.org/recipes/servlet-configuration.html) recipes. Lucee 7.0 and newer are Jakarta-native, so those extra jars are not added.

## Checksum verification

Every download is checked against the checksum published next to the Maven artifact (`.sha256`, then `.sha512`, then `.sha1`). The check happens while the file is being written, so nothing is read a second time. The file only gets its final name once it is complete and verified, so a failed or corrupt download never ends up in the cache.

If the checksum does not match, LuCLI stops with a clear error, deletes the partial file and does not replace an existing copy.

| Mode | Behaviour |
|------|-----------|
| `warn` (default) | Verify when a checksum is found. If none can be found, print a warning and continue. |
| `strict` | Always verify. If no checksum can be found, fail before downloading. |
| `off` | Do not look up or verify checksums. |

### Extension downloads

Extension dependencies with a `url` (`.lex` files) follow the same rules: LuCLI looks for a `.sha256`, `.sha512` or `.sha1` file next to the `.lex` URL, applies the checksum mode above, and only moves the file into place once it is complete. The SHA-256 of the file is recorded as `integrity` in `lucee-lock.json`. Downloads are cached under `~/.lucli/extensions-cache/<sha256 of the URL>/`, so changing the URL always fetches the new file, even when the file name stays the same. A plain `http://` URL prints a warning; use `https://`.

## Configuration options

Each option can be set as a Java system property, an environment variable or in `~/.lucli/settings.json`. The first one that is set wins, in that order.

| Option | System property | Environment variable | `settings.json` (`downloads` block) | Default |
|--------|-----------------|----------------------|-------------------------------------|---------|
| Lucee Maven repository | `lucli.lucee.mavenUrl` | `LUCLI_LUCEE_MAVEN_URL` | `mavenUrl` | `https://maven.lucee-services.com` |
| Maven Central (Tomcat) | `lucli.maven.centralUrl` | `LUCLI_MAVEN_CENTRAL_URL` | `mavenCentralUrl` | `https://repo1.maven.org/maven2` |
| Tomcat version | `lucli.tomcat.version` | `LUCLI_TOMCAT_VERSION` | `tomcatVersion` | `11.0.29` |
| Checksum mode | `lucli.download.checksum` | `LUCLI_DOWNLOAD_CHECKSUM` | `checksum` | `warn` |

Example `~/.lucli/settings.json`:

```json
{
  "downloads": {
    "tomcatVersion": "11.0.29",
    "checksum": "strict"
  }
}
```

One-off use from a shell or CI:

```bash
LUCLI_TOMCAT_VERSION=11.0.29 \
LUCLI_DOWNLOAD_CHECKSUM=strict \
lucli server start --prewarm
```

### Cached files

Downloaded and assembled files are cached under `~/.lucli/express/<lucee-version>/`, with markers for the Lucee version, the Tomcat version and (for SNAPSHOTs) the resolved jar. Changing the Tomcat version, or a newer SNAPSHOT build, rebuilds that directory. Downloaded jars are cached under `~/.lucli/jars/`, and Tomcat zips under `~/.lucli/cache/tomcat/`. The cached list of Lucee versions is refreshed when the Maven repository location changes.
