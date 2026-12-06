# Permission tables at narrow width and a minimum window size

Milestone: M10    Depends on: M10-04f ruling (owner answer on the size)    Size: S to M

## Goal
At a window of the minimum size, and at font scale 1.5 from 800 dp up, no word in the Access permission tables breaks per letter, and the window cannot be dragged below the minimum.

## Why
By-eye check 2026-11-30, findings 5 and 8 of `M10-04f`: words break mid-word ("permissio n", "invoice s$") and 480 dp at scale 1.5 is unusable; `desktopApp/.../Main.kt:86` has no minimum size.

## Scope
In: minimum column width for the table columns of the Permissions tab (user, vhost and topic tables) with horizontal scroll and a visible scrollbar where the content overflows (CLAUDE.md Compose pitfall); a minimum window size in `desktopApp` (900 x 600 dp, owner decision 2026-11-30); the same check for the Who am I tables if they show the same break.
Out: wording, matching, drawer width change (the 280 dp drawer stays), MCP.

## Acceptance
- BDD: none new (layout). Existing `@m10-03`, `@m10-04` scenarios stay green; `testTag`s unchanged.
- Test contract (step 2): the two tables sit in one horizontal scroll container, tag `accessPermissionsTablesScroll`, with a scrollbar tagged `accessPermissionsTablesScrollbar` only where the content overflows; existing tags unchanged. `desktopApp` exposes `WindowLimits.MIN_WIDTH_DP` / `MIN_HEIGHT_DP` (900 / 600), `Main.kt` applies them to the window (AWT `minimumSize`).
- Compose UI test: at 800 dp and font scale 1.5 the cell text "no permission" is laid out on one line (cell width at least its text width).
- By eye (opt-in screenshot tests of `M10-04f`, re-run): frames at 800 dp / scale 1.5 and at the minimum size.

## Design notes
`ui` for the tables; `desktopApp` for the minimum size (composition root only, no logic). Scroll only where content truly overflows.

## UX
`docs/ux/Access.dc.html` (tables). Visual change only where it avoids mid-word breaks.

## MCP
None (UI-only).

## Open points
Minimum window size number: decided by the owner on 2026-11-30 ("yes to all"): 900 x 600 dp. Closed.

## Definition of done
Test first and green, screenshots re-looked, no unrelated change.

## Status

**Closed 2026-12-06: merged to main (cc43c10a, 2026-11-30), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.
- Briefed 2026-11-30 (architect).
- Step 2 done 2026-11-30 (test developer, branch `M10-04h-tables-narrow-and-min-window`): 4 new tests in `PermissionsTabUiTest` (no permission on one line at 800 dp / scale 1.5; same at 900 dp / scale 1; scroll container and scrollbar below the minimum; none in a wide window) and `WindowLimitsTest` (2 tests), with the `WindowLimits` stub (0 x 0). Red: 3 UI tests (missing scroll tag; "no permission" breaks into 3 to 6 lines) and 1 desktopApp test; the other 2 are guards that pass today. Not covered: the Who am I vhost table (`accessVhostsTable`, same weight columns); the senior developer checks it by eye at scale 1.5 and the test developer adds a test if it breaks.
- Step 3 done 2026-11-30 (senior developer): both tables in one horizontal scroll (`TablesScroll` in `PermissionsTab.kt`, tag `accessPermissionsTablesScroll`), content at least the window wide and at least 4 columns of 112 sp (sp, so a bigger font widens the columns) plus gaps, scrollbar `accessPermissionsTablesScrollbar` only when it overflows; `WindowLimits` 900 x 600, `Main.kt` sets AWT `minimumSize` and uses the default-size constants. `:ui:jvmTest`, `:desktopApp:test` and `RunAccessViewAcceptanceTest` green. Who am I vhost table (`accessVhostsTable`, two weight columns): read, not changed; at 800 dp and above each column is wide enough, the narrow break can only occur below the 900 dp minimum; not rendered by eye. Not run: by-eye screenshots at 800 dp / scale 1.5 and at the minimum size, the real window minimum on screen.
- Step 4 done 2026-11-30 (test developer, HEAD 52af525a): passed, no blocker or major. Fast suites green: core 3992, ui 1454, desktopApp 226, data-rabbit 1108, mcp-server 45, acceptance-tests 2160 runs (1178 skipped as `@broker`, 0 failed). Rendered by an uncommitted scratch screenshot test: 1280, 900x600, 800 dp at scale 1.5 show whole words, scrollbar only where the tables overflow (800 / 1.5), match form intact; locked and token frames fine at 900x600; Who am I vhost table at 900 dp / 1.5 does not break (no test added). Minor: a long pattern in a 112 sp column wraps inside the cell at scale 1.5 (`^(ex|queu` / `\..*`), words stay whole; at 480 dp / 1.5 (below the minimum, so unreachable) the tab row, user chooser and heading still break per letter. `Main.kt` `LaunchedEffect(window) { window.minimumSize = ... }` is plausible (AWT enlarges a smaller window by itself, 1280x800 default is above it); not tried in a real window.
- Step 5 done 2026-11-30 (architect): ACCEPTED WITH FOLLOW-UPS, no blocker or major, ready to merge on the owner's word. Spec: added the "Minimum window size" bullet after the layout promises in `docs/spec.md`. Follow-ups (all minor, none blocks): (a) `M10-04h2` idea: a test that the real window minimum is applied (extract `applyWindowLimits(window)` in `desktopApp` and test it on a headless-safe `java.awt.Frame`, or check by eye once on the real app); (b) import order in `PermissionsTab.kt` (new imports sit between layout imports; ktlint once chosen); (c) keyboard: `horizontalScroll` is not focusable, so scrolling is by wheel, trackpad, drag and scrollbar only; acceptable for a desktop mouse app, note it in the next accessibility pass; (d) 480 dp at scale 1.5 is below the minimum and unreachable: no work; (e) the AWT minimum is for the frame, so the content area on Windows and Linux is a few pixels smaller than 900 x 600 (title bar, borders); the scroll absorbs it.
