# MQTT tab hidden-values notice drawn as the shared Note

Milestone: M10    Depends on: M10-07c merged (main 58f4c908)    Size: S    Status: BRIEFED 2026-12-03 (architect); step 2 (tests first) done 2026-12-03: 2 tests added to `TopologyMqttGuardUiTest`, the icon-present one red (tag `mqttHiddenNoticeIcon` missing), step 3 done 2026-12-03 (senior developer): `Note` moved to `ui/components/Note.kt`, icon tag `<tag>Icon`, MQTT tab uses it, new test green, `:ui:jvmTest` green, ready for step 4/5; step 4 verified 2026-12-03 (test developer): pass, `:ui:jvmTest` 1545 tests 0 failed, `:acceptance-tests:test` 2240 tests 0 failed (1182 skipped, @broker), no findings; step 5 review 2026-12-03 (architect): ACCEPTED, no blocker or major, 1 optional idea    Branch: `M10-07c-b-mqtt-notice-as-note`

**Closed 2026-12-06: merged to main (a204fffb, 2026-12-03), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.

## Goal
On the Topology MQTT tab the "hidden values" notice is drawn with the same icon-and-text `Note` as the Clients tab (`AppIcon.VisibilityOff` plus the wrapping text); tag `mqttHiddenNotice`, the text `ClientsTexts.hidden(n)` and the rule "shown only when `TopologyState.mqttHiddenNotice` is set (n above 0)" do not change.

## Why
Follow-up (1) of the M10-07c step 5 review (`docs/tasks/M10-07c-guard-mqtt-tab-and-tool.md`, "Review"). The owner approved the sentence, not the plain styling; the Clients tab draws the same sentence as `Note(AppIcon.VisibilityOff, ..., "clientsHiddenNotice")` (`ClientsTab.kt:198`). Visual consistency only.

## Scope
In:
- Move `Note` out of `ui/.../access/ClientsTab.kt` (private, line 463) into a new shared file `ui/src/commonMain/kotlin/dev/caerbannog/ui/components/Note.kt` as `internal fun Note(icon: AppIcon, text: String, tag: String)`. Answer to "should it move": YES. A private composable cannot be reused across packages, and copying it would duplicate the `weight(1f)` wrap fix that its KDoc records. Body and KDoc move unchanged. Imports from `ui.connections` (`AppIcon`, `ConnectionIcon`, `SmallIconSize`) are already used by both screens, so no new dependency or module edge.
- One additive change inside `Note`: tag the icon `"${tag}Icon"` (`Modifier.testTag`), so a test can see that the Note, not plain text, is drawn. The text keeps exactly the given `tag`. All existing Clients tab tags stay as they are.
- `TopologyTabsContent.kt` `MqttClientsTable` (line 213): replace the `Text(...)` with `Note(AppIcon.VisibilityOff, it, "mqttHiddenNotice")`. Remove the now wrong comment or keep its meaning ("the same approved sentence; the value is never named").
- `ClientsTab.kt` calls the moved `Note` (import); no other change there.
Out: text, wording, show rule, tag, other Topology tabs, `ReadOnlyNote`, any change to the other `Note` callers, spacing redesign, the optional live gate scenario for M10-09.

## Acceptance
- BDD: none new. Visual only, no behaviour a scenario describes; `26_mqtt_clients_guard.feature` stays as is and green.
- Existing UI tests stay green unchanged: `TopologyMqttGuardUiTest` "the notice line is shown above the table when the state carries it" (tag `mqttHiddenNotice` found, text equals `ClientsTexts.hidden(2)`, sits above the table), the "no notice when absent" test and the "not on other tabs" test (tag count 0). Clients tab UI tests (tags `clientsHiddenNotice`, `clientsVisibilityNotice`, `clientsSharedNameNotice`, `clientsReadCutNotice`, `clientsConsumersCutNotice`, `clientsPublishersNote`, `clientsPublishersCut`) stay green unchanged.
- New UI test (test first, red before the change), in `TopologyMqttGuardUiTest`: with `mqttHiddenNotice = ClientsTexts.hidden(2)`, `onNodeWithTag("mqttHiddenNoticeIcon", useUnmergedTree = true)` exists (exactly one) and `mqttHiddenNotice` still has the text; with the notice null the icon tag count is 0. Red reason: the icon tag does not exist yet (plain `Text`).
- Optional: a screenshot test frame `topology-13-mqtt-hidden.png` already exists (`TopologyScreenshotTest.kt:156`); regenerate it by eye with `task test:screenshots`, opt-in, not a gate.
- Run `:ui:jvmTest` (affected classes: `TopologyMqttGuardUiTest`, the Clients tab UI tests) while working, once the whole `:ui:jvmTest` before merge.

## Design notes
Module `ui` only; `commonMain` stays free of `java.*`. No core, data-rabbit or MCP change. No fake involved. The note sits in `ui/components` because two screens in different packages (`access`, `topology`) use it. Keep it `internal`.

## UX
`docs/ux/Access.dc.html` (Clients tab notes) is the pattern; no Topology mockup frame shows this notice (it was approved as text by the owner, Q-07c-1). States: notice present (icon plus text), notice absent (nothing). No loading, error or locked state of its own.

## MCP
None (UI-only): the change is the styling of a line in the tab. `caerbannog_list_mqtt_clients` already returns `hiddenValues` (M10-07c) and is not touched.

## Open points
None. No product decision needed: the sentence, tag and show rule are the owner's decision of 2026-12-03 (Q-07c-1 a); only the icon styling changes, and it is the one the owner already approved on the Clients tab. No spec change.

## Definition of done
New UI test written first and red for the right reason, then green; existing tests unchanged and green; no unrelated change; no new dependency; this file's Status updated and the README line kept in step.
