#!/usr/bin/env python3
"""Changelog fragments for LuCLI.

Pull requests add a file under changelog.d/ instead of editing CHANGELOG.md.
The Release workflow assembles those files into the released version section.
Snapshots do not touch the changelog.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

TYPES = ("added", "changed", "fixed", "removed", "security", "deprecated", "docs")
# Order used when assembling fragments into CHANGELOG.md (not the filename enum order).
ASSEMBLE_ORDER = ("security", "removed", "deprecated", "added", "changed", "fixed", "docs")
TYPE_ORDER = {name: index for index, name in enumerate(ASSEMBLE_ORDER)}
# Prefix used only when a fragment body has no leading **Type:** of its own.
TYPE_PREFIX = {
    "added": "Feature",
    "changed": "Change",
    "fixed": "Fix",
    "removed": "Removed",
    "security": "Security",
    "deprecated": "Deprecation",
    "docs": "Docs",
}
SKIP_NAMES = {"readme.md", "readme", ".gitkeep", ".gitignore"}
FRAG_DIR_NAME = "changelog.d"
CHANGELOG_NAME = "CHANGELOG.md"
NO_CHANGELOG_LABEL = "no changelog"
FRAGMENT_NAME = re.compile(
    r"^(?P<slug>[A-Za-z0-9][A-Za-z0-9._-]*)\.(?P<type>" + "|".join(TYPES) + r")\.md$"
)
KNOWN_PREFIX = re.compile(
    r"^\*\*(Feature|Fix|Change|Changed|Removed|Security|Deprecation|"
    r"Docs|Documentation|Test|Tests|Testing|Chore|CI)\b",
    re.IGNORECASE,
)
H2 = re.compile(r"^##\s+")
H2_UNRELEASED = re.compile(r"^##\s+Unreleased\s*$")


def project_root() -> Path:
    env = os.environ.get("LUCLI_PROJECT_ROOT")
    if env:
        return Path(env).resolve()
    return Path(__file__).resolve().parent.parent


def changelog_path(root: Path) -> Path:
    return root / CHANGELOG_NAME


def fragments_dir(root: Path) -> Path:
    return root / FRAG_DIR_NAME


def is_skipped_name(name: str) -> bool:
    return name.lower() in SKIP_NAMES or name.startswith(".")


def parse_fragment_name(name: str):
    match = FRAGMENT_NAME.match(name)
    if not match:
        return None
    return match.group("slug"), match.group("type")


def list_fragment_files(root: Path):
    directory = fragments_dir(root)
    if not directory.is_dir():
        return []
    files = []
    for path in sorted(directory.iterdir(), key=lambda p: p.name.lower()):
        if not path.is_file() or is_skipped_name(path.name):
            continue
        files.append(path)
    return files


def flatten(text: str) -> str:
    return re.sub(r"\s+", " ", text).strip()


def fragment_to_bullets(text: str, type_name: str) -> list[str]:
    text = text.strip()
    if not text:
        return []
    lines = text.splitlines()
    chunks: list[str] = []
    if any(line.startswith("- ") for line in lines):
        current: list[str] = []
        for line in lines:
            if line.startswith("- "):
                if current:
                    chunks.append(flatten(" ".join(current)))
                current = [line[2:].strip()]
            elif line.strip():
                current.append(line.strip())
        if current:
            chunks.append(flatten(" ".join(current)))
    else:
        chunks = [flatten(text)]

    bullets = []
    for chunk in chunks:
        body = chunk[2:].strip() if chunk.startswith("- ") else chunk
        if not KNOWN_PREFIX.match(body):
            body = f"**{TYPE_PREFIX[type_name]}:** {body}"
        bullets.append(f"- {body}")
    return bullets


def read_fragment_bullets(path: Path) -> list[str]:
    parsed = parse_fragment_name(path.name)
    if not parsed:
        raise SystemExit(f"invalid changelog fragment name: {path.name}")
    _, type_name = parsed
    bullets = fragment_to_bullets(path.read_text(encoding="utf-8"), type_name)
    if not bullets:
        raise SystemExit(f"changelog fragment is empty: {path.name}")
    return bullets


def sort_fragment_files(files: list[Path]) -> list[Path]:
    def key(path: Path):
        parsed = parse_fragment_name(path.name)
        if not parsed:
            return (len(TYPES), path.name.lower())
        slug, type_name = parsed
        return (TYPE_ORDER.get(type_name, len(TYPES)), slug.lower(), path.name.lower())

    return sorted(files, key=key)


def unreleased_bounds(lines: list[str]) -> tuple[int, int]:
    try:
        start = next(i for i, line in enumerate(lines) if H2_UNRELEASED.match(line))
    except StopIteration:
        raise SystemExit("CHANGELOG.md has no '## Unreleased' section")
    end = next((i for i in range(start + 1, len(lines)) if H2.match(lines[i])), len(lines))
    return start, end


def unreleased_bullets(root: Path) -> list[str]:
    path = changelog_path(root)
    if not path.is_file():
        return []
    lines = path.read_text(encoding="utf-8").split("\n")
    start, end = unreleased_bounds(lines)
    return [line for line in lines[start + 1 : end] if line.strip()]


def fragment_entries(root: Path) -> list[str]:
    files = list_fragment_files(root)
    invalid = [path.name for path in files if not parse_fragment_name(path.name)]
    if invalid:
        names = ", ".join(invalid)
        raise SystemExit(
            f"invalid changelog fragment name(s): {names} "
            f"(expected <slug>.<type>.md, types: {', '.join(TYPES)})"
        )
    entries = []
    for path in sort_fragment_files(files):
        entries.extend(read_fragment_bullets(path))
    return entries


def all_pending_entries(root: Path) -> list[str]:
    return unreleased_bullets(root) + fragment_entries(root)


def cmd_entries(root: Path) -> int:
    for line in all_pending_entries(root):
        print(line)
    return 0


def cmd_count(root: Path) -> int:
    print(len(all_pending_entries(root)))
    return 0


def insert_unreleased(lines: list[str], new_bullets: list[str]) -> list[str]:
    if not new_bullets:
        return lines
    start, end = unreleased_bounds(lines)
    existing = [line for line in lines[start + 1 : end] if line.strip()]
    merged = existing + new_bullets
    # Keep a blank line between Unreleased content and the next heading.
    after = lines[end:]
    if after and after[0].strip():
        after = [""] + after
    return lines[: start + 1] + merged + after


def delete_fragments(root: Path) -> list[Path]:
    deleted = []
    for path in list_fragment_files(root):
        path.unlink()
        deleted.append(path)
    return deleted


def write_changelog(root: Path, lines: list[str]) -> None:
    text = "\n".join(lines)
    if not text.endswith("\n"):
        text += "\n"
    changelog_path(root).write_text(text, encoding="utf-8")


def cmd_assemble(root: Path, keep: bool = False) -> int:
    bullets = fragment_entries(root)
    if not bullets:
        print("No changelog fragments to assemble")
        return 0
    lines = changelog_path(root).read_text(encoding="utf-8").split("\n")
    write_changelog(root, insert_unreleased(lines, bullets))
    deleted = [] if keep else delete_fragments(root)
    print(f"Assembled {len(bullets)} fragment(s) into ## Unreleased")
    if deleted:
        print("Deleted " + ", ".join(path.name for path in deleted))
    return 0


def move_unreleased_to_version(lines: list[str], version: str) -> tuple[list[str], int]:
    start, end = unreleased_bounds(lines)
    entries = [line for line in lines[start + 1 : end] if line.strip()]
    rest = lines[: start + 1] + [""] + lines[end:]
    if not entries:
        return rest, 0
    existing = next((i for i, line in enumerate(rest) if re.match(rf"^##\s+{re.escape(version)}\s*$", line)), None)
    if existing is not None:
        rest[existing + 1 : existing + 1] = entries
    else:
        at = start + 2
        rest[at:at] = [f"## {version}"] + entries + [""]
    return rest, len(entries)


def cmd_release(root: Path, version: str) -> int:
    if not re.fullmatch(r"\d+\.\d+\.\d+", version):
        raise SystemExit(f"[{version}] is not a release version (X.Y.Z)")
    bullets = fragment_entries(root)
    lines = changelog_path(root).read_text(encoding="utf-8").split("\n")
    if bullets:
        lines = insert_unreleased(lines, bullets)
        delete_fragments(root)
        print(f"Assembled {len(bullets)} fragment(s) into ## Unreleased")
    lines, moved = move_unreleased_to_version(lines, version)
    if moved == 0:
        print("No entries under ## Unreleased, CHANGELOG.md unchanged")
        return 0
    write_changelog(root, lines)
    print(f"Moved {moved} Unreleased entries to ## {version}")
    return 0


def classify_bump(entries: list[str]) -> str:
    major = minor = 0
    for entry in entries:
        normalized = entry.lower()
        if re.search(
            r"\[(major|breaking)\]|breaking[\s-]?change|(^|[^a-z])breaking([^a-z]|$)|incompatible",
            normalized,
        ):
            major += 1
        elif re.search(r"(^|[^a-z])removed([^a-z]|$)", normalized) and not re.search(
            r"^\s*-\s+\*\*(fix|docs?|documentation|test|tests|regression|chore|ci)\b",
            normalized,
        ):
            # "Removed" type/prefix is a major signal, matching scripts/release.sh.
            major += 1
        elif not re.search(
            r"\[patch\]|^\s*-\s+\*\*(fix|docs?|documentation|test|tests|regression|chore|ci|refactor|cleanup|contract clarification|hotfix|security)[: ]",
            normalized,
        ):
            minor += 1
    if major:
        return "major"
    if minor:
        return "minor"
    return "patch"


def cmd_suggest_bump(root: Path, value_only: bool = False) -> int:
    entries = all_pending_entries(root)
    suggestion = classify_bump(entries) if entries else "patch"
    if value_only:
        print(suggestion)
        return 0
    if not entries:
        print("No pending changelog entries. Defaulting to patch.")
    print(f"Suggested bump: {suggestion}")
    print(f"Entries scanned: {len(entries)}")
    return 0


def is_changelog_d_file(filename: str) -> bool:
    path = filename.replace("\\", "/")
    return path.startswith(f"{FRAG_DIR_NAME}/") and path.count("/") == 1


def evaluate_pr(files: list[dict], labels: list[str]) -> list[str]:
    errors = []
    label_names = {label.lower() for label in labels}
    has_skip_label = NO_CHANGELOG_LABEL in label_names
    changelog_touched = any(item.get("filename") == CHANGELOG_NAME for item in files)

    if changelog_touched:
        errors.append(
            "This pull request edits CHANGELOG.md. Add a file under changelog.d/ "
            "instead; the Release workflow writes CHANGELOG.md at release time."
        )

    fragments = []
    invalid = []
    for item in files:
        filename = item.get("filename") or ""
        status = (item.get("status") or "").lower()
        if not is_changelog_d_file(filename):
            continue
        name = filename.split("/")[-1]
        if is_skipped_name(name):
            continue
        if status in {"removed", "removed_file"}:
            continue
        if not parse_fragment_name(name):
            invalid.append(name)
        else:
            fragments.append(name)

    if invalid:
        errors.append(
            "Invalid changelog fragment name(s): "
            + ", ".join(invalid)
            + f". Use <slug>.<type>.md where type is one of: {', '.join(TYPES)}."
        )

    if not has_skip_label and not fragments:
        errors.append(
            "This pull request has no changelog fragment. Add changelog.d/<slug>.<type>.md "
            f"(types: {', '.join(TYPES)}), or add the '{NO_CHANGELOG_LABEL}' label "
            "if the change has no user-facing changelog entry."
        )
    return errors


def github_event() -> dict:
    path = os.environ.get("GITHUB_EVENT_PATH")
    if path and Path(path).is_file():
        return json.loads(Path(path).read_text(encoding="utf-8"))
    return {}


def pull_request_number(explicit: str | None) -> str | None:
    if explicit:
        return explicit
    event = github_event()
    number = (event.get("pull_request") or {}).get("number") or event.get("number")
    if number:
        return str(number)
    env = os.environ.get("GITHUB_PR_NUMBER") or os.environ.get("PR_NUMBER")
    return env


def repo_slug(explicit: str | None) -> str:
    if explicit:
        return explicit
    return os.environ.get("GITHUB_REPOSITORY") or "lucee/LuCLI"


def gh_json(args: list[str]):
    env = os.environ.copy()
    result = subprocess.run(
        ["gh", "api", "--paginate", *args],
        check=False,
        capture_output=True,
        text=True,
        env=env,
    )
    if result.returncode != 0:
        sys.stderr.write(result.stderr)
        raise SystemExit(result.returncode)
    text = result.stdout.strip()
    if not text:
        return None
    # --paginate may concatenate JSON arrays
    decoder = json.JSONDecoder()
    items = []
    offset = 0
    while offset < len(text):
        while offset < len(text) and text[offset].isspace():
            offset += 1
        if offset >= len(text):
            break
        obj, end = decoder.raw_decode(text, offset)
        if isinstance(obj, list):
            items.extend(obj)
        else:
            items.append(obj)
        offset = end
    return items


def cmd_check(repo: str, pr: str | None) -> int:
    number = pull_request_number(pr)
    if not number:
        raise SystemExit("changelog check needs a pull request number (set --pr or run in GitHub Actions)")
    files = gh_json([f"repos/{repo}/pulls/{number}/files"]) or []
    meta_items = gh_json([f"repos/{repo}/pulls/{number}"]) or []
    meta = meta_items[0] if meta_items else {}
    labels = [label.get("name", "") for label in meta.get("labels") or []]
    errors = evaluate_pr(files, labels)
    if errors:
        for error in errors:
            print(f"::error::{error}" if os.environ.get("GITHUB_ACTIONS") else f"error: {error}")
        return 1
    print(f"Changelog check passed for PR #{number}")
    return 0


def write_file(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def cmd_selftest() -> int:
    failures = []

    def check(name: str, condition: bool, detail: str = "") -> None:
        if not condition:
            failures.append(f"{name}: {detail}" if detail else name)

    check(
        "parse-ok",
        parse_fragment_name("151.fixed.md") == ("151", "fixed"),
    )
    check("parse-slug", parse_fragment_name("changelog-fragments.changed.md")[0] == "changelog-fragments")
    check("parse-bad-type", parse_fragment_name("151.bug.md") is None)
    check("parse-readme", parse_fragment_name("README.md") is None)

    bullets = fragment_to_bullets("**Fix: Title:** body", "fixed")
    check("keep-prefix", bullets == ["- **Fix: Title:** body"])
    bullets = fragment_to_bullets("A short note.", "fixed")
    check("add-prefix", bullets == ["- **Fix:** A short note."], str(bullets))
    bullets = fragment_to_bullets("- already a bullet\n- **Feature: Two:** yes", "added")
    check("multi", bullets == ["- **Feature:** already a bullet", "- **Feature: Two:** yes"], str(bullets))

    files = [
        {"filename": "src/Foo.java", "status": "modified"},
        {"filename": "changelog.d/12.fixed.md", "status": "added"},
    ]
    check("ok-fragment", evaluate_pr(files, []) == [])
    check(
        "missing",
        any("no changelog fragment" in error for error in evaluate_pr([{"filename": "src/Foo.java", "status": "modified"}], [])),
    )
    check(
        "skip-label",
        evaluate_pr([{"filename": "src/Foo.java", "status": "modified"}], ["no changelog"]) == [],
    )
    check(
        "changelog-edit",
        any("CHANGELOG.md" in error for error in evaluate_pr(
            [{"filename": "CHANGELOG.md", "status": "modified"}, {"filename": "changelog.d/1.fixed.md", "status": "added"}],
            [],
        )),
    )
    check(
        "changelog-edit-even-with-label",
        any("CHANGELOG.md" in error for error in evaluate_pr(
            [{"filename": "CHANGELOG.md", "status": "modified"}],
            ["no changelog"],
        )),
    )
    check(
        "bad-name",
        any("Invalid changelog fragment" in error for error in evaluate_pr(
            [{"filename": "changelog.d/notes.md", "status": "added"}],
            [],
        )),
    )
    check(
        "readme-only-not-enough",
        any("no changelog fragment" in error for error in evaluate_pr(
            [{"filename": "changelog.d/README.md", "status": "modified"}],
            [],
        )),
    )

    tmp = Path(tempfile.mkdtemp(prefix="lucli-changelog-test-"))
    try:
        os.environ["LUCLI_PROJECT_ROOT"] = str(tmp)
        write_file(
            tmp / "CHANGELOG.md",
            "# Changelog\n\n## Unreleased\n- **Fix: Existing:** already on main.\n\n## 0.7.0\n- **Feature: Old:** done.\n",
        )
        write_file(tmp / "changelog.d" / "README.md", "keep me\n")
        write_file(
            tmp / "changelog.d" / "90.security.md",
            "**Security: Example:** patched something.\n",
        )
        write_file(tmp / "changelog.d" / "12.fixed.md", "Test home isolation.\n")
        write_file(tmp / "changelog.d" / ".gitkeep", "")

        entries = all_pending_entries(tmp)
        check(
            "pending-order",
            entries == [
                "- **Fix: Existing:** already on main.",
                "- **Security: Example:** patched something.",
                "- **Fix:** Test home isolation.",
            ],
            str(entries),
        )
        check("count", len(entries) == 3)
        check("suggest-minor-security-fix-only", classify_bump(entries[1:]) == "patch", classify_bump(entries[1:]))
        check("suggest-with-feature", classify_bump(["- **Feature: Hello:** world"]) == "minor")
        check("suggest-removed", classify_bump(["- **Removed: API:** gone"]) == "major")

        rc = cmd_release(tmp, "0.8.0")
        check("release-rc", rc == 0)
        text = (tmp / "CHANGELOG.md").read_text(encoding="utf-8")
        check("released-section", "## 0.8.0" in text)
        check("moved-existing", "- **Fix: Existing:** already on main." in text)
        check("moved-security", "- **Security: Example:** patched something." in text)
        check("moved-fix", "- **Fix:** Test home isolation." in text)
        # Unreleased should be empty, 0.8.0 above 0.7.0
        unreleased, _ = unreleased_bounds(text.split("\n"))
        lines = text.split("\n")
        _, end = unreleased_bounds(lines)
        leftover = [line for line in lines[unreleased + 1 : end] if line.strip()]
        check("unreleased-empty", leftover == [], str(leftover))
        check("readme-kept", (tmp / "changelog.d" / "README.md").is_file())
        check("fragments-deleted", not (tmp / "changelog.d" / "12.fixed.md").exists())
        check("security-deleted", not (tmp / "changelog.d" / "90.security.md").exists())
        # 0.8.0 comes before 0.7.0
        check("order", text.index("## 0.8.0") < text.index("## 0.7.0"))

        # Second release with no pending entries should be a no-op.
        before = (tmp / "CHANGELOG.md").read_text(encoding="utf-8")
        rc = cmd_release(tmp, "0.8.1")
        check("empty-release-rc", rc == 0)
        check("empty-release-noop", (tmp / "CHANGELOG.md").read_text(encoding="utf-8") == before)

        # Merge into an already-present version section.
        write_file(
            tmp / "CHANGELOG.md",
            "# Changelog\n\n## Unreleased\n\n## 0.9.0\n- **Fix: Earlier:** already recorded.\n",
        )
        write_file(tmp / "changelog.d" / "1.added.md", "**Feature: New one:** hello.\n")
        cmd_release(tmp, "0.9.0")
        text = (tmp / "CHANGELOG.md").read_text(encoding="utf-8")
        check(
            "merged-into-existing",
            "- **Feature: New one:** hello." in text and "- **Fix: Earlier:** already recorded." in text,
            text,
        )
        check(
            "merged-order",
            text.index("- **Feature: New one:** hello.") < text.index("- **Fix: Earlier:** already recorded."),
            text,
        )
    finally:
        os.environ.pop("LUCLI_PROJECT_ROOT", None)
        shutil.rmtree(tmp, ignore_errors=True)

    if failures:
        print("changelog self-test failed:")
        for item in failures:
            print(f"  - {item}")
        return 1
    print("changelog self-test passed")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="LuCLI changelog fragments")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("entries", help="Print pending Unreleased bullets and fragment bullets")
    sub.add_parser("count", help="Print the number of pending changelog entries")
    assemble = sub.add_parser("assemble", help="Move fragments into ## Unreleased (not used by snapshots)")
    assemble.add_argument("--keep", action="store_true", help="Leave fragment files in place")
    release = sub.add_parser("release", help="Assemble fragments and move ## Unreleased into ## <version>")
    release.add_argument("version", help="Release version X.Y.Z")
    suggest = sub.add_parser("suggest-bump", help="Suggest major/minor/patch from pending entries")
    suggest.add_argument("--value-only", action="store_true")
    check = sub.add_parser("check", help="PR check: require a fragment and forbid CHANGELOG.md edits")
    check.add_argument("--pr", help="Pull request number")
    check.add_argument("--repo", help="owner/repo (default: GITHUB_REPOSITORY or lucee/LuCLI)")
    sub.add_parser("test", help="Run the built-in self-test")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    root = project_root()
    if args.command == "entries":
        return cmd_entries(root)
    if args.command == "count":
        return cmd_count(root)
    if args.command == "assemble":
        return cmd_assemble(root, keep=args.keep)
    if args.command == "release":
        return cmd_release(root, args.version)
    if args.command == "suggest-bump":
        return cmd_suggest_bump(root, value_only=args.value_only)
    if args.command == "check":
        return cmd_check(repo_slug(args.repo), args.pr)
    if args.command == "test":
        return cmd_selftest()
    raise SystemExit(f"unknown command: {args.command}")


if __name__ == "__main__":
    sys.exit(main())
