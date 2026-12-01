# M10-05b: Sign-in tab, close the visual gaps to the mockup

Milestone: M10    Depends on: M10-05 (part 2 merged)    Size: S

## Goal
The Sign-in tab looks like the `sign-*` frames of `docs/ux/Access.dc.html` where part 2 of `M10-05` deviated, with no change of any text or tag.

## Why
Part 2 review (2026-12-01) accepted five small visual deviations as built because the words and the tags are right. The mockup is the owner's approved design, so they are closed here, cheaply, instead of left as drift.

## Scope
In:
- The honesty sentence (P2, `signInHonesty`) in the tinted box of the mockup, as the Who am I read-only note is drawn if that one is tinted there; same component if one exists, else a small shared one.
- "Resolved by RabbitMQ from the token" (`signInResolvedLabel`) as the pill of the mockup, not accent text.
- The statement card icon (mockup: person, built: `AppIcon.VerifiedUser`, a shield that can read as "verified"; check the frame and pick the mockup's icon) and the plugin line icon (mockup: extension_off for "not loaded", built: Info). Add the missing `AppIcon` entries (`ConnectionsIcons.kt`, with `mockupName`).
- A dns-style icon where the mockup draws one (check frames `sign-*`).
- `SignInFixtures`: the tag data of the two frames that differ from the mockup (the by-eye frames must match the mockup data); no test of the tab changes meaning.
Out: any text, tag, state or logic; the tab row on NotConnected frames (`M10-02c`, idea); the Clients tab (`M10-06`).

## Acceptance
- BDD: none new (no behaviour change). `SignInTabUiTest` and `AccessScreenUiTest` stay green unchanged.
- By eye: the 11 PNGs of `SignInTabScreenshotTest`, all 11 looked at (part 2 looked at 7), against the frames, recorded in the Status.

## Design notes
`ui/access/SignInTab.kt`, `ui/connections/ConnectionsIcons.kt`, `ui/access/SignInFixtures.kt` (test). Composables stay thin; no string moves.

## UX
`docs/ux/Access.dc.html`, frames `sign-*`.

## MCP
None (UI-only, appearance).

## Open points
Owner may drop this brief if the current look is good enough; nothing else depends on it.

## Definition of done
Tests unchanged and green, no unrelated changes, by-eye of all 11 frames recorded.
