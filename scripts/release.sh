#!/bin/bash

# LuCLI Release Management Script
# This script helps manage versions and prepare releases

set -e

SCRIPT_DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" && pwd )"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Functions
log_info() {
    echo -e "${BLUE}ℹ️  $1${NC}"
}

log_success() {
    echo -e "${GREEN}✅ $1${NC}"
}

log_warning() {
    echo -e "${YELLOW}⚠️  $1${NC}"
}

log_error() {
    echo -e "${RED}❌ $1${NC}"
}

get_current_version() {
    cd "$PROJECT_ROOT"
    mvn help:evaluate -Dexpression=project.version -q -DforceStdout 2>/dev/null
}

is_snapshot_version() {
    [[ "$1" == *"-SNAPSHOT" ]]
}
get_unreleased_changelog_entries() {
    # Pending bullets under ## Unreleased plus assembled text from changelog.d fragments.
    python3 "$SCRIPT_DIR/changelog.py" entries
}

suggest_bump_from_changelog() {
    local changelog_file="$PROJECT_ROOT/CHANGELOG.md"
    local entries

    if [ ! -f "$changelog_file" ]; then
        log_error "CHANGELOG.md not found at $changelog_file"
        exit 1
    fi

    entries=$(get_unreleased_changelog_entries)

    if [ -z "$entries" ]; then
        log_warning "No bullet entries found under ## Unreleased. Defaulting to patch."
        echo
        log_info "Suggested bump: patch"
        log_info "Suggested command: $0 bump patch"
        return 0
    fi

    local major_count=0
    local minor_count=0
    local patch_count=0
    local total_count=0

    while IFS= read -r entry; do
        [ -z "$entry" ] && continue

        total_count=$((total_count + 1))
        local normalized_entry
        normalized_entry=$(printf '%s\n' "$entry" | tr '[:upper:]' '[:lower:]')

        if printf '%s\n' "$normalized_entry" | grep -Eq '\[(major|breaking)\]|breaking[[:space:]-]?change|(^|[^a-z])breaking([^a-z]|$)|incompatible|removed'; then
            major_count=$((major_count + 1))
        elif printf '%s\n' "$normalized_entry" | grep -Eq '\[patch\]|^[[:space:]]*-[[:space:]]+\*\*(fix|docs?|documentation|test|tests|regression|chore|ci|refactor|cleanup|contract clarification|hotfix)[: ]'; then
            patch_count=$((patch_count + 1))
        else
            minor_count=$((minor_count + 1))
        fi
    done <<< "$entries"

    local suggestion="patch"
    if [ "$major_count" -gt 0 ]; then
        suggestion="major"
    elif [ "$minor_count" -gt 0 ]; then
        suggestion="minor"
    fi

    log_info "Suggested bump from CHANGELOG.md: $suggestion"
    log_info "Entries scanned under ## Unreleased: $total_count (major signals: $major_count, minor signals: $minor_count, patch signals: $patch_count)"
    log_info "Suggested command: $0 bump $suggestion"
}

get_suggested_bump_value() {
    local changelog_file="$PROJECT_ROOT/CHANGELOG.md"
    local entries

    if [ ! -f "$changelog_file" ]; then
        log_error "CHANGELOG.md not found at $changelog_file"
        exit 1
    fi

    entries=$(get_unreleased_changelog_entries)

    if [ -z "$entries" ]; then
        echo "patch"
        return 0
    fi

    local major_count=0
    local minor_count=0

    while IFS= read -r entry; do
        [ -z "$entry" ] && continue
        local normalized_entry
        normalized_entry=$(printf '%s\n' "$entry" | tr '[:upper:]' '[:lower:]')

        if printf '%s\n' "$normalized_entry" | grep -Eq '\[(major|breaking)\]|breaking[[:space:]-]?change|(^|[^a-z])breaking([^a-z]|$)|incompatible|removed'; then
            major_count=$((major_count + 1))
        elif ! printf '%s\n' "$normalized_entry" | grep -Eq '\[patch\]|^[[:space:]]*-[[:space:]]+\*\*(fix|docs?|documentation|test|tests|regression|chore|ci|refactor|cleanup|contract clarification|hotfix)[: ]'; then
            minor_count=$((minor_count + 1))
        fi
    done <<< "$entries"

    if [ "$major_count" -gt 0 ]; then
        echo "major"
    elif [ "$minor_count" -gt 0 ]; then
        echo "minor"
    else
        echo "patch"
    fi
}

print_unreleased_count() {
    local entries
    local count=0

    entries=$(get_unreleased_changelog_entries || true)
    if [ -z "$entries" ]; then
        echo "0"
        return 0
    fi

    while IFS= read -r entry; do
        [ -z "$entry" ] && continue
        count=$((count + 1))
    done <<< "$entries"

    echo "$count"
}

bump_version() {
    local version_type=$1
    cd "$PROJECT_ROOT"
    
    case $version_type in
        major)
            mvn build-helper:parse-version versions:set -DnewVersion=\${parsedVersion.nextMajorVersion}.0.0-SNAPSHOT -q
            ;;
        minor)
            mvn build-helper:parse-version versions:set -DnewVersion=\${parsedVersion.majorVersion}.\${parsedVersion.nextMinorVersion}.0-SNAPSHOT -q
            ;;
        patch)
            mvn build-helper:parse-version versions:set -DnewVersion=\${parsedVersion.majorVersion}.\${parsedVersion.minorVersion}.\${parsedVersion.nextIncrementalVersion}-SNAPSHOT -q
            ;;
        *)
            log_error "Invalid version type: $version_type. Use: major, minor, or patch"
            exit 1
            ;;
    esac
    
    # Remove backup files
    find . -name "pom.xml.versionsBackup" -delete
}

# Edits only the project's own <version> in pom.xml (no Maven plugin, no network).
set_pom_version() {
    local new_version=$1
    cd "$PROJECT_ROOT"
    NEW_VERSION="$new_version" python3 - <<'PY'
import os, re, sys
p = "pom.xml"
s = open(p, encoding="utf-8").read()
pat = re.compile(r"(<artifactId>lucli</artifactId>\s*<version>)[^<]+(</version>)")
if not pat.search(s):
    sys.exit("project <version> not found in pom.xml")
open(p, "w", encoding="utf-8").write(pat.sub(lambda m: m.group(1) + os.environ["NEW_VERSION"] + m.group(2), s, count=1))
PY
    log_success "pom.xml version set to: $(get_current_version)"
}

# Assembles changelog.d fragments into ## Unreleased, then moves those bullets into the
# "## <version>" section (created when missing, merged into the top of the section when it
# already exists) and leaves ## Unreleased empty. Snapshot publishes must not call this.
changelog_release() {
    local release_version=$1
    cd "$PROJECT_ROOT"
    python3 "$SCRIPT_DIR/changelog.py" release "$release_version"
}

# Development versions are X.Y.Z.N-SNAPSHOT: X.Y.Z is the upcoming release, N the development build on main
# (like the Lucee extensions). Every push to main publishes that version, then bumps pom.xml to the next build number.
# Next development version after releasing <version>: (patch + 1).1-SNAPSHOT, unless a version (X.Y.Z or X.Y.Z.N) is given.
next_snapshot_version() {
    local release_version=$1
    local requested=${2:-}
    if [[ -n "$requested" ]]; then
        requested=${requested%-SNAPSHOT}
        if [[ "$requested" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
            echo "${requested}.1-SNAPSHOT"
        elif [[ "$requested" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
            echo "${requested}-SNAPSHOT"
        else
            log_error "Invalid next version: $requested (expected X.Y.Z or X.Y.Z.N)"
            exit 1
        fi
        return 0
    fi
    if ! [[ "$release_version" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
        log_error "Invalid release version: $release_version (expected X.Y.Z)"
        exit 1
    fi
    echo "${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.$((BASH_REMATCH[3] + 1)).1-SNAPSHOT"
}

# Next build number: X.Y.Z.N-SNAPSHOT -> X.Y.Z.(N+1)-SNAPSHOT, and X.Y.Z-SNAPSHOT -> X.Y.Z.1-SNAPSHOT.
bump_snapshot_version() {
    local current=$1
    if [[ "$current" =~ ^([0-9]+\.[0-9]+\.[0-9]+)\.([0-9]+)-SNAPSHOT$ ]]; then
        echo "${BASH_REMATCH[1]}.$((10#${BASH_REMATCH[2]} + 1))-SNAPSHOT"
    elif [[ "$current" =~ ^([0-9]+\.[0-9]+\.[0-9]+)-SNAPSHOT$ ]]; then
        echo "${BASH_REMATCH[1]}.1-SNAPSHOT"
    else
        log_error "[$current] is not a X.Y.Z.N-SNAPSHOT version"
        exit 1
    fi
}

# Writes a copy of jreleaser.yml with the Homebrew tap and Scoop bucket repository overridden from the environment
# (LUCLI_HOMEBREW_OWNER, LUCLI_HOMEBREW_REPO, LUCLI_SCOOP_OWNER, LUCLI_SCOOP_REPO; unset or empty keeps the file's value).
jreleaser_config() {
    local out=$1
    cd "$PROJECT_ROOT"
    OUT_FILE="$out" python3 - <<'PY'
import os, re
s = open("jreleaser.yml", encoding="utf-8").read()
def override(text, packager, owner, name):
    m = re.search(r"(?m)^  " + packager + r":\n(?:    .*\n|\n)*?    repository:\n      owner: .*\n      name: .*\n", text)
    if not m:
        raise SystemExit("packagers." + packager + ".repository not found in jreleaser.yml")
    block = m.group(0)
    if owner:
        block = re.sub(r"(      owner: ).*", lambda x: x.group(1) + owner, block, count=1)
    if name:
        block = re.sub(r"(      name: ).*", lambda x: x.group(1) + name, block, count=1)
    return text[:m.start()] + block + text[m.end():]
e = os.environ.get
s = override(s, "brew", e("LUCLI_HOMEBREW_OWNER", ""), e("LUCLI_HOMEBREW_REPO", ""))
s = override(s, "scoop", e("LUCLI_SCOOP_OWNER", ""), e("LUCLI_SCOOP_REPO", ""))
if e("LUCLI_PRERELEASE", "") == "true":
    # An RC is only a GitHub pre-release: not marked latest, no Homebrew formula, no Scoop manifest,
    # and the notes come from a file (the changelog.d fragments) instead of the commit list.
    block = "    prerelease:\n      enabled: true\n    makeLatest: 'false'\n"
    notes = e("LUCLI_RELEASE_NOTES", "")
    if notes:
        block += "    changelog:\n      external: " + notes + "\n"
    s, n = re.subn(r"(?m)^(    skipTag: true\n)", lambda m: m.group(1) + block, s, count=1)
    if n != 1:
        raise SystemExit("release.github.skipTag not found in jreleaser.yml")
    for packager in ("brew", "scoop"):
        s, n = re.subn(r"(?m)^(  " + packager + r":\n(?:    #.*\n)*    active: )ALWAYS$", lambda m: m.group(1) + "NEVER", s, count=1)
        if n != 1:
            raise SystemExit("packagers." + packager + ".active: ALWAYS not found in jreleaser.yml")
open(os.environ["OUT_FILE"], "w", encoding="utf-8").write(s)
PY
    log_success "JReleaser config written to $out"
}

# Release notes of an RC: the pending changelog.d fragments and Unreleased bullets. Nothing is consumed or deleted.
prerelease_notes() {
    local version=$1
    local out=$2
    local entries
    entries=$(get_unreleased_changelog_entries)
    mkdir -p "$(dirname "$out")"
    {
        echo "Release candidate ${version}. A pre-release for testing, not the stable release."
        echo
        echo "$entries"
    } > "$out"
    log_success "RC release notes written to $out ($(printf '%s\n' "$entries" | grep -c . || true) entries)"
}

run_jreleaser() {
    local dry_run="$1"
    local current_version
    current_version=$(get_current_version)

    if is_snapshot_version "$current_version"; then
        log_error "Current version $current_version is a SNAPSHOT. Releases are made by the Release workflow; for a local run set a release version first: $0 set-version X.Y.Z"
        exit 1
    fi

    cd "$PROJECT_ROOT"

    # IMPORTANT: do NOT use -Pbinary here.
    # The binary profile auto-bumps the version to the next *-SNAPSHOT*,
    # which prevents JReleaser from treating this as a proper release.
    # We build the standard JAR and let JReleaser upload/package that.
    local mvn_cmd="mvn -DskipTests=true clean package jreleaser:full-release"
    if [[ "$dry_run" == "true" ]]; then
        mvn_cmd+=" -Djreleaser.dry.run=true"
    fi

    log_info "Running JReleaser full-release for version $current_version${dry_run:+ (dry run)}"
    log_info "$mvn_cmd"

    # Use eval so the composed command (with flags) is executed correctly
    eval "$mvn_cmd"

    if [[ "$dry_run" == "true" ]]; then
        log_success "JReleaser dry run completed for version $current_version"
    else
        log_success "JReleaser full release completed for version $current_version"
    fi
}

check_status() {
    local current_version=$(get_current_version)
    
    echo
    log_info "LuCLI Version Status"
    echo "===================="
    echo "Current version: $current_version"
    
    if is_snapshot_version "$current_version"; then
        echo "Status: Development version (SNAPSHOT), every push to main publishes this version and bumps to the next build number"
    else
        echo "Status: Release version (main should normally be at a -SNAPSHOT version)"
    fi
    
    echo
    log_info "Git Status"
    echo "=========="
    cd "$PROJECT_ROOT"
    git status --porcelain
    
    echo
    log_info "Recent commits"
    echo "=============="
    git log --oneline -5
    
    echo
    log_info "Available tags"
    echo "=============="
    git tag -l "v*" --sort=-version:refname | head -5
}

show_help() {
    cat << EOF
LuCLI Release Management Script

Releases are made by the "Release" workflow (Actions > Release > Run workflow), see RELEASE_PROCESS.md.
This script holds the helpers the workflows use, and a few for local use.

Usage: $0 <command>

Commands:
    status                       Show current version and git status
    suggest-bump                 Suggest major/minor/patch from CHANGELOG.md Unreleased entries and changelog.d fragments
    suggest-bump-value           Output only suggested major/minor/patch value
    unreleased-count             Output number of pending changelog entries (## Unreleased plus changelog.d fragments)
    bump <type>                  Bump to the next major/minor/patch -SNAPSHOT version
    set-version <version>        Set the pom.xml version (used by the Snapshot and Release workflows)
    changelog-release <version>  Assemble changelog.d fragments and move ## Unreleased into ## <version>
    bump-snapshot-version <version>
                                 Print the next development version: 0.7.0.1-SNAPSHOT -> 0.7.0.2-SNAPSHOT
    next-snapshot-version <release-version> [next-version]
                                 Print the development version after a release (patch + 1, .1-SNAPSHOT, unless next-version is given)
    jreleaser-config <file>      Write jreleaser.yml with the Homebrew/Scoop repositories overridden from LUCLI_* env vars;
                                 LUCLI_PRERELEASE=true (an RC) makes it a GitHub pre-release only: not latest, no Homebrew, no Scoop
    prerelease-notes <version> <file>
                                 Write the RC release notes from the changelog.d fragments (nothing is consumed)
    jreleaser-dry-run            Run JReleaser full-release in dry-run mode (needs a non-SNAPSHOT pom version)
    jreleaser-release            Run JReleaser full-release (actual release, normally done by the workflow)

Examples:
    $0 suggest-bump                  # Recommend the next version from the changelog entries
    $0 next-snapshot-version 0.7.0   # prints 0.7.1.1-SNAPSHOT
    $0 bump-snapshot-version 0.7.1.1-SNAPSHOT   # prints 0.7.1.2-SNAPSHOT
    $0 set-version 0.7.0-SNAPSHOT
EOF
}

# Main script logic
case "${1:-}" in
    status)
        check_status
        ;;
    suggest-bump)
        suggest_bump_from_changelog
        ;;
    suggest-bump-value)
        get_suggested_bump_value
        ;;
    unreleased-count)
        print_unreleased_count
        ;;
    bump)
        if [ -z "${2:-}" ]; then
            log_error "Version type required: major, minor, or patch"
            exit 1
        fi
        current_version=$(get_current_version)
        bump_version "$2"
        new_version=$(get_current_version)
        log_success "Version bumped from $current_version to $new_version"
        ;;
    set-version)
        if [ -z "${2:-}" ]; then
            log_error "Version required, e.g. $0 set-version 0.7.0"
            exit 1
        fi
        set_pom_version "$2"
        ;;
    jreleaser-config)
        if [ -z "${2:-}" ]; then
            log_error "Output file required, e.g. $0 jreleaser-config target/jreleaser-run.yml"
            exit 1
        fi
        jreleaser_config "$2"
        ;;
    prerelease-notes)
        if [ -z "${2:-}" ] || [ -z "${3:-}" ]; then
            log_error "Version and output file required, e.g. $0 prerelease-notes 1.0.0-RC1 target/release-notes.md"
            exit 1
        fi
        prerelease_notes "$2" "$3"
        ;;
    changelog-release)
        if [ -z "${2:-}" ]; then
            log_error "Version required, e.g. $0 changelog-release 0.7.0"
            exit 1
        fi
        changelog_release "$2"
        ;;
    bump-snapshot-version)
        if [ -z "${2:-}" ]; then
            log_error "Version required, e.g. $0 bump-snapshot-version 0.7.0.1-SNAPSHOT"
            exit 1
        fi
        bump_snapshot_version "$2"
        ;;
    next-snapshot-version)
        if [ -z "${2:-}" ]; then
            log_error "Release version required, e.g. $0 next-snapshot-version 0.7.0"
            exit 1
        fi
        next_snapshot_version "$2" "${3:-}"
        ;;
    jreleaser-dry-run)
        run_jreleaser "true"
        ;;
    jreleaser-release)
        run_jreleaser "false"
        ;;
    help|--help|-h)
        show_help
        ;;
    *)
        log_error "Unknown command: ${1:-}"
        echo
        show_help
        exit 1
        ;;
esac
