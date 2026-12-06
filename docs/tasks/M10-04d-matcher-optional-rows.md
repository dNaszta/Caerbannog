# Optional live rows for the access matcher

Milestone: M10    Depends on: M10-04 part A (accepted)    Size: S

## Status

**Closed 2026-12-06: merged to main (a05d0daa, 2026-11-27), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.
Step 5 architect review (2026-11-27, HEAD 9f30ebbf): ACCEPTED with one follow-up note (no brief). Engine check is exact (a brace escape with a nonzero first digit and 3 or more hex digits is a value above FF; `\x{ff}`, `\x{00e9}`, `\xE9` pass) and conservative only for `\\x{100}` (answer "could not be read", safe, tested). Test tooling is bounded (30 s leader wait on the condition, skip of names over 255 bytes for AMQP objects only); the oldest-image class has tag `broker` and no `Spike` in its name, so it runs in `brokerTest` and `BrokerTestSplitGuardTest` stays valid. Note: the extra container (4.0.9, 266 rows) adds to the `brokerTest` half, whose 25 min limit was set at 915 s; nobody measured the added time. Read `TEST DONE` for `RealBrokerAccessMatchOldestImageTest` at the next CI run on main and raise the limit (CLAUDE.md, root `build.gradle.kts`, `ci.yml`) only if the half gets within about 20 percent of 25 min.
Step 4 VERIFIED (test developer, 2026-11-27, HEAD 36169b7e plus one test commit): PASS, no finding. core 3992, data-rabbit 1108, mcp-server 45, ui 1450, desktopApp 219, acceptance-tests 2160 (1178 skipped by tag): 0 failed. Live `RealBrokerAccessMatchTest` (4.4.1) and `RealBrokerAccessMatchOldestImageTest` (4.0.9): 262 of 262 rows asked, 0 disagreements on both (the assertion is `failures.isEmpty()` over broker and matcher sides; it failed with exactly 1 disagreement, NEW-119, before step 3). NEW-119 now Unreadable. New `PatternEngineTest` edge test (9 of 9 green): `\x{c3}`, `\xE9`, `\x{00e9}`, `\x{0000e9}`, `\x{00000000FF}`, `\x{0}`, `[\x{e9}-\x{ff}]` compile; `\x{100}`, `\x{000100}`, `\x{FFFFFFFF}`, `\x{1000000000000}`, `\x{100}` in a class, `\x{1F600}`, and a pattern ending in `\x{`, `\x{1`, `\x{}` are rejected; `\\x{100}` (escaped backslash) is rejected too, as documented (conservative). Changed files of the branch against main are only the expected ones (fixture rows, engine, tests, docs).

Step 2 follow-up (test developer, 2026-11-27): `PatternEngineTest` `a character value above FF is rejected, one up to FF is read` added for the ruling on NEW-119 (red on the current engine for the four rejected patterns; the three readable ones compile). NEW-119 stays red in `AccessMatcherTest` (expected Unreadable, got NoMatch). No production code changed.

Step 2 DONE (test developer, 2026-11-27, branch `M10-04d-matcher-optional-rows`). 29 rows `NEW-101` to `NEW-129` (pattern lengths 256 to 5002, names of 255 and 256 bytes, `\x{100}`, `\x{e9}`, `\D` and `\s` with non-ASCII names) measured on 4.4.1, and the whole table of 266 rows run on 4.0.9 (`RealBrokerAccessMatchOldestImageTest`, the oldest pinned 4.x image). Results are in spec "Pattern engine rows (M10-04 part A)" and `M10-00-spike-results.md`. ONE disagreement: NEW-119 `\x{100}` (broker: 400 `invalid_regexp`; matcher: no match; expected: "could not be read"), red on both images, for step 3 (senior developer fixes the matcher or the architect rules it a `KnownDivergences` entry). `Re2jPatternEngine` never threw anything but `PatternSyntaxException` for about 100 hostile patterns (`PatternEngineTest`, 2 new tests, green), so no catch is needed. Differences between images are listed by id in the oldest-image class (NEW-065 `(?i)`, NEW-118 5002 characters). Open for the architect: the matcher's 256-character limit is not a broker limit (the broker takes 4000 characters), and a stream name of 255 ASCII characters fails in the Java stream client ("Not leader available", cause not found).

Step 2 architect rulings (2026-11-27, no owner decision needed):
1. NEW-119 `\x{100}`: an ENGINE-level rejection in `Re2jPatternEngine.compile`, not a `KnownDivergences` entry. Reason: `KnownDivergences` is keyed by a name property (`DivergenceWhen`) and this difference does not depend on the name; the adapter already decides that RE2/J reads Latin-1 byte characters, so a code point above FF has no meaning there, and Erlang `re` without UTF mode refuses it at store time (400 `invalid_regexp`), so "could not be read" is the exact broker answer, not a conservative one. Senior developer writes: in `Re2jPatternEngine`, before `Pattern.compile`, a private check (a `Regex` for a brace escape `\x{` + optional zeros + 3 or more hex digits + `}`, i.e. a value above FF, also inside a class such as `[\x{100}-\x{200}]`); on a hit return `PatternCompilation.Rejected`. `\x{e9}`, `\x{c3}`, `\x{00e9}` and `\xE9` stay compiled (NEW-120 and NEW-121 keep agreeing). `\\x{100}` (escaped backslash) is rejected too: conservative, accepted, no parsing. Catch nothing new. Red tests: `AccessMatchCasesTest` (the NEW-119 row, offline), and the NEW-119 row of `RealBrokerAccessMatchTest` and `RealBrokerAccessMatchOldestImageTest` (live; no test code change expected). The test developer adds before step 3 one `PatternEngineTest` case named `a character value above FF is rejected, one up to FF is read` (`\x{100}`, `\x{0100}`, `\x{10FFFF}`, `[\x{100}-\x{200}]` rejected; `\x{e9}`, `\x{00e9}`, `\xe9` compiled), red on the current engine.
2. Pattern limit: keep `AccessLimits.MAX_PATTERN` = 256. `AccessQuestion.kt` and the spec already call it the matcher's work bound, not the broker's; no doc claims otherwise. Over 256 the answer is "could not be read", which is safe, and the rows keep both answers. Raising it needs rows on 4.1 to 4.3 (4.0.9 stores 5002 characters, 4.4.1 refuses) for no user need. No follow-up.
3. Stream "Not leader available" at 255 or 256 ASCII characters: not a matcher matter (the matcher never opens a stream). It matters for the app only if its own stream reading hits it; names that long are unrealistic and a user would see the existing stream error state. Stays recorded as unexplained in the spec; NO follow-up brief now; open one if it shows in the app or the dev seed.
4. 4.0.9 against 4.4.1: nothing beyond what the matcher does. NEW-118 (over 256) and NEW-065 (`(?i)` with a non-ASCII name, a `KnownDivergences` entry) both give "could not be read", so it is right on both images. The oldest-image class stays as a broker-tag regression run. 4.1 to 4.3 stay unmeasured.

Step 3 (senior developer): ruling 1 only; run `:core:jvmTest`, `:data-rabbit:test`, then `:data-rabbit:brokerTest --tests '*AccessMatch*'` once at the end.

Step 3 DONE (senior developer, 2026-11-27): ruling 1 in `Re2jPatternEngine.compile`: a private check rejects a brace escape `\x{` + zeros + 3 or more hex digits + `}` (above FF, also in a class) before `Pattern.compile`; `\x{e9}`, `\x{c3}`, `\x{00e9}`, `\xE9` still compile; `\\x{100}` is rejected too (conservative); no new catch. `PatternEngineTest` (all seven patterns) and `AccessMatcherTest` NEW-119 green; `:core:jvmTest`, `:data-rabbit:test`, `:mcp-server:test` green; `RealBrokerAccessMatchTest` (4.4.1) and `RealBrokerAccessMatchOldestImageTest` (4.0.9) green, 0 disagreements. Step 4 (verify) and step 5 (review) next.

## Goal
The known limits of `AccessMatcher` are measured on the live broker or stay recorded as limits, and `Re2jPatternEngine` never throws.

## Why
Review of M10-04 part A (architect, 2026-11-27): findings 3 to 5. A wrong "would match" is worse than none (spec "Access view (M10)").

## Scope
In: rows in `AccessMatchNewRows` run by `RealBrokerAccessMatchTest` for: a pattern of 256 and 257 characters (can the broker store it, and does `MAX_PATTERN` match); a name of 255 and 256 UTF-8 bytes; `\x{100}` and `\x{e9}` patterns; `\D` and `\s` with a non-ASCII name; the oldest pinned 4.x image the repo already uses, if one exists. If a row shows RE2/J throwing something other than `PatternSyntaxException`, catch that type in `Re2jPatternEngine.compile` and add a `PatternEngineTest` case. Any new disagreement becomes a `KnownDivergences` entry with its row.
Out: part B, any change of the check order.

## Acceptance
- BDD: none new (the differential rows are the scenarios); `RealBrokerAccessMatchTest` stays green.

## Design notes
Test code and, only if a row shows it, `Re2jPatternEngine` and `KnownDivergences`. Live rows run on throwaway containers, own users only.

## UX
None.

## MCP
None (internal; the matcher feeds `M10-08`, which has its own brief).

## Open points
Not measured so far: all of the above. Until measured they stay listed as limits in spec "Pattern engine rows (M10-04 part A)".

## Definition of done
Tests first; results in the spec and `M10-00-spike-results.md`; no unrelated change.
