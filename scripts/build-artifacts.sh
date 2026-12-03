#!/usr/bin/env bash
# Builds the LuCLI distribution files for a snapshot or a release into target/.
#
# Usage: scripts/build-artifacts.sh <version> [--deb]
#
# The pom must already be at <version> (scripts/release.sh set-version <version>). Do NOT use -Pbinary here: that
# profile rewrites the pom version to the next -SNAPSHOT.
#
# Files (VERSION = <version>):
#   target/lucli.jar, target/lucli (self-executing launcher), target/lucli.exe, target/lucli-windows.zip
#   target/lucli-VERSION-linux, target/lucli-VERSION-macos, target/lucli-VERSION.exe, target/lucli-VERSION.jar
#     (the legacy asset names that downstream installers pin, see jreleaser.yml)
#   target/lucli_VERSION_amd64.deb                  only with --deb
#   target/SHA256SUMS                                checksums of the versioned files
set -euo pipefail

VERSION="${1:?Usage: $0 <version> [--deb]}"
WITH_DEB="false"
[[ "${2:-}" == "--deb" ]] && WITH_DEB="true"

cd "$(dirname "${BASH_SOURCE[0]}")/.."

POM_VERSION="$(mvn -B -q help:evaluate -Dexpression=project.version -DforceStdout | tr -d '\r')"
if [[ "$POM_VERSION" != "$VERSION" ]]; then
  echo "::error::pom.xml is at ${POM_VERSION}, expected ${VERSION}" >&2
  exit 1
fi

mvn -B -q -DskipTests=true clean package -Pwindows-exe

cat src/bin/lucli.sh target/lucli.jar > target/lucli
chmod +x target/lucli

rm -f target/lucli-windows.zip
(cd target && python3 -m zipfile -c lucli-windows.zip lucli.exe)

cp target/lucli     "target/lucli-${VERSION}-linux"
cp target/lucli     "target/lucli-${VERSION}-macos"
cp target/lucli.exe "target/lucli-${VERSION}.exe"
cp target/lucli.jar "target/lucli-${VERSION}.jar"

if [[ "$WITH_DEB" == "true" ]]; then
  ./scripts/build-deb.sh target/lucli "$VERSION"
fi

(
  cd target
  FILES=("lucli-${VERSION}-linux" "lucli-${VERSION}-macos" "lucli-${VERSION}.exe" "lucli-${VERSION}.jar")
  [[ "$WITH_DEB" == "true" ]] && FILES+=("lucli_${VERSION}_amd64.deb")
  sha256sum "${FILES[@]}" > SHA256SUMS
  cat SHA256SUMS
)
