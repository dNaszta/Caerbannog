# M10-08c: Access MCP tools, small follow-ups

Milestone: M10    Depends on: M10-08 merged    Size: S    Status: briefed and tightened against merged main 1e163c72 (architect, 2026-12-02); no owner decision needed

## Goal
The three Access tools echo no unredacted agent input, the output-cap fallback is tested or gone, and a cancelled request is not reported as an internal error.

## Why
Review of M10-08 (architect, 2026-12-02), findings 1 to 3. Spec "Access view (M10)", "MCP evaluation" rule: every output passes the guard.

## Scope
In:
1. **Echo redaction.** `AccessToolTexts.profileNotFound(name)` (core `AccessToolReads.kt` line 47) becomes: redact first, then cut. `SecretGuard.redact(name).text.take(AccessToolLimits.MAX_PROFILE_ECHO)`, the same shape as `unknownAction` (line 313). Order matters: redact the whole name, then cut, so a secret that straddles the 200th character is still caught. A secret-shaped name reads `Profile 'hidden' not found` (`SecretGuard.HIDDEN`; check the exact text `redact` returns and pin that). The only caller is `McpAccessTools` line 160 (all three tools go through it); no change there.
2. **Delete the `OUTPUT_TOO_LARGE` branch and its constant (ruling 2026-12-02, corrects my first draft).** The branch is unreachable: the field is `name` (not `resource`), and `validateCheck`/`validateSummary`/`validateClients` (core `AccessToolReads.kt` line 333) reject every echoed field (`name`, `routingKey`, `vhost`, `user`) above `AccessLimits.MAX_NAME` (255) before any connection; `Hit.checked` echoes only `name` or `routingKey`, so it is bounded. Finding 2 of the M10-08 review was right. The test developer's test (a 150 000-character `name` answers "'name' is longer than 255 characters") stays as the pin. After the deletion `capped` returns the body unconditionally once the trims are done: lists trim to zero and the rest is bounded by input limits and fixed texts. No defensive fixed error without a test (dead code, and an untested branch is worse than none); instead one comment on `capped` saying why the result always fits (inputs bounded by `MAX_NAME`, lists trimmed to zero). The `if (fits(body)) break` inside the trim loop stays.
3. **Optional, existing code (`McpServer.kt` line 451).** The outer `catch (e: Exception)` also catches `CancellationException`, answers it as JSON-RPC `-32603` "Internal error: <message>" and logs it. Add `catch (e: CancellationException) { throw e }` before it. Only if a `McpServerTest` can reach it cheaply (a provider that throws `CancellationException`, then `handleRequest` must rethrow it); if the call path swallows it elsewhere or the test needs a rig change, skip (3) and leave it in the Status as "not done, why". The same pattern in other `catch (_: Exception)` blocks of `McpServer` (for example line 922) is out of scope.
Out: anything else, in particular the `list_mqtt_clients` guard (`M10-07c`), a bound on echoed fields (already `MAX_NAME`), the merge of the page loops (`M10-08b`).

## Acceptance
- Unit: a JWT passed as a profile name comes back as "Profile 'hidden' not found" in all three tools (`McpAccessToolsTest`) and in the core text test; the 200-character bound test still passes; for (2) the pin test that a 150 000-character `name` is refused as too long, and no `OUTPUT_TOO_LARGE` left in the code; for (3) a cancelled call test in `McpServerTest` (or the recorded reason it was skipped). The unredacted-name test must use `HostileValues.JWT` and also a secret that sits across character 200 (redact, then cut).
- BDD: none new (meaning unchanged).

## Design notes
core `AccessToolReads.kt` (texts), `mcp-server` `McpAccessTools.kt`, `McpServer.kt`.

## UX
None.

## MCP
No new tool; output text of an error only.

## Open points
None. Branch and order: see `docs/tasks/M10-08b-shared-connection-page-reader.md` "Branch plan" (08c first, same branch).

## Definition of done
Tests first and passing; no unrelated change.

Step 2 (test developer, 2026-12-02): tests first, red.
- (1) `AccessToolLimitsTest` "a secret-shaped profile name is hidden whole, redacted before it is cut" and `McpAccessToolsTest` two tests (JWT as profile name, JWT starting at character 195 so the cut at 200 would leave "eyJhb") for all three tools; both expect "Profile 'hidden' not found". Red by assertion. Fix: `SecretGuard.redact(name).text.take(MAX_PROFILE_ECHO)`.
- (2) FINDING: the branch is NOT reachable by input. `validateCheck` (and `validateSummary`/`validateClients`) rejects every echoed field (`name`, `routingKey`, `vhost`, `user`) above `AccessLimits.MAX_NAME` (255) before any connection, and `Hit.checked` only echoes `name`/`routingKey`; the check field is called `name`, not `resource`. A 150 000-character field gets "'<field>' is longer than 255 characters", never `OUTPUT_TOO_LARGE`. Per the brief's alternative the senior developer DELETES the `if (!fits(body)) return error(OUTPUT_TOO_LARGE)` branch and the constant (a body that still does not fit after the trims then needs a decision: see the question in the report; keeping the output within the cap is guaranteed because every list trims to zero and the fixed part is bounded by the 255-character inputs and MAX_PATTERN). Pin test (green already): `McpAccessToolsTest` "an echoed check field longer than 255 characters is rejected as bad input ...".
- (3) Done: `McpServerTest` "a cancelled tool call is rethrown and not answered as a JSON-RPC internal error": the Access tools rethrow `CancellationException`, a provider that throws it reaches the outer catch; the test is red (the server answers -32603). Fix: `catch (e: CancellationException) { throw e }` before `catch (e: Exception)` (McpServer line 451).

## Status

**Closed 2026-12-06: merged to main (e1836dde, 2026-12-03), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.
Briefed 2026-12-02. Corrected 2026-12-02 after step 2 (item 2: delete the unreachable branch, `capped` returns unconditionally with a why-comment). Items 1 and 3 confirmed as written.

Step 3 (senior developer, 2026-12-02): built. (1) `profileNotFound` redacts then cuts. (2) `capped` branch and `OUTPUT_TOO_LARGE` deleted, why-comment on `capped`. (3) `CancellationException` rethrown in `McpServer`. Red-to-green: `AccessToolLimitsTest`, the `McpAccessToolsTest` profile-name tests and the `McpServerTest` cancelled-call test pass. OPEN: the existing M10-08 test `McpAccessToolsTest` "a cancellation from the connection is not turned into a tool result" (line 924) now fails with the rethrown `CancellationException` (it called `handleRequest` bare and passed only because the server answered -32603). It contradicts the new `McpServerTest` rule; the test developer must wrap it in `assertFailsWith<CancellationException>` (not edited by the senior developer). mcp-server: 118 of 119 pass until then.

### Step 5 review (architect, 2026-12-02, branch HEAD 9f6744d4, not pushed): CHANGES REQUIRED (one major, small)
Looked at `git diff 1e163c72..HEAD` (core, mcp-server, tests, briefs); not run: any test (the step 4 report is taken as given), a stdio end-to-end. Items 1 and 2 and 08b are good; item 3 has a gap that is my brief's fault.
| # | Severity | File:line | Finding | Fix |
| --- | --- | --- | --- | --- |
| 1 | major | `McpServer.kt` `runStdio` (line ~1180) with the new rethrow at ~452 | `handleRequest` now throws a `CancellationException` out of a tool call, and `runStdio` has no catch, so ONE cancelled call (for example a held connection that closes while the tool reads) ends the whole MCP server with no reply; before, the client got -32603 and the loop went on. The first draft of item 3 said "rethrow" and did not look at the caller. | Keep the rethrow in `handleParsedRequest` (the test stays), and in `runStdio` catch `CancellationException` around `handleRequest(line)`: answer a fixed JSON-RPC error (`-32603`, text "Request cancelled", NO exception message, id null because it is not known there) and continue. Test through `runStdio` with the `providerFails` world: one cancelled line, then a normal `ping` line is still answered. |
| 2 | minor | `ClientsViewModel.kt` `load` | `progress = null` now runs before the failure mapping, so `unreadable()`/`refused()` render without the transient reading line (before: with it, for one render). Final state identical, the transient line on a failure was a flaw. ACCEPTED, no change. | none |
| 3 | minor | `ClientsViewModel.kt` `load`, `Stopped` branch | `Stopped` returns after `progress = null`, so `loadOnce`'s `finally` render no longer fires for it. `ask` returns null only after its own render (not offered) or after `onLink`/`stopReading` already rendered (stale), so no stale reading line stays; the two gap tests pin this. ACCEPTED. | none |
| 4 | minor | `ReadConnections.kt` `readConnections` | `Stopped` maps to a fixed `Unexpected("The connection read stopped without an answer")`: unreachable, no secret in it, exhaustive without a silent default. ACCEPTED (no `!!`, no cast). | none |
| 5 | idea | `McpServer.kt` line ~922 | The other `catch (_: Exception)` wraps only `PublishTargetKind.valueOf`; nothing suspends inside it, so it cannot swallow a cancellation. No risk, untouched. | none |
Good: redact-then-cut in one expression; `capped` has the invariant comment and no dead constant; the reader is pure with no try/catch, `onPage` before the stop decision, the tool and the tab share the one MAX_PAGES bound; `ReadConnectionsTest` and the existing `ClientsViewModelTest` expectations unchanged. Safety: GET `connections` pages only, no new request or read path, no secret in the new texts, no `java.*` in core, no Compose/broker code touched. 08b: KEEP (it is small, removed the duplicated broker-protecting bound, and needed no change to an existing view-model expectation). Done when finding 1 is fixed and its test is green.

### Step 2, round 2 (test developer, 2026-12-02): test first for the review's major
`McpServerTest` "stdio loop answers a cancelled call with a fixed internal error and keeps serving (M10-08c round 2)" drives the real `runStdio` through byte streams (the seam of the existing stdio test) with the `providerFails` cancellation world (the exception message carries `password=hunter2 amqps://...`), a `tools/call` line then a `ping` line, inside `assertTimeoutPreemptively(20 s)`. Red by exception: the `CancellationException` escapes `runStdio` (McpServerTest.kt:221); `:mcp-server:test` 120 tests, 1 failed, everything else green. Contract: in `runStdio` catch `CancellationException` around `handleRequest(line)` and print a JSON-RPC error with `id` null, `code` -32603, `message` exactly "Request cancelled" (no exception message), then continue; keep the rethrow in `handleParsedRequest` and its test.

Round 2 (senior developer, 2026-12-02): `McpServer.runStdio` catches `CancellationException` around `handleRequest(line)`, prints one `-32603` response with id null and the fixed message "Request cancelled" (the exception text is never used or logged) and keeps serving; the rethrow in `handleParsedRequest` stays. `JsonRpcResponse` serialises the null id as absent. mcp-server 120 of 120, full fast suite green.

### Round 2 re-review (architect, 2026-12-02, HEAD 591af947): ACCEPTED. DONE, pending merge on the owner's word
Looked at `git diff 9f6744d4..HEAD`: `runStdio` catches `CancellationException` around `handleRequest`, answers a fixed -32603 "Request cancelled" (no id, exception text never used or logged), continues; the test (secret-shaped cancel message, then a `ping` still answered, timeout guard) is sound. Not run by me: tests (senior developer's fast suite green; test developer's clean re-run reported separately). Finding 1 closed. `M10-08b` is DONE with it (same branch, kept).

Step 4 round 2 (test developer, 2026-12-02, HEAD 591af947): clean re-run of core, data-rabbit, ui, desktopApp, acceptance-tests and mcp-server: 12013 tests, 0 failed. runStdio fix reviewed: fixed message, exception text unused, loop continues, flush kept. Minor: a notification (no id) whose handling is cancelled is also answered with the error (the outer catch already did this before). Pass.
