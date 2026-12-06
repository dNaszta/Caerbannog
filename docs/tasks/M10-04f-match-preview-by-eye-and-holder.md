# Match preview by-eye check and optional holder

Milestone: M10    Depends on: M10-04e merged    Size: S

## Goal
The match form has been looked at in the real app against `docs/ux/Access.dc.html`, and the Permissions tab's state and events travel as one holder (optional).

## Why
Points 2 and 3 of `M10-04e`, left open by its review (2026-11-27). Dimmed frames, wrapping and the host dropdown cannot be proven by the Compose tests alone.

## Scope
In:
1. By eye (owner or developer with the real app, `task run`, dev broker): frames `perm-admin`, `perm-verdicts`, `perm-locked`, `perm-token`, `layout-narrow-perm`; wrap at narrow width and font scale 1.5; the host dropdown; Check with a long routing key; the new empty-pattern sentences. Record the result (and any defect as its own finding) in the Status of `M10-04`.
2. Optional: group `permissions`, `permissionsEvents`, `matchPreview`, `matchPreviewEvents` of `AccessScreen` in one small data class (`ui` only, no behaviour change, `testTag`s unchanged).
Out: any change to matching, sentences or MCP.

## Acceptance
- BDD: none new; `@m10-04` scenarios and `MatchPreviewUiTest`, `PermissionsTabUiTest` stay green.
- By-eye result written down.

## Design notes
`ui` only. No broker call, no dependency.

## UX
`docs/ux/Access.dc.html`; fix the code or the mockup, and say which.

## MCP
None (UI-only).

## Open points
None. Owner decisions 2026-11-30 ("yes to all"): (1) the Check `rule` icon is removed from the mockup (the code draws none); (2) wrapping fields are accepted, mockup note "fields wrap, never clip"; (3) the shipped virtual-host filter box stays, the "All virtual hosts" dropdown is removed from the mockup; (4) minimum window size 900 x 600 dp (brief `M10-04h`).

## Definition of done
By-eye result recorded; if point 2 of the scope is done, UI tests green and no unrelated change.

## Status

**Closed 2026-12-06: merged to main (c6f25db0 and 0900bf26, 2026-11-30), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.
- Briefed 2026-11-27 (architect).
- By-eye point 1 done 2026-11-30 (test developer, by rendering, not by the real app): no blocker or major. Result per frame, all OK: perm-admin, perm-verdicts (match, not match, topic, empty-pattern, unreadable, no row), perm-locked, perm-token, layout-narrow-perm (800 dp), font scale 1.5 (800 dp), host dropdown, long routing key and name. Minor, for the architect: (1) Check has no `rule` icon as the mockup (mockup or code); (2) a dimmed form hides which action was selected (code); (3) at 800 dp the form wraps as two rows, the mockup stacks five (mockup or code); (4) the verdict sentence can break "/" from "orders" (code); (5) permission tables break words per letter at scale 1.5 and below 800 dp (pre-existing code, not the form); (6) empty-pattern sentence wording still open in `M10-04e`. Details in the "By-eye check 2026-11-30" paragraph of `M10-04`. Opt-in test `MatchPreviewScreenshotTest` added (env `CAERBANNOG_SHOT_DIR` sets the folder). Not seen: real app, tab order, real keyboard.
- Architect rulings 2026-11-30 (looked at all 14 PNGs incl. `verdict-unreadable`, `verdict-norow`, `verdict-empty`; no blocker or major; real app still not run):

| # | Finding | Ruling | Size | Owner? |
| --- | --- | --- | --- | --- |
| 1 | Check has no `rule` icon | Fix the mockup (remove the icon): no other primary button in the shipped app carries one, and the code is accepted. If the owner wants the icon, code adds it (XS). | XS | Yes, visual |
| 2 | Selected action chip vanishes when dimmed | Fix the code: a dimmed form must still show the chosen action (selected chip keeps its container colour, only the label/content dims; contrast of the selected chip against the surface at least 3:1). | S | No (defect) |
| 3 | 800 dp: form wraps as host + name, key under; mockup stacks five | Accept the wrap. Fix the mockup note: "fields wrap, never clip". | XS | Yes, confirm with 1 and 7 |
| 4 | Verdict breaks "/" from "orders" | Ignore. A fix needs an invisible joiner in the sentence (changes the copied text and the exact-text scenarios) or inline content. Cosmetic, wrap-dependent. | none | No |
| 5 | Permission tables break words per letter at scale 1.5 / below 800 dp | Fix the code, but in a new brief `M10-04h`, not here (pre-existing table code, other screen part): minimum column widths plus horizontal scroll with scrollbar. | M | No |
| 6 | Empty-pattern frame shows the OLD sentence | Fixture bug, product code is right: `MatchPreviewScreenshotTest.kt:119` passes the sentence as a hard-coded string, so the frame can never follow the product. `MatchPreviewState.hitSentence` (line 88) uses the `noPermission` flag and produces "svc-orders has no write permission on /billing, so nothing is allowed." (as the `norow` frame shows for the other case). Fix: build the verdict through the real state mapping from an `AccessAnswer.NoMatch(Hit(..., DisplayPattern(NO_PERMISSION, noPermission = true), ...))`, so no sentence is typed in the fixture again; re-look at the frame. | XS | No |
| 7 | Mockup draws "Virtual host: All virtual hosts" dropdown beside the user chooser | Mockup and code differ, outside the match form. The shipped filter box was accepted in `M10-03b`. Recommend fixing the mockup (a filter box, not a dropdown). If the owner prefers the dropdown, that is a new task. | XS (mockup) | Yes, visual |
| 8 | 480 dp at scale 1.5 unusable; minimum window size? | `Main.kt:86` sets 1280x800 and no minimum, so the window can be dragged that small. Add a minimum window size (AWT `window.minimumSize`) in `desktopApp`, with the tables fix of 5. Brief `M10-04h`. | S | Yes, the number (recommend 900 x 600 dp) |

- Also seen, `verdict-unreadable`: "The write pattern ([unclosed is not a pattern this app can apply." The pattern is not quoted, so a trailing "(" reads as punctuation. Idea, wording: owner may want the pattern in quotes or code style (would change `@m10-04` exact-text steps). Not done.
- Code fixes for this task: 2 and 6 (test developer writes the check first: UI test that the selected chip stays distinguishable when `enabled = false`; then senior developer). Branch `M10-04f-match-preview-by-eye`. Fixes 5 and 8 go to `M10-04h`.
- Point 2 (holder for the four `AccessScreen` parameters): not now. No behaviour gain, it touches every `AccessScreen` call in the UI tests, and the screen has 12 parameters either way. Do it when a fifth parameter group arrives (next Access tab), as a refactor with that task.
- Owner questions (one message): (a) remove the Check `rule` icon from the mockup (1), (b) accept wrapping fields, mockup note (3), (c) filter box stays, mockup changed (7), (d) minimum window size 900 x 600 dp (8). Recommendation: yes to all four. Until answered, `Access.dc.html` is not edited.
- Owner answered "yes to all" 2026-11-30; decisions recorded under Open points.
- Step 2 (test developer, 2026-11-30, branch `M10-04f-match-preview-fixes`): (a) `docs/ux/Access.dc.html` edited for decisions 1, 2, 3 (Check icon and `lead` class removed in 14 places, the 8 "Virtual host: All virtual hosts" dropdown chips removed beside the user chooser, the narrow-frame title now says "fields wrap, never clip"); file still parses. (b) Finding 2: `MatchPreviewUiTest` has 3 new tests: a probe (live selected chip differs in fill from an unselected one, green) and, for the Locked and TokenUser frames, "selected action keeps its container colour while only the content is dimmed" (red: dimmed fill `fff5edfc`, live fill `ffe8def8`; the chip is selected in semantics but the whole column is faded at alpha 0.38). Developer fix: dim the label and fields, not the selected chip's container (the `Column` alpha in `MatchPreviewForm`). (c) Screenshot fixture `verdict empty pattern` now builds the verdict through `MatchPreviewTexts.icon/title/sentence` from `AccessAnswer.NoMatch(Hit(Write, DisplayPattern(NO_PERMISSION, noPermission = true)))`; frame reads "svc-orders has no write permission on /billing, so nothing is allowed." Note for the architect: the live selected fill `e8def8` against the page `faf5ff`-like surface is about 1.2:1, so the "3:1 contrast" of ruling 2 cannot be met by the container colour alone, even undimmed; the test asserts "same fill as live" instead. Say if you want a stronger selected look (that is a design change).
- Step 3 (senior developer, 2026-11-30, branch `M10-04f-match-preview-fixes`): finding 2 fixed in `MatchPreviewForm`. The action chips moved out of the faded column; when the form is dimmed only the unselected chips are faded (alpha 0.38), so the selected chip keeps its container colour. Label, fields and Check stay dimmed, the verdict stays full contrast, test tags (incl. `accessMatchDimmed`) unchanged. Ran green: `:ui:jvmTest` (whole module, includes the two formerly red Locked and TokenUser tests), `:desktopApp:test`, `:acceptance-tests:test --tests '*RunAccessMigrationAcceptanceTest*'` (the filter also matched `RunAccessViewAcceptanceTest`; both 0 failed), `:ui:screenshotTest --tests '*MatchPreviewScreenshotTest*'` (15 frames). By eye, `match-perm-locked.png` and `match-perm-token.png`: "Publish to an exchange" shows as a tinted lavender chip with dark label, the other two chips, the field labels, fields and Check read as faded, the verdict card is full contrast. Open for the architect (design, not changed): the selected fill against the page surface is only about 1.2:1, so the chosen chip is identifiable but faint. Fixes 5 and 8 stay in `M10-04h`.
- Step 4 verify (test developer, 2026-11-30, HEAD dfd60e88): pass. core 3992, ui 1468, desktopApp 224, data-rabbit 1108, mcp-server 45 tests, 0 failures; `:acceptance-tests:test` 2160 run, 1178 skipped (`@broker` and opt-in filters), 0 failures. `git diff main...HEAD` names: this brief, `docs/tasks/README.md`, `docs/ux/Access.dc.html`, `MatchPreviewForm.kt`, `MatchPreviewScreenshotTest.kt`, `MatchPreviewUiTest.kt` only. Mockup: 0 `rule` icons, 0 "All virtual hosts", narrow note present. All 15 PNGs looked at: Locked and TokenUser show the selected "Publish to an exchange" chip at full container colour with the two unselected chips faded; live frames unchanged; chip row aligned with the fields in all frames; no regression. Not run: real app, `@broker`. Seen but out of scope (M10-04h): stress 480 dp at font scale 1.5 stays unusable (letters per line in tables and the form is below the 3000 px frame).

- Step 5 review (architect, 2026-11-30, `git diff main...HEAD`, HEAD c42844fb): ACCEPTED WITH FOLLOW-UPS, M10-04f is closed on merge (point 2, the holder, is deferred by ruling to the next Access tab task, not dropped). Read: the six changed files, `MatchPreviewViewModel`, `MatchPreviewEvents`, the VM locked tests. Not run: any test (the step 4 report was relied on), the real app, the PNGs, the mockup (checked only by the step 4 counts).
  - Q1: in Locked and TokenUser a chip click is not a no-op: `chooseAction` changes the action and the name label, then `edited` clears `verdict` and `render()` re-derives the same "not readable" verdict (`derivedVerdict` does not depend on the action or the name). So the verdict cannot change, but no test proves it for `chooseAction` and `chooseVhost`; the existing VM test `on a locked tab Check does nothing and editing the form keeps the derived verdict` only calls `ask` (name plus check). Follow-up `M10-04f-b` (test only, S): one VM test per Locked and TokenUser that `chooseAction` for each action keeps `state.verdict` equal, `checkEnabled` false and `source` null. Optional design question for the owner: should the chips be disabled when the form is dimmed (honest signal), or stay clickable (the label text still changes)? Recommendation: leave as is, the form is a display of the rule there.
  - Q2: closed as a spec point, opened as an owner design question (non-blocking). The 3:1 of ruling 2 was about identifiability in the dimmed frame, and the test now proves "same fill as live"; the live selected fill is about 1.2:1 on the surface, so the weak look is the existing Material 3 default, not a regression. Option a: leave it. Option b (recommended if the owner wants it stronger): show the M3 selected leading check icon on the chosen chip, which does not rely on colour. Needs a mockup change first.
  - Q3: fixture fix is good: the frame now builds icon, title and sentence through `MatchPreviewTexts` from a real `AccessAnswer.NoMatch`, so wording cannot drift. Minor: imports are not in alphabetical order in `MatchPreviewScreenshotTest`.
  - Code: the chips moved out of the faded column, unselected chips faded by `alpha(DIMMED)`; tags unchanged; the `accessMatchDimmed` marker stays. Test: the probe guards against a vacuous colour comparison; pixel at 4 px is a little fragile on rounded corners, the 8-per-channel tolerance is acceptable.
  - What remains of M10-04: `M10-04c` (ready to merge on the owner's word), `M10-04g` (licence texts), `M10-04f-b` (test only), and the owner design question in Q2. Parts A and B and `M10-04d`, `M10-04e`, `M10-04h` are merged or ready; the holder waits for the next Access tab.

| # | Severity | File:line | Finding | Suggested fix |
| --- | --- | --- | --- | --- |
| 1 | minor | `MatchPreviewViewModelTest` (locked tests) | No test that `chooseAction` or `chooseVhost` leaves the derived verdict unchanged in Locked and TokenUser | `M10-04f-b`, one test each |
| 2 | idea | `MatchPreviewForm.kt` `ActionChoice` | Selected chip about 1.2:1 against the surface | Owner decision; option b selected check icon |
| 3 | minor | `MatchPreviewScreenshotTest.kt` imports | Import order | Sort |
