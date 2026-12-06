# Ship THIRD_PARTY_NOTICES.md and the licence texts in the installers

Milestone: M10    Depends on: M10-04 step 3 (RE2/J on the runtime classpath)    Size: S

## Status

**Closed 2026-12-06: merged to main (f930f005, 2026-11-27), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.
Step 5 (review, architect, 2026-11-27, HEAD 2bd627cb): ACCEPTED WITH FOLLOW-UPS. Sync task, lazy `tasks.matching` wiring, `appResourcesRootDir`, notices wording and the here-string CI step are right; nothing else changed in the diff (6 files); M10-04d unaffected. Follow-ups: `package.yml` path filter lacks `THIRD_PARTY_NOTICES.md` and `licenses/**` (minor); licence texts of the other notice-bearing dependencies (Paho EDL, java-keyring, jkeychain, zstd-jni BSD; dbus-java, SLF4J MIT; Apache-2.0 NOTICE files) are not in `licenses/` (follow-up `M10-04g`, below). Not run by the architect: Gradle, tests, packaging; the CI step has never run on real CI (first run on main is the proof).
Round 1 fix (2026-11-27, senior developer): MAJOR finding fixed, the two greps in the `package.yml` notices check read a here-string instead of a pipe (no SIGPIPE 141 under pipefail); simulated with a 12000-line list under `bash -e -o pipefail`: pass case rc 0, missing file rc 1; YAML parses (ruby).
Step 4 (verify, test developer, 2026-11-27, HEAD 49f86e37): code and local packaging PASS; one MAJOR finding in the new `package.yml` step (`echo "$list" | grep -q` under GitHub's `bash -e -o pipefail`: grep -q exits at the first match, echo gets SIGPIPE, the pipeline returns 141 and the step fails although the file is present; reproduced locally with a 400 KB list; fix: `grep -q ... <<< "$list"` or write the list to a file and `grep -q pattern file`, or drop pipefail with `set +o pipefail`). Clean `:desktopApp:clean :desktopApp:test`: 224 of 224 green (5 of 5 `ShippedNoticesTest`); `prepareAppResources --dry-run` lists `prepareShippedNotices`; `createDistributable` on macOS: `Caerbannog.app/Contents/app/resources/THIRD_PARTY_NOTICES.md` and `licenses/RE2J-LICENSE.txt` present, byte-equal to the root files.
Step 3 done (2026-11-27, senior developer): `prepareShippedNotices` Sync task, `appResourcesRootDir`, `prepareAppResources` and `test` wiring; 5 of 5 `ShippedNoticesTest` and the whole `:desktopApp:test` green; `createDistributable` on macOS ships both files in `Caerbannog.app/Contents/app/resources` (`THIRD_PARTY_NOTICES.md`, `licenses/RE2J-LICENSE.txt`); Linux CI check added to `package.yml` (not run here); Windows and Linux installers not built here. Step 4 (verify) and step 5 (review) next.
Step 2 done; step 2b (architect ruling, see below): test contract changes to a build-dir copy, tests must be adapted before step 3. Step 2 done (2026-11-27, test developer, branch `M10-04c-ship-third-party-notices`): `desktopApp/src/test/kotlin/dev/caerbannog/desktopapp/ShippedNoticesTest.kt`, 5 tests red. Adapted to architect ruling 4 (2026-11-27): tests read the `shippedNoticesDir` system property (only that property is wired in `tasks.test`; `dependsOn(prepareShippedNotices)`, the Sync task, `appResourcesRootDir` and `prepareAppResources` wiring are left to the senior developer), compare bytes with the repo root files, assert the build file has `appResourcesRootDir` and `prepareShippedNotices`, and that `THIRD_PARTY_NOTICES.md` mentions `shippedResources`. Packaged-app check on the current OS is by hand in step 3.

## Architect ruling (2026-11-27)
1. **No committed duplicates.** Overruled: the byte-equal copies in `desktopApp/appResources/common` are not committed. In `desktopApp/build.gradle.kts` register a `Sync` task (name `prepareShippedNotices`) that copies `rootProject.file("THIRD_PARTY_NOTICES.md")` and `rootProject.file("licenses")` into `layout.buildDirectory.dir("shippedResources/common")` (keep `licenses/` as a subfolder), and set `compose.desktop.application.nativeDistributions.appResourcesRootDir` to `layout.buildDirectory.dir("shippedResources")` (Compose copies `common/` into every OS). Wire the task so no packaging path can skip it: `prepareAppResources` (and so run, createDistributable and package*) `dependsOn(prepareShippedNotices)`; check with `./gradlew :desktopApp:prepareAppResources --dry-run` that the task is listed. Reason: one source of truth, no drift to guard.
2. **mcp-server: no change.** Its build only has the `application` plugin (`run`); package.yml builds only `:desktopApp` installers, so no mcp-server artefact is distributed. Revisit (new brief) the day a mcp-server distribution is published.
3. **No licence text to link.** There is no About or licence UI in production code; the spec forbids a new screen here. The files in the installer are enough for the BSD notice; an About link needs the owner (@needs-decision, not blocking).
4. Test developer to adapt `ShippedNoticesTest`: `tasks.test { dependsOn(prepareShippedNotices); systemProperty("shippedNoticesDir", <task destinationDir>/common) }`; tests read that property (not `appResources/common`) and compare bytes to the repo root files; the "gradle build points at appResourcesRootDir" test stays and also asserts the build file contains `prepareShippedNotices`; the test about `THIRD_PARTY_NOTICES.md` should look for `shippedResources` (or the task name) instead of `appResources`. Add one test that a missing licenses file fails (e.g. every file in root `licenses/` is present in the dir, already there).
5. Senior developer: step 3 by hand on the current OS (`./gradlew :desktopApp:createDistributable`, then find the files under the app `resources` dir: macOS `Caerbannog.app/Contents/app/resources`, Windows `app\resources`, Linux `lib/app/resources`; record the path in the commit message). Other OS: `package.yml` runs the same task; optionally add a CI step on the Linux job listing the resources folder of the built `.deb`/`.rpm` (`dpkg -c`, `rpm -qlp`) and failing if `THIRD_PARTY_NOTICES.md` is absent. jpackage cannot cross-build, so do not try. Note `licenseFile = LICENSE` is a separate installer licence and stays.

## Goal
Every installer (`.dmg`, `.msi`, `.rpm`, `.deb`) contains `THIRD_PARTY_NOTICES.md` and the `licenses/` folder (at least `RE2J-LICENSE.txt`), so the BSD-3-Clause notice requirement is met for binary redistribution.

## Why
Today `desktopApp/build.gradle.kts` passes only `licenseFile = LICENSE`; the notices live in the repo only. RE2/J (BSD-3-Clause) and the other notice-bearing dependencies need the notice in binaries. Found in M10-04 step 2 (architect ruling 4).

## Scope
In: copy the two items into the app resources (`compose.desktop` `appResourcesRootDir` or a resources directory read at run time) and make them reachable, for example from the About or licence text if one exists (do not add a new screen); a build check that the packaged app contains them (a Gradle task test or a packaging CI step on one OS).
Out: changing which dependencies are used; a new About screen (needs the owner).

## Acceptance
- A test (Gradle verification or unit test over the resource list) fails when `THIRD_PARTY_NOTICES.md` or `licenses/RE2J-LICENSE.txt` is missing from the app resources.
- Packaged on the current OS: the files are present in the installed app directory (record the path in the commit message; other OS by `package.yml`).

## Design notes
`desktopApp` build only; no production code in `core`. jpackage cannot cross-build, so only the current OS is checked by hand.

## UX
None.

## MCP
None (internal, packaging).

## Open points
Whether `mcp-server` has a distributed artefact that needs the same files: not checked.

## Definition of done
Test first; no unrelated change; `THIRD_PARTY_NOTICES.md` mentions where the notices are shipped.

## Follow-up M10-04g (briefed by the architect, 2026-11-27; now its own brief: `docs/tasks/M10-04g-ship-more-licences.md`, which wins over the paragraph below)
Goal: `licenses/` holds the licence text for every notice-bearing shipped dependency, not only RE2/J: Paho (EDL 1.0 BSD-3-Clause), java-keyring, jkeychain, zstd-jni (BSD), dbus-java, secret-service, SLF4J (MIT), plus Apache-2.0 text and any upstream NOTICE files for the Apache components; the test `ShippedNoticesTest` gains one file check per added text; read each licence from the upstream tag or pom and record where, as done for RE2/J. Size S, depends on `M10-04c`. Also add `THIRD_PARTY_NOTICES.md` and `licenses/**` to the `package.yml` path filter (one line).
