---
title: Daemon Mode and Terminal Integration
layout: docs
---

LuCLI's **daemon mode** lets you run LuCLI as a long-lived background process that accepts JSON commands over a local TCP socket. This is ideal for editor integrations, scripts, and tools that want to reuse a warm JVM instead of spawning a new `lucli` process each time.

## 1. Starting the daemon from the terminal

```bash
# Start JSON daemon on default port 10000 (blocks this terminal)
lucli daemon

# Start JSON daemon on a custom port (e.g. 11000)
lucli daemon --port 11000
```

Notes:
- In its default mode, the daemon speaks a simple JSON-over-TCP protocol (described below).
- The daemon listens only on `127.0.0.1` (localhost).
- On start it writes a request token to `~/.lucli/daemon/daemon-<port>.token` (under `LUCLI_HOME` if set), readable only by your user. Every request must include it (see below). The file is removed when the daemon stops, and a new token is created on every start.
- It is single-threaded and handles **one request per TCP connection**.
- It runs until you stop it with `Ctrl+C` or kill the process.

For long‑running setups, you may want to run it under a process supervisor (e.g. `systemd`, `supervisord`, or your editor plugin).

## 2. LSP daemon mode (Language Server Protocol)

LuCLI also provides an experimental **LSP daemon mode** intended for editor/IDE integrations. In this mode the daemon speaks the standard Language Server Protocol (LSP) over TCP and delegates all semantics to a CFML module.

```bash
# Start LSP daemon on port 2089 using a LuCLI module as the endpoint
lucli daemon --lsp --module LuceeLSP --port 2089
```

Key points:
- Transport: standard LSP framing (`Content-Length: <n>\r\n\r\n<json>` with JSON-RPC 2.0 messages).
- Endpoint implementation: provided by the configured module (for example a `LuceeLSP` module under `~/.lucli/modules`). That module is responsible for handling `initialize`, `textDocument/*`, diagnostics, etc.
- Scope: designed for tooling; normal CLI users and scripts will typically use JSON daemon mode instead.

For editor configuration you normally point your LSP client at `127.0.0.1:<port>` and configure it to use the standard LSP over TCP transport.

## 3. Request/response protocol (JSON daemon mode)

Each client connection sends exactly **one line of JSON** (UTF‑8) describing the command to run:

```json
{"id":"1","token":"<contents of the token file>","argv":["modules","list"]}
```

Fields:
- `id` (string, optional) – Correlation ID that will be echoed back in the response.
- `token` (string, required) – The contents of `~/.lucli/daemon/daemon-<port>.token`. Requests without the right token are answered with `exitCode` 1 and are not run.
- `argv` (string array, required) – The arguments you would normally type after `lucli` on the command line.

`lucli daemon --client --port <port>` reads the token file for you.

The daemon executes the command through the normal Picocli pipeline and responds with a single JSON line:

```json
{"id":"1","exitCode":0,"output":"..."}
```

Fields:
- `id` – The same value you sent (or `null` if omitted).
- `exitCode` – Numeric exit code from the command (0 = success).
- `output` – Combined stdout and stderr of the command as a single string.

## 4. Using the daemon from a shell (bash/zsh)

You can talk to the daemon from the terminal using standard tools like `nc` (netcat).

### 3.1 One‑off request with `nc`

```bash
# Send a single request to a daemon listening on port 10000
TOKEN=$(cat ~/.lucli/daemon/daemon-10000.token)
printf '{"id":"1","token":"%s","argv":["server","list"]}\n' "$TOKEN" | nc 127.0.0.1 10000
```

This will print a JSON response similar to:

```json
{"id":"1","exitCode":0,"output":"..."}
```

### 3.2 Helper function in your shell

Add a helper to your `~/.bashrc` or `~/.zshrc`:

```bash
lucli_daemon() {
  local port=${1:-10000}
  shift || true

  # Build a JSON argv array from remaining arguments
  local json_argv
  json_argv=$(printf '"%s",' "$@" | sed 's/,$//')

  local token
  token=$(cat "${LUCLI_HOME:-$HOME/.lucli}/daemon/daemon-${port}.token")

  printf '{"id":"shell","token":"%s","argv":[%s]}\n' "$token" "$json_argv" | nc 127.0.0.1 "$port"
}
```

Usage:

```bash
# Assuming daemon is listening on default port 10000
lucli_daemon 10000 server list
lucli_daemon 10000 modules list
```

This sends the command to the daemon and prints the JSON response to your terminal.

## 5. When to use daemon mode

Daemon mode is most useful when:
- You are calling LuCLI frequently from tools or scripts and want to avoid JVM startup cost on every call.
- You are building an editor/IDE integration that needs to run many small commands.
- You want a simple, language‑agnostic JSON/TCP API for LuCLI.

If you only run LuCLI occasionally from the terminal, the normal CLI (`lucli ...`) is usually sufficient.

## 6. Troubleshooting

- **No response / connection refused**
  - Ensure the daemon is running: `ps aux | grep lucli` or re-run `lucli daemon`.
  - Verify the port: match `--port` with what your client uses.
- **"Missing or invalid 'token'" responses**
  - Send the current contents of `~/.lucli/daemon/daemon-<port>.token`; it changes every time the daemon starts.
  - The client must run as the same user and with the same `LUCLI_HOME` as the daemon.
- **"Invalid JSON request" errors**
  - Make sure you send a single valid JSON line ending with `\n`.
  - Verify that `argv` is a non-empty array of strings.
- **Unexpected command behavior**
  - Remember that the daemon shares the same Picocli pipeline as `lucli` on the command line; test the same `argv` directly with `lucli` to compare results.
