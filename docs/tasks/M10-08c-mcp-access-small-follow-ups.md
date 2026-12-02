# M10-08c: Access MCP tools, small follow-ups

Milestone: M10    Depends on: M10-08 merged    Size: S    Status: briefed (optional, no owner decision needed)

## Goal
The three Access tools echo no unredacted agent input, the output-cap fallback is tested or gone, and a cancelled request is not reported as an internal error.

## Why
Review of M10-08 (architect, 2026-12-02), findings 1 to 3. Spec "Access view (M10)", "MCP evaluation" rule: every output passes the guard.

## Scope
In: (1) `AccessToolTexts.profileNotFound(name)` passes the cut name through `SecretGuard.redact` (a secret-shaped name reads "hidden"); the 200-character bound stays. (2) The `OUTPUT_TOO_LARGE` error in `McpAccessTools.capped`: add a unit test that reaches it (for example a fake whose one non-trimmable part is large) or remove the branch if no input can reach it, and say which in the Status. (3) Optional, existing code: in `McpServer` the outer `catch (Exception)` must not turn a `CancellationException` into a JSON-RPC internal error with its message; rethrow it first.
Out: anything else.

## Acceptance
- Unit: a JWT passed as a profile name comes back as "Profile 'hidden' not found" in all three tools (`McpAccessToolsTest`) and in the core text test; the 200-character bound test still passes; test for (2) as above; for (3) a cancelled call test in `McpServerTest`.
- BDD: none new (meaning unchanged).

## Design notes
core `AccessToolReads.kt` (texts), `mcp-server` `McpAccessTools.kt`, `McpServer.kt`.

## UX
None.

## MCP
No new tool; output text of an error only.

## Open points
None.

## Definition of done
Tests first and passing; no unrelated change.
