#!/usr/bin/env bash
# Start one Lucee 6.2.x and one Lucee 7.x runtime and hit a .cfm page on each.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAR="${ROOT}/target/lucli.jar"
if [[ ! -f "$JAR" ]]; then
  echo "Missing $JAR — run mvn -DskipTests package first" >&2
  exit 1
fi

WORKDIR="$(mktemp -d /tmp/lucli-runtime-smoke.XXXXXX)"
export LUCLI_HOME="${WORKDIR}/home"
trap 'java -jar "$JAR" server stop --all >/dev/null 2>&1 || true; rm -rf "$WORKDIR"' EXIT

echo "Using LUCLI_HOME=$LUCLI_HOME"

smoke_one() {
  local version="$1"
  local port="$2"
  local project="${WORKDIR}/app-${version}"
  mkdir -p "$project"
  cat > "${project}/lucee.json" <<JSON
{
  "name": "smoke-${version}",
  "port": ${port},
  "openBrowser": false,
  "lucee": { "version": "${version}" }
}
JSON
  cat > "${project}/index.cfm" <<'CFM'
<cfsetting showdebugoutput="false">
<cfcontent type="text/plain"><cfoutput>lucli-smoke-ok</cfoutput>
CFM

  echo "Starting Lucee ${version} on port ${port}..."
  java -jar "$JAR" server start --version "$version" "$project"

  local ok=0
  local i
  for i in $(seq 1 90); do
    if curl -fsS "http://127.0.0.1:${port}/index.cfm" | grep -q "lucli-smoke-ok"; then
      ok=1
      break
    fi
    sleep 2
  done

  java -jar "$JAR" server stop --name "smoke-${version}" || true

  if [[ "$ok" -ne 1 ]]; then
    echo "Smoke test failed for Lucee ${version}: did not get lucli-smoke-ok from http://127.0.0.1:${port}/index.cfm" >&2
    return 1
  fi
  echo "Smoke test passed for Lucee ${version}"
}

smoke_one "6.2.2.91" 18082
smoke_one "7.1.2.195" 18083
echo "All runtime smoke tests passed"
