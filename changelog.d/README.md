# Changelog fragments

Add a fragment in this directory instead of editing `CHANGELOG.md`. That way pull requests no longer conflict on the same changelog lines. Every user-facing change still gets a human-written entry.

The Release workflow assembles these files into the `## <version>` section of `CHANGELOG.md`. Snapshot publishes do not touch the changelog.

## File name

```
changelog.d/<slug>.<type>.md
```

- `slug` is the pull request number when you know it (`151`), or a short kebab-case name (`test-home-isolation`).
- `type` is one of:

| Type | Used for | Changelog prefix if you omit one |
| --- | --- | --- |
| `added` | New user-facing behaviour | Feature |
| `changed` | A change in existing behaviour | Change |
| `fixed` | A bug fix | Fix |
| `removed` | A removed feature or breaking removal | Removed |
| `security` | A security fix | Security |
| `deprecated` | A deprecation | Deprecation |
| `docs` | Documentation only, when it is worth noting | Docs |

Examples: `changelog.d/151.fixed.md`, `changelog.d/changelog-fragments.changed.md`.

Do not put other files here. `README.md` is ignored.

## File content

Write the bullet text in the same style as `CHANGELOG.md`: a bold title and a short description. A leading `- ` is optional.

```markdown
**Fix: Test Suite No Longer Writes Into the Developer's LuCLI Home:** The subprocess tests now use a temporary LuCLI home, so `mvn test` no longer writes into `~/.lucli`.
```

If the text has no `**Type:**` prefix, the assembler adds one from the file name. One file is normally one bullet. Several lines in the same file are flattened into that bullet. Multiple bullets in one file are allowed if each line starts with `- `.

## When you do not need a fragment

Apply the `no changelog` label (typos in comments, CI-only wiring, refactors with no user-facing change, and similar).

## Commands

```bash
python3 scripts/changelog.py test           # self-test
python3 scripts/changelog.py entries        # pending Unreleased bullets plus fragments
python3 scripts/changelog.py count
python3 scripts/changelog.py suggest-bump
python3 scripts/changelog.py assemble       # preview: move fragments under ## Unreleased
python3 scripts/changelog.py release 0.8.0  # used by the Release workflow
```
