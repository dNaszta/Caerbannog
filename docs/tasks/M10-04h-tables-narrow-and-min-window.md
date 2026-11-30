# Permission tables at narrow width and a minimum window size

Milestone: M10    Depends on: M10-04f ruling (owner answer on the size)    Size: S to M

## Goal
At a window of the minimum size, and at font scale 1.5 from 800 dp up, no word in the Access permission tables breaks per letter, and the window cannot be dragged below the minimum.

## Why
By-eye check 2026-11-30, findings 5 and 8 of `M10-04f`: words break mid-word ("permissio n", "invoice s$") and 480 dp at scale 1.5 is unusable; `desktopApp/.../Main.kt:86` has no minimum size.

## Scope
In: minimum column width for the table columns of the Permissions tab (user, vhost and topic tables) with horizontal scroll and a visible scrollbar where the content overflows (CLAUDE.md Compose pitfall); a minimum window size in `desktopApp` (recommended 900 x 600 dp; the owner confirms); the same check for the Who am I tables if they show the same break.
Out: wording, matching, drawer width change (the 280 dp drawer stays), MCP.

## Acceptance
- BDD: none new (layout). Existing `@m10-03`, `@m10-04` scenarios stay green; `testTag`s unchanged.
- Compose UI test: at 800 dp and font scale 1.5 the cell text "no permission" is laid out on one line (cell width at least its text width).
- By eye (opt-in screenshot tests of `M10-04f`, re-run): frames at 800 dp / scale 1.5 and at the minimum size.

## Design notes
`ui` for the tables; `desktopApp` for the minimum size (composition root only, no logic). Scroll only where content truly overflows.

## UX
`docs/ux/Access.dc.html` (tables). Visual change only where it avoids mid-word breaks.

## MCP
None (UI-only).

## Open points
Minimum window size number: product decision (owner), recommendation 900 x 600 dp.

## Definition of done
Test first and green, screenshots re-looked, no unrelated change.

## Status
- Briefed 2026-11-30 (architect).
