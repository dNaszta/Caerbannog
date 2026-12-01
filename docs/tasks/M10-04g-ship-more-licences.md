# Ship the licence texts of all notice-bearing runtime dependencies

Milestone: M10    Depends on: M10-04c (merged on the owner's word; this branch is cut from main, which already carries `prepareShippedNotices`)    Size: S

## Status
Step 1 (brief, architect, 2026-12-01, branch `M10-04g-ship-more-licences`, from main 0900bf26): brief written, scope confirmed against the real runtime classpath (`./gradlew --offline :desktopApp:dependencies --configuration jvmRuntimeClasspath`, same tree for `mcp-server` through `core`). Test and implementation not started. Nothing was built or tested in step 1.
Step 2 (tests first, test developer, 2026-12-01): four tests added to `ShippedNoticesTest` (expected list of 10 files incl. RE2J present in repo and shipped with equal bytes; each non-empty; every file in `licenses/` and every expected name appears in `THIRD_PARTY_NOTICES.md`; `package.yml` `paths:` contains `'THIRD_PARTY_NOTICES.md'` and `'licenses/**'`). Red as intended: 4 of 9 fail (files missing, not named, paths missing), the 5 older tests pass. Licence files not created. Senior developer: if the classpath re-check (scope 3) adds or renames a file, extend `expectedLicenceFiles` in the test and tell the architect.
Step 3 (build, senior developer, 2026-12-01): classpath re-checked (SLF4J resolves to 2.0.16; no new licence family: at.yawk lz4-java 1.12.0 is Apache-2.0 per its pom, Netty/Gson/Snappy/HKDF/JNA covered by `APACHE-2.0.txt`). Nine files added to `licenses/` with the names in `expectedLicenceFiles`, all copied byte for byte from a jar entry or an upstream tag (sources listed in `THIRD_PARTY_NOTICES.md`); nothing written from memory. `APACHE-2.0.txt` equals `META-INF/LICENSE` of proton-j and https://www.apache.org/licenses/LICENSE-2.0.txt. Note: java-keyring has no git tag for 1.0.4, so its LICENSE is read from commit 5ccf275893 ("release 1.0.4"). Nothing is "not verified". `package.yml`: `paths:` (push only, the workflow has no pull_request trigger) gained the two lines; the Linux notices check step now loops over every file in `licenses/`. `:desktopApp:test` green (ShippedNoticesTest 9 of 9). `createDistributable` run on macOS: all 10 files are under `Caerbannog.app/Contents/app/resources/licenses`; the JRE ships its own `runtime/Contents/Home/legal`. Open for the architect: Netty 4.2.19 upstream `NOTICE.txt` (not in the jars) refers to per-component licence files of bundled code; not shipped, decision needed (Open point 2).
Step 4 (verify, test developer, 2026-12-01): pass with one finding. Diff main..HEAD touches only `licenses/`, `THIRD_PARTY_NOTICES.md`, `package.yml`, `ShippedNoticesTest`, docs. Byte-exact (cmp): APACHE-2.0 = proton-j `META-INF/LICENSE` and apache.org; NOTICE-proton-j = jar `META-INF/NOTICE`; JKEYCHAIN = jar `META-INF/LICENSE.txt`; ZSTD-JNI = luben/zstd-jni tag v1.5.7-21 `LICENSE`; DBUS-JAVA = hypfvieh/dbus-java tag dbus-java-parent-4.2.1 `LICENSE`; SLF4J = slf4j-api-2.0.16 jar entry only in the working tree (see finding). Finding (major-ish, architect decides): jar entry of SLF4J is CRLF; the working file is CRLF but the committed blob is LF (`~/.gitconfig` core.autocrlf=input, no `.gitattributes`), so CI/fresh clones ship LF and the text is not byte-exact to the jar. Proposal: add `.gitattributes` with `licenses/** -text` and re-add the file from the jar (or accept LF and say so in the notices). The tests cannot see this (repo and shipped copies come from the same checkout). `package.yml`: YAML parses (ruby; actionlint not installed); loop with here-string and `|| { ...; exit 1; }` is safe under `bash -e`/pipefail; relies on the repo checkout being the working directory (same as the existing step). `:desktopApp:test` green, ShippedNoticesTest 9/9. Mutation: deleting ZSTD-JNI-LICENSE.txt (2 tests red), renaming DBUS-JAVA-LICENSE.txt in THIRD_PARTY_NOTICES.md (1 red), removing `licenses/**` from package.yml (1 red); all restored, tree clean. Not run: package.yml on CI, Linux package listing, java-keyring/secret-service/paho/RE2J upstream cmp.

## Goal
`licenses/` holds, for every dependency that is on the runtime classpath of the installer, the full licence text that the licence asks to be redistributed with binaries (and the upstream NOTICE text where Apache-2.0 section 4(d) applies); `THIRD_PARTY_NOTICES.md` names each file; `ShippedNoticesTest` fails if a listed file is missing or not shipped; `package.yml` runs when the notices change.

## Why
Spec: MIT product, permissive dependencies only (`THIRD_PARTY_NOTICES.md`). BSD-2/3, MIT and EDL require the copyright notice and licence text in binary redistributions; Apache-2.0 requires the licence text and the NOTICE contents. M10-04c shipped only RE2/J. Review of M10-04c (2026-11-27) opened this follow-up.

## Scope
In:
1. Files in `licenses/`, one per licence family or per component where the copyright line differs (the copyright holder is part of a BSD/MIT notice, so one generic text is not enough):

| File (proposed) | Covers | Source to read (record exact URL or jar entry in the notices file) |
| --- | --- | --- |
| `APACHE-2.0.txt` | Kotlin, kotlinx, Compose, Skiko, AndroidX/JetBrains libs, Ktor, Netty, Gson, Snappy-java, LZ4-java, HKDF, Proton-J, RabbitMQ stream client and credentials, JNA (Apache option), JSpecify, error_prone_annotations, JetBrains annotations | canonical text from apache.org; compare with `META-INF/LICENSE` in `proton-j-0.35.0.jar` and `jna-5.13.0.jar` |
| `NOTICE-proton-j.txt` | Apache Qpid Proton-J NOTICE | `META-INF/NOTICE` of `proton-j-0.35.0.jar` (the jar has it; also `META-INF/DEPENDENCIES`, not needed) |
| `PAHO-EDL-1.0.txt` | Eclipse Paho MQTT 5 client 1.2.5 (EDL 1.0, BSD-3-Clause with Eclipse copyright line) | `about.html` in `org.eclipse.paho.mqttv5.client-1.2.5.jar` points to the licence; take the EDL text from eclipse.org/org/documents/edl-v10.php and the tag `v1.2.5` of eclipse/paho.mqtt.java |
| `JAVA-KEYRING-LICENSE.txt` | java-keyring 1.0.4 | upstream repo (javakeyring/java-keyring) tag for 1.0.4, and its pom |
| `JKEYCHAIN-LICENSE.txt` | jkeychain 1.1.0 | `META-INF/LICENSE.txt` of `jkeychain-1.1.0.jar` (present) |
| `ZSTD-JNI-LICENSE.txt` | zstd-jni 1.5.7-21 (BSD-2-Clause) | upstream repo (luben/zstd-jni) tag `v1.5.7-21`; the jar has no licence entry |
| `DBUS-JAVA-LICENSE.txt` | dbus-java-core and dbus-java-transport-native-unixsocket 4.2.1 (MIT) | upstream repo (hypfvieh/dbus-java) tag, and the pom |
| `SECRET-SERVICE-LICENSE.txt` | de.swiesend secret-service 1.8.1-jdk17 (MIT) | upstream repo (swiesend/secret-service) tag, and the pom |
| `SLF4J-LICENSE.txt` | slf4j-api (MIT; versions 1.7.x and 2.0.x are on the tree, Gradle resolves one: record which) | `META-INF/LICENSE.txt` in the `2.0.x` jar |

2. Further runtime-classpath components the architect found and must be covered (by `APACHE-2.0.txt` unless the check says otherwise): `at.favre.lib:hkdf`, `at.yawk.lz4:lz4-java` (the `at.yawk` fork of lz4-java: confirm Apache-2.0 from its pom), `com.google.code.gson`, `error_prone_annotations`, Snappy, Netty (check its NOTICE; Netty ships no NOTICE entry in the 4.2.19 jars we inspected, but the upstream repo has `NOTICE.txt`: read it and decide per Open point 2), `jna-platform`.
3. Re-check the classpath at the start of the task (versions move) and list in `THIRD_PARTY_NOTICES.md` any component whose licence is not in the table. A component whose licence cannot be verified from a jar, pom or upstream tag is not guessed: write "not verified" next to it in the Status and tell the architect.
4. `THIRD_PARTY_NOTICES.md` refers to each file by name and states, as for RE2/J, where each text was read and the date.
5. `package.yml` `paths:` gains `'THIRD_PARTY_NOTICES.md'` and `'licenses/**'`.
6. `ShippedNoticesTest`: one explicit expectation of the file names above (a list in the test), each must exist in the repo `licenses/` and in `shippedNoticesDir/licenses` with equal bytes and be non-empty; plus a test that every file name in `licenses/` appears in `THIRD_PARTY_NOTICES.md` (so a text is never shipped unexplained). The existing "every file in licenses is shipped unchanged" test stays.
Out: new dependencies, changing versions, licence texts for test-only dependencies (not shipped), the OpenJDK runtime's own licence files (jpackage ships the JRE `legal/` folder itself; confirm by looking in `createDistributable` output and say so in Status), `mcp-server` distribution (still not an installer artefact, M10-04c open point stays open).

## Acceptance
- BDD: none (packaging, no user-visible behaviour; same as M10-04c).
- Unit: `desktopApp/src/test/kotlin/dev/caerbannog/desktopapp/ShippedNoticesTest.kt`, new tests red first: expected-file list present and shipped, non-empty, every licence file named in `THIRD_PARTY_NOTICES.md`.
- Manual (record in Status): `./gradlew :desktopApp:createDistributable` on the current OS lists all files under `resources/licenses`.
- CI: `package.yml` path filter contains the two new lines; the existing notices check step lists the new files if it enumerates files (read it; extend only if it does).

## Design notes
Plain text files only, copied unchanged by the existing Sync task `prepareShippedNotices`; no Gradle change expected. Do not edit licence texts (no reformatting, no added headers); put provenance in `THIRD_PARTY_NOTICES.md`, not in the licence files, so the shipped text stays upstream-exact. Texts come only from jars, POMs or upstream tags (never from memory); record the URL or jar entry and the date. File names are ASCII, no spaces.

## UX
None. (A notices view in the app is not in scope; the files are in the installer's resources folder.)

## MCP
None (internal, packaging): no product capability.

## Open points and decisions
Owner said "use recommended"; decided by the architect:
1. One Apache-2.0 text for all Apache components instead of one copy per component. Recommended and decided: Apache-2.0 carries no per-project copyright line, so one file is enough; notices that differ go to separate NOTICE files.
2. Netty (and others) that publish a NOTICE only in the source repository, not in the jar: ship it if upstream marks NOTICE as required by the licence of that project (Apache-2.0 4(d) applies to a NOTICE file "in the Work"); a binary jar without NOTICE means there is none to carry. Decided: ship only NOTICE texts that exist in the published jar of the version we use; if the upstream tag has one the jar lacks, record that in Status and ship it as well (cheap, safe). No product decision involved.
3. JNA is dual-licensed (Apache-2.0 or LGPL-2.1+); the app uses the Apache option (already in `THIRD_PARTY_NOTICES.md`); only the Apache text ships.
4. Paho is offered under EPL-2.0 or EDL-1.0; the app uses EDL (already in notices); only the EDL text ships.
5. Unverified: licence of `at.yawk.lz4:lz4-java` fork (assumed Apache-2.0 like the original; must be read from the pom), and the licence texts of java-keyring and secret-service (no jar entry; read from the upstream tags). Mark "not verified" if the tag or pom cannot be read.
No question goes to the owner.

## Definition of done
Test first and red for the right reason; all files present with provenance noted; `:desktopApp:test` green; `createDistributable` listing recorded; `package.yml` filter updated; no unrelated change; Status lines updated by each step (test developer, senior developer, verify, architect review).
