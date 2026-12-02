# Clients tab: narrow headers and small cell differences

Milestone: M10    Depends on: M10-06 merged    Size: S

## Goal
At 900 dp and font scale 1.5 no header breaks inside a word, and the connection table cells match the mockup.

## Why
`M10-06` step 4 round 2 findings (minor): the consumer header "Channel" breaks as "Channe / l" and "Connections Channels" in the user header nearly touch; the TLS cell of a TLS-off row is empty.

## Scope
In: header cells that never break a word (min width from the label, or the table scrolls sideways as the connection table does); a TLS-off row draws "No" in the TLS cell (plain word, the mockup draws a TLS pill only for TLS rows; if the owner prefers it empty, keep it and drop this point); the by-eye check of `layout-narrow` and `layout-fs15`.
Out: new texts beyond that one word, any change of what is read.

## Acceptance
- `ClientsTabUiTest`: header texts are not wrapped at the narrow size (node width is at least the width of the longest word, or the table is scrolled), TLS-off row shows the cell text.
- Screenshots `cl-queue-narrow`, `cl-users-narrow` looked at.

## Design notes
`ui/access/ClientsTab.kt` only. Fixed labels stay constants in the UI.

## MCP
None: UI-only.

## Open points
TLS-off cell: "No" or empty, owner's taste, non-blocking.

## Definition of done
Tests first and passing, no unrelated changes, README line.
