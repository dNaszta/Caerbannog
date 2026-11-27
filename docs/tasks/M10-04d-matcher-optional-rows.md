# Optional live rows for the access matcher

Milestone: M10    Depends on: M10-04 part A (accepted)    Size: S

## Status
Step 2 DONE (test developer, 2026-11-27, branch `M10-04d-matcher-optional-rows`). 29 rows `NEW-101` to `NEW-129` (pattern lengths 256 to 5002, names of 255 and 256 bytes, `\x{100}`, `\x{e9}`, `\D` and `\s` with non-ASCII names) measured on 4.4.1, and the whole table of 266 rows run on 4.0.9 (`RealBrokerAccessMatchOldestImageTest`, the oldest pinned 4.x image). Results are in spec "Pattern engine rows (M10-04 part A)" and `M10-00-spike-results.md`. ONE disagreement: NEW-119 `\x{100}` (broker: 400 `invalid_regexp`; matcher: no match; expected: "could not be read"), red on both images, for step 3 (senior developer fixes the matcher or the architect rules it a `KnownDivergences` entry). `Re2jPatternEngine` never threw anything but `PatternSyntaxException` for about 100 hostile patterns (`PatternEngineTest`, 2 new tests, green), so no catch is needed. Differences between images are listed by id in the oldest-image class (NEW-065 `(?i)`, NEW-118 5002 characters). Open for the architect: the matcher's 256-character limit is not a broker limit (the broker takes 4000 characters), and a stream name of 255 ASCII characters fails in the Java stream client ("Not leader available", cause not found).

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
