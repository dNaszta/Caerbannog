# M10-08b: One shared connection-page reader for the Clients tab and the MCP tools

Milestone: M10    Depends on: M10-08 merged (main 1e163c72)    Size: S    Status: briefed (architect, 2026-12-02); optional, do it AFTER `M10-08c`, on the same branch, as its own commits; drop it if it needs a change to an existing view-model test

## Goal
The rule for reading `connections(1..pageCount)` (page_count from page 1, an empty page stops the read, never more than `ClientsLimits.MAX_PAGES`, cut flag) exists once in core and is used by both `ClientsViewModel.load` and `readConnections`. Behaviour of the tab and of the tools does not change.

## Why
M10-08 copied the loop into `readConnections` on purpose (brief "Scope": no `ClientsViewModel` refactor in a tool task). Two copies can drift; `ReadConnectionsTest` has three parity tests (lying broker, wrong page count, honest 2300) that catch drift today. This task removes the copy and keeps those tests.

## Worth doing? (architect's view)
Benefit: low to medium. About 25 duplicated lines with a safety flavour (the MAX_PAGES bound that protects the broker from an endless read); the parity tests already guard them. Risk: low to medium, because `ClientsViewModel.load` interleaves the loop with progress, first-read rendering and `ask` (stale/cancel/gateway-refused handling), and the view-model tests are many. Verdict: worth it only as the smallest possible extraction, done last, cheap to drop. It is not worth any change to a view-model test expectation, to the screen or to `docs/spec.md`.

## Scope
In: one function in core `ReadConnections.kt` (same file, same package `dev.caerbannog.core.access`), `ClientsViewModel.load` and `readConnections` both call it. Pure core refactor, no new product behaviour.
Out: the whoami, consumers and publisher steps of `load`; `ask`/`askAccess`; rendering; the mapping of non-Loaded answers to banners (`unreadable("HTTP 401")` etc.: that differs between tab and tool and STAYS at the two call sites); any change of `ClientsLimits`; MCP output; `data-rabbit`.

## Acceptance
- BDD: none new, none changed. All existing `@m10-06` scenarios of `24_clients_by_user.feature` and the `@m10-08` scenarios of `25_access_mcp.feature` stay green (run them: they are the behaviour check).
- Unit: `ReadConnectionsTest` unchanged and green (all 10 tests including the three parity tests and `a page that fails makes the whole read that result`). The `ClientsViewModel` tests (progress line `readingLine` on a multi-page read, first read shows pages as they arrive, refresh keeps the old list until every page is in, cancel between pages, `readCutNotice`, `Empty` screen, a failing page 3) are unchanged and green. One new test only if the design below adds a core type that nothing pins yet: the reader called directly with a fetch that returns `null` stops silently and reports `Stopped` (no half read).
- Request-log check: the `connections:n` request sequences of the two callers are identical to today (the parity tests already compare them).

## Design notes
Smallest safe design: the reader owns the loop and the stop rules; the caller owns how a page is fetched and what to do between pages.

```kotlin
sealed interface ConnectionPages {
    data class Read(val read: ConnectionsRead) : ConnectionPages
    data object Stopped : ConnectionPages                       // fetch returned null: the caller already handled it (VM `ask` ... ?: return)
    data class Failed(val answer: AccessResult<Nothing>) : ConnectionPages   // first non-Loaded answer, no half list
}

/** What the caller sees after each page: the pages so far, before the stop decision. */
class PageStep(val items: List<ClientConnection>, val total: Int, val hidden: Int, val page: Int, val pageCount: Int, val pageWasEmpty: Boolean)

suspend fun readConnectionPages(
    fetch: suspend (page: Int) -> AccessResult<ConnectionsPage>?,
    onPage: suspend (PageStep) -> Unit = {},
): ConnectionPages
```
(Use the real name of the page type returned by `AccessGateway.connections`; `AccessResult<Nothing>` or the existing sealed non-Loaded subset, whichever compiles without a cast; do not add `!!`.)

- Tool: `readConnections(access) = when (val r = readConnectionPages({ access.connections(it) })) { is Read -> Loaded(r.read); is Failed -> r.answer; Stopped -> error("unreachable") }`. `Stopped` cannot happen for the tool (fetch never returns null); keep the `when` exhaustive without a silent default and without a cast; if that is ugly, give `readConnections` its own tiny private fetch type instead and do not add `Stopped` to the public API.
- Tab: `fetch = { page -> ask(src) { src.access.connections(page) } }`; `onPage` holds what is in `load` today between `got` and the break checks: set `progress` (`page < pageCount && !pageWasEmpty`, so `connections.size to total`), first read (`firstRead`) builds `Read(tags, step.items.toList(), step.total, null, step.hidden, false)`, sets `locked`/`failure`, renders; a refresh renders only when `progress != null`. After the call: `progress = null`; `Failed` maps through the existing `when` to `unreadable`/`refused`/`return`; `Stopped` is `return`; `Read` gives `connections`, `total`, `hidden`, `cut` for the consumers step.
- Order that must hold exactly: `onPage` runs BEFORE the empty-page and MAX_PAGES stop decision (today `progress` and the first-read render happen at page MAX_PAGES and on an empty page before the break). `step.items` may be the live accumulating list; the tab copies it (`toList()`) as today; document that it must not be kept.
- Cancellation: no `try/catch` in the reader; `fetch` and `onPage` suspend, so a cancelled scope ends the read between pages exactly as now. Do not catch `CancellationException`.
- State: the reader is a pure function with no fields; no shared mutable state. `ClientsLimits.MAX_PAGES` and `PAGE_SIZE` are read in one place only (the reader).
- Update the KDoc of `readConnections` (it currently says "a copy pinned to it") and of `ClientsViewModel` if it mentions the loop; update the class comment of `ReadConnectionsTest` ("the small core copy") to say the parity tests now pin that both callers use the one reader.
- Safety: no new request, no new read path, no logging; GET `connections` pages only, as today; passwords untouched.

## UX
None (the screen does not change).

## MCP
None (UI-only/internal refactor: no new capability, no tool schema change; the three Access tools keep their output).

## Open points
- None for the owner. Technical: if `ClientsViewModel` tests need any edit beyond imports, stop and drop this task (record it in the Status); it was optional.

## Definition of done
Existing tests green first (clean re-run of core `jvmTest` and acceptance); the extraction commit changes no test expectation; `readConnections` and `ClientsViewModel.load` contain no loop of their own; no unrelated change; Status block filled (what was done or why dropped).

## Branch plan
One branch `M10-08c-mcp-access-small-follow-ups` (cut from main 1e163c72, not created or pushed by the architect). Order: (1) `M10-08c` items 1 and 2, then item 3 if cheap (files: core `AccessToolReads.kt`, `McpAccessTools.kt`, `McpServer.kt`, tests in `AccessToolLimitsTest`, `McpAccessToolsTest`, `McpServerTest`); (2) `M10-08b` as separate commits (files: core `ReadConnections.kt`, `ClientsViewModel.kt`, `ReadConnectionsTest.kt` comment). The file sets do not overlap, so the two can be reviewed and, if 08b is dropped, reverted independently. If the owner wants a separate merge for 08b, cut `M10-08b-shared-connection-page-reader` from the 08c branch after step 1.

## Status

**Closed 2026-12-06: merged to main (e1836dde, 2026-12-03), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.
Briefed 2026-12-02 by the architect. Not started.

Step 2 (test developer, 2026-12-02): `ConnectionPageReaderTest` (12 tests, core `jvmTest`) written against a compile-only stub in `ReadConnections.kt` (`ConnectionPages`, `PageStep`, `readConnectionPages` = TODO): page_count from page 1, empty-page stop with `onPage` before the stop, MAX_PAGES bound (and exactly MAX_PAGES is not a cut), `null` fetch is `Stopped`, first non-Loaded is `Failed`, running totals per page, cancellation not caught. Red by NotImplementedError. The design allows red-first for the reader; existing `ReadConnectionsTest` and `ClientsViewModel*Test` are untouched. The design uses `ConnectionPage` (the real name) and `AccessResult<Nothing>`, which compiles without a cast.

Step 3 (senior developer, 2026-12-02): built and KEPT, own commit. `readConnectionPages` implemented (no try/catch, `onPage` before the stop decision); `readConnections` and `ClientsViewModel.load` use it. No test expectation changed: `ReadConnectionsTest` (only the class comment), `ConnectionPageReaderTest` (12) and all `ClientsViewModel*Test` green unchanged; core `jvmTest` 4295 of 4295, acceptance 2232 of 2232. `Stopped` in `readConnections` maps to a fixed `Unexpected` (unreachable, no cast, no throw).
DONE, pending merge (architect, 2026-12-02): built and reviewed with `M10-08c` on branch `M10-08c-mcp-access-small-follow-ups`; no existing view-model expectation changed; kept.
