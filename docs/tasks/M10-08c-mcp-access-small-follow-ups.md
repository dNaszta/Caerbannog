# M10-08c: Access MCP tools, small follow-ups

Milestone: M10    Depends on: M10-08 merged    Size: S    Status: briefed and tightened against merged main 1e163c72 (architect, 2026-12-02); no owner decision needed

## Goal
The three Access tools echo no unredacted agent input, the output-cap fallback is tested or gone, and a cancelled request is not reported as an internal error.

## Why
Review of M10-08 (architect, 2026-12-02), findings 1 to 3. Spec "Access view (M10)", "MCP evaluation" rule: every output passes the guard.

## Scope
In:
1. **Echo redaction.** `AccessToolTexts.profileNotFound(name)` (core `AccessToolReads.kt` line 47) becomes: redact first, then cut. `SecretGuard.redact(name).text.take(AccessToolLimits.MAX_PROFILE_ECHO)`, the same shape as `unknownAction` (line 313). Order matters: redact the whole name, then cut, so a secret that straddles the 200th character is still caught. A secret-shaped name reads `Profile 'hidden' not found` (`SecretGuard.HIDDEN`; check the exact text `redact` returns and pin that). The only caller is `McpAccessTools` line 160 (all three tools go through it); no change there.
2. **The `OUTPUT_TOO_LARGE` branch is reachable, so keep it and test it.** Verified in the merged code: `Hit.checked` of `caerbannog_check_access` echoes the agent's own `resource` (after redaction) with NO length bound, and it is not in any `Trim` list. A `resource` (or `user`/`vhost`) of more than `MAX_OUTPUT_CHARS` (100 000) characters therefore makes the fixed part alone too large and ends in `error(OUTPUT_TOO_LARGE)`. Add the unit test in `McpAccessToolsTest` (a 150 000-character `resource` of harmless characters, secret-free so redaction does not shorten it to "hidden"): `isError` true, text is the fixed `OUTPUT_TOO_LARGE`, and the text does not contain the input. Do NOT add a second bound on the echo in this task (it would change the contract of `checked`); record in the Status that the branch stays and why. If the test developer finds the input never reaches it (for example `McpServer` or the stdio reader already rejects it), then delete the branch instead and say so; the answer must be one of the two, not neither.
3. **Optional, existing code (`McpServer.kt` line 451).** The outer `catch (e: Exception)` also catches `CancellationException`, answers it as JSON-RPC `-32603` "Internal error: <message>" and logs it. Add `catch (e: CancellationException) { throw e }` before it. Only if a `McpServerTest` can reach it cheaply (a provider that throws `CancellationException`, then `handleRequest` must rethrow it); if the call path swallows it elsewhere or the test needs a rig change, skip (3) and leave it in the Status as "not done, why". The same pattern in other `catch (_: Exception)` blocks of `McpServer` (for example line 922) is out of scope.
Out: anything else, in particular the `list_mqtt_clients` guard (`M10-07c`), a bound on echoed `user`/`vhost`/`resource`, the merge of the page loops (`M10-08b`).

## Acceptance
- Unit: a JWT passed as a profile name comes back as "Profile 'hidden' not found" in all three tools (`McpAccessToolsTest`) and in the core text test; the 200-character bound test still passes; test for (2) as above; for (3) a cancelled call test in `McpServerTest` (or the recorded reason it was skipped). The unredacted-name test must use `HostileValues.JWT` and also a secret that sits across character 200 (redact, then cut).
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
