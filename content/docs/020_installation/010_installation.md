---
title: Installation
layout: docs

---
LuCLI is distributed as a runnable JAR and as a self‑contained binary. You need a recent Java runtime (Java 17+) to run LuCLI or to build the binary.
## Quick Install (recommended)

Install the latest LuCLI using the bootstrap installers:

```bash
curl -LsSf https://lucli.dev/install.sh | sh
```

On Windows PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -NoProfile -Command "irm https://lucli.dev/install.ps1 | iex"
```

Install a specific version:

```bash
curl -LsSf https://lucli.dev/install.sh | LUCLI_VERSION=0.2.1 sh
```

```powershell
powershell -ExecutionPolicy Bypass -NoProfile -Command "& { $env:LUCLI_VERSION='0.2.1'; irm https://lucli.dev/install.ps1 | iex }"
```

## Requirements

- Java 17 or later on your PATH (`java -version`)
- (Optional) Maven 3.x if you want to build LuCLI yourself
- macOS ,  Linux or Windows (via `.exe` launcher)

## Downloading binaries

Binaries are served from [lucli.lucee.org](https://lucli.lucee.org). Release files come from [GitHub Releases](https://github.com/lucee/LuCLI/releases).

```bash
# Latest release
curl -fL -o lucli.jar https://lucli.lucee.org/releases/latest/lucli.jar
curl -fL -o lucli https://lucli.lucee.org/releases/latest/lucli
curl -fL -o lucli-0.6.1-linux https://lucli.lucee.org/releases/0.6.1/lucli-0.6.1-linux

# Latest snapshot
curl -fL -o lucli-snapshot-linux https://lucli.lucee.org/snapshots/latest/lucli-snapshot-linux
```

A missing version or file returns 404. The bootstrap installers above download these same URLs for you (`LUCLI_VERSION=snapshot` installs the latest snapshot).

## Installing from a JAR

If you have a pre‑built JAR:

```bash
java -jar lucli.jar --version
```

You can add a shell alias for convenience:

```bash
alias lucli='java -jar /path/to/lucli.jar'
```

## Installing the Self-Contained Binary
The self-contained binary runs the jar without needing to type `java -jar` each time. We provide pre-built binaries for macOS and Linux, plus a Windows `.exe` launcher.

1. Download the latest binary from [lucli.lucee.org](https://lucli.lucee.org/releases/latest/lucli) (release assets are published on [GitHub Releases](https://github.com/lucee/LuCLI/releases)).
1. Make it executable:

```bash
chmod +x lucli
``` 
3. Move it to a directory on your PATH, e.g.:

```bash
mv lucli /usr/local/bin/
```

4. Verify installation:

```bash
lucli --version
``` 
## Building from source

From the LuCLI project root:
```
./build.sh
```

This produces:

-  `target/lucli.jar` – runnable "fat" JAR with all dependencies included
-  `target/lucli` - self-contained binary (Linux or macOS)
-  `lucli-<version>.jar` - distributable JAR (not deps)


## Keeping LuCLI up to date

Because LuCLI is a CLI tool, the simplest update process is:

1. Download or build a new JAR/binary.
2. Replace your existing lucli.jar or lucli binary on disk.
3. Re‑open your shell or update any aliases if the path changed.