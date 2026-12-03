# Connection chip says "Token expired"

Milestone: M10    Depends on: M10-00 (DONE 2026-11-25, S-L measured), M10-02 (Access gateway and token-refusal state), M10-01 (mockup reviewed)    Size: L (split in two, see "Update 2026-12-03")    Status: BRIEFED against main da7e4260 (architect, 2026-12-03); D-A decided 2026-12-03; D-B open (part 2 only); D-C is the architect's default, shown in the mockup `Main.dc.html` (section "Token expired and sign-in refused (M10-10)"), owner review pending

## Update 2026-12-03 (checked against main da7e4260; read this first, it overrides the text below where they differ)

What the code is today (read, not assumed):
- `LinkState.Failed(name, reason: String)` in `core/connections/LinkState.kt`; reasons are string constants in `ConnectionFailureReason` (no sealed type). Five view models go stale and show the "lost" banner only on `reason == CONNECTION_LOST` (`TopologyViewModel` l.257, `StreamListViewModel` l.206, `StreamClientsViewModel` l.149, `AccessViewModel` l.147, `PermissionsViewModel` l.178, `SignInViewModel` l.133, `ClientsViewModel` l.218). A new reason that none of them know would NOT mark data stale.
- The only code path that turns a broker answer into a lost link is `RefreshLoop.ask` -> `ActiveConnection.connectionLost(source)`, and only for `CatalogResult.Unreachable`. D2's "a 401 on a data call is Failed(Credentials were refused)" is NOT implemented: a 401 on a data call is `CatalogResult.NotAuthorised` (401 and 403 together, `ManagementErrors.kt` l.18), and the Access view models turn it into their own `refusalBanner` with the data dimmed. The link stays Connected.
- `RabbitMqConnectionGateway.probe` (connect time) maps 401 (not the "not management user" body) and 403 to `CREDENTIALS_REFUSED`; it discards the `whoami` body, so the app does not know `is_internal_user` at connect. Only the Access view models read it (`AccessViewModel` l.286, `SignInPresenter` l.27).
- The app holds no AMQP connection. Its live things are the stream client (environment) and per-call management HTTP. The code 320 `credential expired` was measured on an AMQP connection (S-L). Not measured: what a stream-protocol connection does when its token expires, and whether the app sees it at all. The only signal the app is sure to get is the management 401 on the next data call, and S-L measured that a 401 for an expired token is the same body as for a wrong password.
- `Main.dc.html` has no chip state for this; `Access.dc.html` draws chip, popup row, banner (P12, P13) as a preview only.
- MCP: the MCP server has no `LinkState` and no chip; it opens a held connection per tool call. `M10-08` (merged) maps a refusal to `AccessToolResult.Refused` with `SecretGuard.REASON_REFUSED`. DECISION: no MCP change, no new tool, no `tokenExpired` field: a headless call has no "was connected before" history, so it cannot tell expiry from a wrong password and must not claim it (the honesty rule). Recorded here; the "Decide in M10-08" line in the MCP section below is closed.

What the app does with the state (answers the safety questions):
- LABEL ONLY plus the same handling as a lost connection (D2). On entering `Failed(TOKEN_EXPIRED)` the clients are closed (`supersede` + `closeQuietly`, the existing path), `heldSecret()` returns null, the rows stay stale, Retry (Connect again) is offered. The token is not read, decoded, refreshed, replaced or deleted; it stays in the OS keychain where the user put it. No automatic reconnect, no automatic re-login, no fallback to another credential, no fallback to plain (D9a untouched).
- Retry reads the keychain again. If the user pasted a new token in the connection settings, it connects; if not, the fresh connect is refused and the state becomes the fresh-connect refusal (below), never "Token expired" again.
- No token, part of it, or exception text in `LinkState`, chip, popup, panel, logs or errors: the reasons are constants, the mapping reads only the status code and the mapped reason, never the body (SecretGuard rules). Scenario "The token and the password never appear..." covers it, plus a property test that the two new constants are not token-shaped.

Findings that change the brief:
1. **Scenarios 2 and 3 contradict each other and feature 13 line 59.** At a fresh connect the app cannot know whether the held password is a token (`is_internal_user` is read only after a connect; AQ3 forbids decoding). Scenario 3 says a refused plain password shows "Sign-in refused"; the pinned example at feature 13 l.59 and this brief's "No change for non-token profiles" say "Credentials were refused". Resolved by D-A (a), 2026-12-03: scenario 3 says "Credentials were refused".
2. **"A 401 on a data call is treated as token expiry" needs new plumbing**: today `NotAuthorised` hides 401 vs 403 and "no management tag" vs "token refused". It needs a distinct, typed gateway result (suggested `CatalogResult.SignInRefused`, produced only for a 401 whose body is not "not management user") and the connect-time token fact (`is_internal_user`, kept in the held connection, never in `SessionState`).
3. **The 320 signal is not proven to reach this app.** A live broker spike (S-L2, below) must measure a stream client connection outliving its token before the "certain" label is built on it.
4. The five lost-handling checks must share one predicate (suggested `LinkState.Failed.isLost`, true for CONNECTION_LOST and TOKEN_EXPIRED) so the new reason is handled once, not copied seven times.

Split (one branch each, part 2 after part 1 is merged):
- **M10-10 part 1 (M, core + ui + desktopApp wiring, fakes only):** the state, texts, shared predicate, `ActiveConnection.tokenExpired(source)` as the one entry point (mirror of `connectionLost`), chip, popup row, panel line, Main mockup; view models stale/stop-refreshing; the fresh-connect refusal wording . The trigger is a typed `CatalogResult` value from the (fake) gateway. Scenarios: 13 "An established connection closed because its token expired shows Token expired", "A new connect with a refused token cannot be told from a refused password", "A refused password does not say Token expired" , "A connection with Token expired keeps the last data as stale and offers Retry", "The stream refresh and the Access tabs stop refreshing while the token is expired", "The token and the password never appear in the chip, the popup or the message", "Retry after a new password is saved connects again"; 23 "A token the broker refuses is reported without echoing it", "A live connection closed because its token expired says so". 9 scenarios, all `@fake-broker`.
- **M10-10 part 2 (M, data-rabbit, live broker):** spike S-L2 first (OAuth 2 broker 4.4.1, a short-lived token: what a stream client connection and a management call see after expiry; record in `M10-00-spike-results.md`), then the real mapping (`SignInRefused` for 401, token fact from `whoami` at connect, stream close reason if S-L2 shows one). Live scenario: YES, one `@broker` scenario (not selected by acceptance suites, they filter `not @broker`) in a class `RealBrokerM10TokenExpiryTest` (tags `broker` and `spike` for the measuring half, a `broker` regression half once facts are known); it is NOT part of the M10-09 gate (`RealBrokerM10GateTest` stays as is). Needs an OAuth 2 broker with a signing key the test mints tokens for; the fixtures of `RealBrokerAccessSpikeTest` (S-L) already do this.

Modules touched: `core` (LinkState, ConnectionFailureReason, ActiveConnection, 7 view models via the predicate, texts), `ui` (chip, popup row, panel line, banner text reuse of `AccessBanners`), `desktopApp` (wiring only, if the chip text source is passed; no new adapter), `core-testing` (fake gateway result), `acceptance-tests` (steps), `data-rabbit` (part 2 only). `mcp-server`: none.

Product decisions (recommendation first; nothing in part 1 blocks except where named):
- **D-A DECIDED (owner, 2026-12-03), option (a):** the held password's shape picks the text, using the existing `SecretGuard` JWT shape (a shape test, not decoding, AQ3 holds). A token-shaped password refused on a fresh connect shows "Sign-in refused" plus the hint "The token may have expired or be wrong."; any other password shows "Credentials were refused" (feature 13 line 59 stays true, no mention of a token). Scenario 3 now says "Credentials were refused". Options (b) and (c) not taken.
- **D-B (blocks part 2 only):** mid-session 401 on a data call, profile known to be a token user (whoami at connect) and earlier calls succeeded: say "Token expired" (inference: the same token worked before, only time passed; could also be a revoked key) or "Sign-in refused" (honest, certain). Recommended: "Token expired" only for the broker closing the connection with `credential expired` if S-L2 shows the app can see it; for the bare 401 use "Sign-in refused" with the hint, unless the owner accepts the inference. The current brief text accepts the inference; it was not an owner decision.
- **D-C (part 1, cosmetic; architect DEFAULT, drawn in `Main.dc.html` for the owner to judge):** the chip wording when the link is just "Connection lost" stays as today (recommended; the owner's open question in M10-01), and on Token expired the chip is red with the user action "Edit connection" next to Retry? Recommended: Retry only plus the popup sentence that points at the connection settings; no new chip action.

## Goal
When the broker refuses the sign-in of a profile whose password is a token (OAuth 2, AQ4), the app bar chip and its popup row say "Token expired" instead of a generic failure, and every screen that shows the connection behaves as for a lost connection with that reason.

## Why
Owner decision on Q4, 2026-11-25: the chip itself says so. Spec "Connection lifecycle (M2 decisions D1, D2, D6, D7)" and "Access view (M10)" (token expired is a first-class state, AQ4). A token has a lifetime set by the identity provider, so the owner's users meet this often.

## Scope
In:
- A new reason in the connection state, `Failed(TokenExpired)` (or a reason value next to "Credentials were refused" and "Connection lost"), shown as "Token expired" on the chip, the chip popup row and the connection panel. The chip text is the owner's wording: "Token expired" is a PLACEHOLDER until the owner confirms the exact words; the popup explanation sentence is also a placeholder.
- Telling it from other refusals (MEASURED by M10-00, S-L, RabbitMQ 4.4.1):
  - A **live connection** whose token expires is closed by the broker with `CONNECTION_FORCED - credential expired` (reply code 320, about 10 s after the token's end in the test). That reason is certain: the chip says "Token expired". Over the management API a refresh of an expired token is a 401; the app already holds the profile's token, so a 401 on a data call of a connection that was Connected is treated the same way only when the profile holds a token and the earlier calls succeeded.
  - A **fresh connect** with an expired, badly signed, unknown-key or garbage token gets the generic 401 `{"error":"not_authorized","reason":"Not_Authorized"}` (AMQP `ACCESS_REFUSED`, stream code 8, MQTT 134): the same as a wrong password. The app CANNOT tell them apart, so the chip must not say "Token expired" there. The wording is approved by the owner (2026-11-25): "Sign-in refused" with the hint "the token may have expired or be wrong". This is also the text of the existing refusal banner of `Access.dc.html`.
  - How the app knows a profile holds a token: `whoami.is_internal_user = false` once connected; before the first successful connect it does not know, which is another reason for the generic fallback at connect.
- Behaviour while in that state: the same as Failed("Connection lost") (D2): the clients are closed, the last rows stay and are marked stale, Retry is offered; no automatic reconnect and no automatic token refresh (the app never talks to an identity provider). The stream refresh loop and the Access tabs stop refreshing (D3) and show the "token expired" refusal banner of `Access.dc.html` in place of the data. The text points at the connection settings, where the user pastes a new token as the password.
- Mockup: `docs/ux/Main.dc.html` gets the chip state and the popup row (and the connection panel line); `Access.dc.html` keeps its banner and may say the chip says the same. Mockup first, owner review, then code.
Out: refreshing or fetching a token, reading the token's expiry time (AQ3: no local decoding in v1), any identity provider call, any new control that changes the broker.

## Acceptance
- BDD, scenarios in `tests/bdd/features/13_connection_lifecycle.feature` (tags `@M10 @fake-broker @m10-10`), by name:
  - "An established connection closed because its token expired shows Token expired"
  - "A new connect with a refused token cannot be told from a refused password" (the fallback wording "Sign-in refused" with the hint "the token may have expired or be wrong" is approved by the owner, 2026-11-25; no `@needs-decision` left)
  - "A refused password does not say Token expired"
  - "A connection with Token expired keeps the last data as stale and offers Retry"
  - "The stream refresh and the Access tabs stop refreshing while the token is expired"
  - "The token and the password never appear in the chip, the popup or the message" (`@security`)
  - "Retry after a new password is saved connects again"
- A Compose UI test of the chip and popup row for this state, with `testTag`s kept stable.
- No change for profiles that are not token profiles: a refused password still reads "Credentials were refused".

## Design notes
`core`: a typed reason in the connection state (sealed result, no string matching in the UI); the decision "is this refusal a token expiry" is a pure function over what the gateway reports, unit-tested with fakes. `data-rabbit`: the mapping from the broker's 401 (matched by mapped reason, never by passing the body through, SecretGuard rules apply). `ui`: chip, popup row, panel line. The composition root wires nothing new.

## UX
`docs/ux/Main.dc.html`: chip state "Token expired" (with the Not encrypted marker still shown on a plain profile), popup row, panel line. States: connected, token expired, token expired and not encrypted.

## MCP
None for tools. The Access summary tool already reports the connection state; it may carry the same reason in its existing status field (`tokenExpired`), with no new tool and no token text. CLOSED 2026-12-03: no MCP change (see Update 2026-12-03): a headless call has no connection history, so it cannot tell expiry from a wrong password; `M10-08` already returns `Refused`.

## Open points
- DECIDED (owner, 2026-11-25, "in wording use recommended"): a fresh connect that the broker refuses with 401 shows "Sign-in refused" with the hint "the token may have expired or be wrong" on the chip, the popup and the banner (option (a)); options (b) and (c) were not taken. "Token expired" is shown only for a live connection closed with `credential expired` (code 320).
- Spike S-L2 (part 2, first step): a stream client connection outliving its token, and what the app sees.
- Not measured: a stream or MQTT connection outliving its token, token refresh (`update-secret`), the clock skew the broker allows.
- The popup explanation sentences are approved as drawn in `Access.dc.html` (P12, P13). Open for the owner: whether a lost connection should also change the chip.

## Definition of done
Tests written first and passing, no unrelated changes, mockup reviewed by the owner before the UI step, spec row and scenarios updated.

## Status
- 2026-12-03 (architect): brief checked against main da7e4260. Read: this brief, `M10-00-spike-results.md` S-L, `docs/spec.md` D2 and Q4 lines, `Main.dc.html` and `Access.dc.html` (P12, P13), features 13 and 23, `LinkState.kt`, `ActiveConnection.kt`, `RefreshLoop.kt`, `RabbitMqConnectionGateway.probe`, `ManagementErrors.kt`, the seven view-model lost checks, `McpServer` and `AccessToolReads` for MCP. Found: D2's 401 mapping is not built, scenarios 2 and 3 contradict feature 13 l.59, 320 is an AMQP fact not proven for the stream client. Changed: this brief (update section, split, decisions D-A to D-C, MCP closed, size L), scenario 3 tagged `@needs-decision`, README line. Not run: no test, no build, no broker. Next: owner answers D-A; then the architect (or the test developer) starts part 1 with the mockup step (`Main.dc.html` chip state, popup row, panel line), owner review, then tests first.
- 2026-12-03 (architect, after the coordinator's message): D-A decided by the owner, option (a). Scenario 3 fixed (tag `@needs-decision` removed, wording "Credentials were refused", scenario 2 now says "holds a token-shaped password", scenario 3 "not token-shaped", so both agree with (a)). Mockup part 1 drawn in `docs/ux/Main.dc.html`, section "Token expired and sign-in refused (M10-10)", five frames (ids `token-expired`, `token-expired-plain`, `sign-in-refused`, `credentials-refused`, `token-expired-stale`). Owner review of the mockup pending; no production code before it. Not run: no test, no build.
