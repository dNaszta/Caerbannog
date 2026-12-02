# Clients tab: stream and MQTT tables, small visual differences

Milestone: M10    Depends on: M10-07 merged    Size: S    Owner may drop it.

## Goal
The stream tables and the MQTT section of the Clients tab match the mockup in the details `M10-07` part B left out.

## Why
`M10-07` part B step 5 review (architect, 2026-12-02): accepted differences, all minor.

## Scope
In: (1) the MQTT fallback label (socket pair `ip:port -> ip:port`, used when the broker gives no client id) wraps to two lines in the 300 dp Client column: widen the column to fit the pair or keep it on one line with a sideways scroll (decide by eye at font scale 1.0 and 1.5, same rule as `M10-06d`); (2) the "loading..." text of the stream panel is a constant of the UI: use `ClientsTexts.LOADING` or a core text so no sentence lives in the UI; (3) the tables in a bordered card as in `cl-stream`; (4) the pill colour as drawn; (5) with `M10-06c` (if the owner wants it): the "Virtual host" and "Stream <name>" chips of `cl-stream` and `cl-noplugin`; this task does not build them.
Out: any new data, any new text beyond (2), any change of behaviour.

## Acceptance
- UI: `ClientsStreamUiTest` stays green; a screenshot fixture per changed frame; the fallback label on one line at 900 dp and font scale 1.5 or reachable by the sideways scroll.

## Design notes
Only `ui/access/ClientsStreamViews.kt` and the fixtures.

## UX
`Access.dc.html`: `cl-stream`, `cl-mqtt`, `cl-noplugin`.

## MCP
None (UI only).

## Open points
Owner may judge by eye and drop any of (1) to (4).

## Definition of done
Tests first where a tag or text changes; no unrelated changes; README updated.
