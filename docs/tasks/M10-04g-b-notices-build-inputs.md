# Shipped notices: Gradle inputs so edits are noticed

Milestone: M10    Depends on: M10-04g (merged, main 18bec973)    Size: S (under half a day)

## Status
Step 1 (brief, architect, 2026-12-01, branch `M10-04g-b-notices-build-inputs`, from main 18bec973): brief written. Nothing built or tested in step 1. Open points decided by the architect ("use recommended"); no product question.

## Goal
Editing a shipped notice (`licenses/*`, `THIRD_PARTY_NOTICES.md`) or `.gitattributes` makes `:desktopApp:test` run again instead of reporting up-to-date, and a local `createDistributable` picks up a changed notice without `--rerun-tasks`.

## Why
Follow-ups F1 and F4 of `docs/tasks/M10-04g-ship-more-licences.md`. Step 7 of that brief saw the test task stay up-to-date after a licence-only edit, so the byte-equal check can be skipped by Gradle and give false comfort. Spec: product rule "licence texts ship in every installer" (M10-04c).

## Scope
In:
- F1: in `desktopApp/build.gradle.kts`, `tasks.test` declares as inputs the output of `prepareShippedNotices` (it carries the notices and `licenses/`) and `rootProject.file(".gitattributes")`. The test also reads `.github/workflows/package.yml` and the repo `licenses/` directly, so declare `rootProject.file("licenses")`, `rootProject.file("THIRD_PARTY_NOTICES.md")` and the workflow file too if the red check shows they are not covered (the Sync output already covers the first two; the test compares them with the repo copy, so the repo copy must be an input as well: the Sync task's own inputs are enough because it reruns when they change and then its output changes; verify, do not assume).
- F4: try one line first: make `prepareAppResources` (matched by name, as today) declare the `prepareShippedNotices` output as an input. If the red check below does not work after a short try, do not dig: document `--rerun-tasks` in `docs/DEVELOPING_ON_FEDORA.md` ("after editing licenses/ or THIRD_PARTY_NOTICES.md, run createDistributable with --rerun-tasks") and say so in Status. Local nuisance only: CI builds clean.
Out: F2 and F3 (checks below, no work); new tests; changes to licence texts; any change to `package.yml`; trimming tests (see recommendation, owner decides).

## Acceptance
- No new BDD scenario and no new test. This is build wiring; the existing `ShippedNoticesTest` is the check.
- Red check F1 (record in Status): run `./gradlew :desktopApp:test`, then append one byte to a copy-tracked file such as `licenses/APACHE-2.0.txt` only in the working tree and run again: the test task must execute (not UP-TO-DATE). The shipped copy is rebuilt by the Sync, so the test then passes; to see it fail, edit the shipped copy under `desktopApp/build/shippedResources/common/licenses/` instead and run `:desktopApp:test` with `prepareShippedNotices` skipped is not needed: simply record that touching `.gitattributes` (add and remove a blank line) and `licenses/*` each make the test task run. Revert every edit.
- Red check F4: change one byte in a licence file, run `./gradlew :desktopApp:createDistributable` (no `--rerun-tasks`), and `cmp` the file under the distributable's `resources/licenses` with the repo file: equal. If not achievable, the docs line is the deliverable.
- Checks to record, not work:
  - F2 (Windows, `core.autocrlf=true`): on a Windows checkout or the Windows CI runner, `git ls-files --eol licenses/` shows `attr/-text` and the `i/` and `w/` columns agree for `SLF4J-LICENSE.txt` and `NOTICE-snappy-java.txt` (`crlf`), and `./gradlew :desktopApp:test` is green. If no Windows machine is at hand, record "not checked" and leave it for the first Windows packaging run.
  - F3 (CI): the first push to main touching `licenses/**` or `THIRD_PARTY_NOTICES.md` (or a manual `workflow_dispatch`) runs `package.yml`; record the run link and whether the Linux `for f in licenses/*` loop passed. Until then M10-04g stays "merged, CI unproven".
- `./gradlew :desktopApp:test` green; whole suite once before merge (`task test`).

## Design notes
Module `desktopApp`, Gradle only. Declare inputs with `inputs.files(...)` / `inputs.file(...)` and `.withPropertyName(...)` for readable `--info` output. Prefer the Sync output (`prepareShippedNotices.map { it.outputs.files }`) over duplicating path strings. No broker involved.

## UX
None.

## MCP
None (UI-only / internal): build wiring, no product capability.

## Open points
Decided: F4 gets one try, then docs (recommendation above). F2 and F3 are recorded checks, not blockers for the build change.

## Recommendation on `ShippedNoticesTest` (12 tests), for the owner, not part of this task
Honest view: it is slightly more than needed but each test is cheap, deterministic, file-only and has caught real faults (5 of 12 were red in M10-04g round 1). Not worth a rewrite. If the owner wants it smaller, in order of value of removing:
1. `every licence file in the repo licenses folder is shipped unchanged` overlaps with `every expected licence file is in the repo and shipped with equal bytes` (the first covers any file, the second the named list): keep the first, fold the second's "must exist" into the list check, or drop the equal-bytes half of the second.
2. `every expected licence file is not empty`: the equal-bytes tests plus "exists" already make an empty file visible in review; drop.
3. `gradle build points the packaging at the app resources root`: asserts strings in the build script, brittle and low value because `app resources contain ...` tests already fail if the wiring is gone; drop.
4. `app resources contain the RE2J licence` is a subset of the shipped-unchanged test plus the BSD text check; drop or keep only for the BSD wording.
Keep: notices equal to the repo copy, the all-files-shipped check, every file named in the notices, the package.yml filter, `.gitattributes` and the SLF4J CRLF guard (they protect the two real byte-exactness traps), and the Netty check. That would take 12 to about 8 with no loss of protection.

## Definition of done
F1 red check recorded; F4 fixed or documented; F2 and F3 recorded (or marked not checked with reason); no unrelated change; Status updated; whole suite once.
