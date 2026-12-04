#!/usr/bin/env sh
set -eu

# Binaries are served from lucli.lucee.org. Release assets are published on
# GitHub Releases and redirected from there; snapshots come from R2.
BIN_NAME="lucli"
INSTALL_DIR="${LUCLI_INSTALL_DIR:-}"
REQUESTED_VERSION="${LUCLI_VERSION:-latest}"
DOWNLOAD_BASE="${LUCLI_DOWNLOAD_BASE:-https://lucli.lucee.org}"
DOWNLOAD_BASE="${DOWNLOAD_BASE%/}"

info() { printf '%s\n' "$*"; }
warn() { printf 'warning: %s\n' "$*" >&2; }
err() { printf 'error: %s\n' "$*" >&2; exit 1; }

need_cmd() {
  command -v "$1" >/dev/null 2>&1 || err "required command not found: $1"
}

http_get() {
  url="$1"
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL "$url"
    return
  fi
  if command -v wget >/dev/null 2>&1; then
    wget -qO- "$url"
    return
  fi
  err "curl or wget is required"
}

download_to() {
  url="$1"
  out="$2"
  if command -v curl >/dev/null 2>&1; then
    curl -fL --retry 2 --connect-timeout 15 -o "$out" "$url"
    return
  fi
  if command -v wget >/dev/null 2>&1; then
    wget -O "$out" "$url"
    return
  fi
  err "curl or wget is required"
}

normalize_os() {
  os="$(uname -s | tr '[:upper:]' '[:lower:]')"
  case "$os" in
    darwin*) printf 'macos' ;;
    linux*) printf 'linux' ;;
    *)
      err "unsupported OS: $os (supported: macOS, Linux)"
      ;;
  esac
}

normalize_arch() {
  arch="$(uname -m | tr '[:upper:]' '[:lower:]')"
  case "$arch" in
    x86_64|amd64) printf 'x86_64' ;;
    arm64|aarch64) printf 'aarch64' ;;
    *) printf '%s' "$arch" ;;
  esac
}

normalize_version() {
  version="$1"
  case "$version" in
    v*) printf '%s' "${version#v}" ;;
    *) printf '%s' "$version" ;;
  esac
}

resolve_latest_version() {
  body="$(http_get "${DOWNLOAD_BASE}/releases/latest")" || err "failed to query ${DOWNLOAD_BASE}/releases/latest"
  version="$(printf '%s' "$body" | sed -n 's/.*"version"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' | head -n 1)"
  [ -n "$version" ] || err "could not determine the latest release version"
  printf '%s' "$version"
}

pick_install_dir() {
  if [ -n "$INSTALL_DIR" ]; then
    printf '%s' "$INSTALL_DIR"
    return
  fi
  if [ -n "${HOME:-}" ] && [ -d "$HOME/.local/bin" ]; then
    printf '%s' "$HOME/.local/bin"
    return
  fi
  if [ -w "/usr/local/bin" ]; then
    printf '/usr/local/bin'
    return
  fi
  if [ -n "${HOME:-}" ]; then
    printf '%s' "$HOME/.local/bin"
    return
  fi
  printf '/usr/local/bin'
}

main() {
  need_cmd uname
  os="$(normalize_os)"
  arch="$(normalize_arch)"

  # Current published assets are OS-specific but not arch-specific.
  # Keep arch detection for future-proofing and visibility.
  info "Detected platform: ${os} (${arch})"

  case "$REQUESTED_VERSION" in
    snapshot)
      asset="${BIN_NAME}-snapshot-${os}"
      url="${DOWNLOAD_BASE}/snapshots/latest/${asset}"
      label="snapshot"
      ;;
    latest)
      version="$(resolve_latest_version)"
      asset="${BIN_NAME}-${version}-${os}"
      url="${DOWNLOAD_BASE}/releases/${version}/${asset}"
      label="${version}"
      ;;
    *)
      version="$(normalize_version "$REQUESTED_VERSION")"
      asset="${BIN_NAME}-${version}-${os}"
      url="${DOWNLOAD_BASE}/releases/${version}/${asset}"
      label="${version}"
      ;;
  esac

  tmp_dir="$(mktemp -d)"
  trap 'rm -rf "$tmp_dir"' EXIT INT TERM
  tmp_bin="${tmp_dir}/${BIN_NAME}"

  info "Downloading ${asset} from ${label}..."
  download_to "$url" "$tmp_bin" || err "download failed: $url"
  chmod +x "$tmp_bin"

  target_dir="$(pick_install_dir)"
  target_path="${target_dir}/${BIN_NAME}"
  mkdir -p "$target_dir"

  if [ -w "$target_dir" ]; then
    install_cmd="cp \"$tmp_bin\" \"$target_path\""
  else
    if command -v sudo >/dev/null 2>&1; then
      install_cmd="sudo cp \"$tmp_bin\" \"$target_path\""
    else
      err "no write access to ${target_dir} and sudo is unavailable; set LUCLI_INSTALL_DIR to a writable directory"
    fi
  fi

  # shellcheck disable=SC2086
  sh -c "$install_cmd"
  chmod +x "$target_path" 2>/dev/null || true

  info "Installed ${BIN_NAME} to ${target_path}"
  if command -v "$BIN_NAME" >/dev/null 2>&1; then
    info "Verifying install..."
    "$BIN_NAME" --version || warn "installed, but version check failed"
  else
    warn "${target_dir} is not currently on PATH"
    info "Add this to your shell config:"
    info "  export PATH=\"${target_dir}:\$PATH\""
  fi
}

main "$@"
