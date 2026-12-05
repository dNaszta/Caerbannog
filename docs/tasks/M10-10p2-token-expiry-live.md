# M10-10 part 2: "Token expired" from the live broker (spike S-L2, then data-rabbit)

Milestone: M10    Depends on: M10-10 part 1 (branch `M10-10-chip-token-expired`, HEAD 37eb1b87, NOT merged to main da7e4260), M10-00 (S-A, S-L, S-J)    Size: M (spike done; production M: data-rabbit S, core M, mcp S)

Status: RE-SCOPED 2026-12-05 (architect) after spike S-L2 (commit 1cf76eea) and owner decision D-B (option 1). Spike DONE. No owner decision open.

**Merge order: part 1 first** (`M10-10-chip-token-expired`, which M10-10c and M10-10d stack on), then this branch. This branch contains part 1's commits; do not merge it into main before part 1.

## Goal
A 401 that the broker gives to a data call mid-session, for a credential it refused (an expired token looks exactly like a wrong password, S-L2), is a typed result `SignInRefused` that the app shows as "Sign-in refused" with the token hint (token-shaped saved password) or "Credentials were refused" (otherwise), moves the link to Failed like a lost connection, and never says "Token expired". The part 1 "Token expired" state stays built and dormant: nothing the app can observe is certain enough to trigger it.

## Why
Spec "Connection lifecycle (M2 D1, D2, D6, D7)" and "Access view (M10)"; owner decision Q4 (2026-11-25); `docs/tasks/M10-10-chip-token-expired.md` (Update 2026-12-03, finding 2 and 3, D-B). The honesty rule: the app never claims what it cannot observe.

## What is already measured (do not re-measure; cite)
- S-L (`M10-00-spike-results.md`): fresh connect with expired, badly signed, unknown-key or garbage token = management 401 `{"error":"not_authorized","reason":"Not_Authorized"}`, same as a wrong password; AMQP connection outliving its token was closed with 320 `credential expired` about 10 s after the end.
- S-A and M10-09 G1: `GET /api/whoami` of a token user returns `is_internal_user=false`; a user without a management tag gets 401 (S-A: `i-none`, `t-none`); basic auth with the token as password works with any user name.
- The app has no AMQP connection: only the stream client (Environment) and per-call management HTTP. So 320 on AMQP says nothing about what this app sees.

## Spike S-L2: DONE (commit 1cf76eea, `M10-00-spike-results.md` section "S-L2")
Facts this task builds on (measured on 4.4.1): rows a to f (expired, minted-expired, bad signature, unknown kid, garbage, nonexistent user, wrong internal password) are byte-equal 401 `{"error":"not_authorized","reason":"Not_Authorized"}`; "no management tag" is 401 `{"error":"not_authorised","reason":"Not management user"}`; permission refusals are 401 or 404 with British `not_authorised` bodies (`Not administrator user`, `Access refused.`, 404 `not_found`), not 403; the broker closes stream connections at exp + 0.5 to 1 s but the reason is only in the broker log, the Stream client sees `ShutdownReason.UNKNOWN`, the app holds only the Environment and sees only the next failing call as `LocatorNotAvailableException` (fresh Environment: `AuthenticationFailureException` code 8); `whoami` says `is_internal_user=false` for token users while valid and is the same 401 after expiry; `isTokenShaped` has a false positive (internal user with a JWT-shaped password).

## Decision D-B (owner, 2026-12-05): option 1
Bare mid-session 401 on a token profile: "Sign-in refused" with the existing hint. No inference. Recorded in the part 1 brief and in `docs/spec.md` (Connections row).

## Technical decisions (architect)

**(a) The typed result and where it goes.**
- `ManagementErrors.map(status, on404)` gets the body: `map(status, body, on404)`. A 401 whose parsed `reason` is exactly `Not_Authorized` (positive match, next to `isNotManagementUser`, same untrusted-JSON parser, body never passed on) is `CatalogResult.SignInRefused`. Every other 401 stays `NotAuthorised` (`Not management user`, `Not administrator user`, `Access refused.`, unparsable body: the safe, existing side), 403 stays `NotAuthorised`, 404 unchanged. Same rule in `ManagementAccessGateway.read` (l.207): `401 -> NoManagementTag | SignInRefused | NotAuthorised`; `asAccess` and `andThen` get the new branch. New value `AccessResult.SignInRefused` next to `TokenExpired` (which stays, dormant).
- `RabbitMqConnectionGateway.probe` (connect time) is unchanged: it already maps this 401 to `CREDENTIALS_REFUSED`, the existing D-A step turns it into the right words.
- Core entry point, mirror of `tokenExpired`: `ActiveConnection.signInRefused(source)`, called by `RefreshLoop.ask` for `CatalogResult.SignInRefused` and by `askAccess` for `AccessResult.SignInRefused`. It moves the link to `Failed(reason)`, closes the clients once (the `connectionLost` path), no reconnect, no re-login, no keychain read. The reason is picked from the HELD secret in memory (`heldSecret()`), with the part 1 rule of D-A: `SecretGuard.isTokenShaped` gives `SIGN_IN_REFUSED` (hint), otherwise `CREDENTIALS_REFUSED`. This is D2's original rule ("a 401 on a data call is Failed(Credentials were refused)"), now built.
- Why link level and not a banner per view: today Topology, Streams and Stream clients treat `CatalogResult.NotAuthorised` as "not allowed" (`notAllowed()` clears the data and says cannotRead), which is WRONG for an expired token (it looks like a missing permission and drops the rows). A distinct result avoids that, and the link-level state reuses the stale/"lost" handling that all seven view models already have through one predicate, so no new banner is built per screen. `Access` tabs keep their own `refusalBanner` machinery for a refused refresh with data (`AccessShared.refused`): they no longer receive the bare 401 as `NotAuthorised` but as `SignInRefused`, which goes to the link, so their banner is the shared lost banner with the reason text and hint. Their 403/permission `NotAuthorised` paths are untouched.
- The shared predicate: `LinkState.Failed.isLost` today is true only for `CONNECTION_LOST` and `TOKEN_EXPIRED`. A failed link that holds rows must be stale for `SIGN_IN_REFUSED` and `CREDENTIALS_REFUSED` as well. Change the predicate (suggest renaming to `keepsRowsStale`; the test developer updates the pin in part 1's `LinkStateTest`/view-model tests knowingly, call it out) rather than adding a second check. A failed CONNECT has no rows, so nothing changes there.
- Banner words in the stale banner: the hint sentence exists (`LinkState.kt` l.82, `AccessTexts.connectFailureMessage/Detail`); the view models take it from there. This covers the review finding of M10-10d for the mid-session banner; `M10-10d` for the failed-connect screens stays a separate optional follow-up.
- Existing distinct paths intact (each pinned by a test): `Not management user` (connect: `probe` returns null, whoami path in `ManagementStreamCatalog` l.57; Access: `NoManagementTag`), `Not administrator user` and `Access refused.` (`NotAuthorised`, the screens' own refusal), 404 `NotFound`, 403 `NotAuthorised`.

**(b) Token fact at connect (`is_internal_user` from `whoami`): NOT needed. P2 is dropped.** Reasons: (1) the hint rule is already decided by D-A as the shape of the saved password, and it is available in memory in `heldSecret()` at any time, with no extra request, no new state and no keychain read; (2) the whoami fact would only refine a hint sentence that already says "may have expired or be wrong", and after expiry whoami cannot be asked again, so it would have to be kept as one more per-connection field (a secret-adjacent fact in a holder) for a gain of one word; (3) the gaps are harmless: a false positive (internal user with a JWT-shaped password refused) gets the "may have expired or be wrong" hint, which is still true and says nothing false about a token being the cause; a token user without the management tag never reaches this path (401 `Not management user`, a distinct body, unchanged) and gets no fact from whoami anyway (S-L2, S-A); a token user whose token is not JWT-shaped cannot exist on this broker. Nothing about the whoami fact is built; `SessionState` and `LinkState` carry no token flag. If the owner ever wants the hint decided by the broker, that is a separate task.

**(c) P3 (stream close) is NOT built.** Reason, measured: the close reason exists only in the broker log; the Stream client reports `ShutdownReason.UNKNOWN` with no code or text; the app keeps no listener on the Environment and cannot observe the close; the only event is the next failing call, a generic `LocatorNotAvailableException`. Nothing certain, so nothing may say "Token expired". The stream path keeps the existing generic "Locator not available" message. Check, do not change: the developer finds where a fresh Environment's `AuthenticationFailureException` code 8 maps today and pins with a test that it never becomes `TOKEN_EXPIRED`.

**(d) P4 MCP.** `AccessToolReads.asToolState` (l.489): `AccessResult.SignInRefused` and `AccessResult.TokenExpired` map to `AccessToolResult.Refused` (with `SecretGuard.REASON_REFUSED`), not `Unreadable`. `McpServer` (l.598, l.1070) handle `CatalogResult.SignInRefused` with the text "Sign-in refused" (no token claim, no body); `NotAuthorised` text unchanged. No new field, no new tool, no `tokenExpired` claim, no Shovel tool.

**(e) Live regression half `RealBrokerM10TokenExpiryTest`** (tag `broker`, no `Spike` in the name; `:data-rabbit:brokerTest`; outside the M10-09 gate, `RealBrokerM10GateTest` untouched and 8 of 8). On 4.4.1 with the OAuth 2 broker and the S-L2 fixtures (token life 25 s, bounded poll, no bare sleep):
1. before expiry the app's gateways answer 200 for whoami and a data call;
2. after expiry the SAME calls through the app's `ManagementStreamCatalog`, `ManagementTopologyCatalog` and `ManagementAccessGateway` return `SignInRefused`, and NEVER `TokenExpired` (assert the type);
3. a wrong-password internal user, a bad signature and a garbage token give the same `SignInRefused` (the app cannot tell, by design);
4. the paths that must stay: internal user without management tag gives `NotAuthorised`/`NoManagementTag` and is not `SignInRefused`; token user with the `management` tag on an administrator-only call (`Not administrator user`) is `NotAuthorised`; a missing permission (404) is `NotFound`;
5. every request the test's recording client sent in this class is a GET (no write of any kind);
6. no token, payload, key or password text in any result `toString` (scan with `AccessSecrets`); cleans up its users.
The spike class `RealBrokerM10SpikeTokenExpiryTest` stays as is.

**(f) Scenario and wording.** The `@broker` scenario goes into `tests/bdd/features/13_connection_lifecycle.feature` (tags `@M10 @broker @m10-10`): "A real broker refusing an expired token mid-session shows Sign-in refused and never Token expired". Its steps are covered by `RealBrokerM10TokenExpiryTest` (acceptance suites filter `not @broker`). Fake-broker scenarios (new, `@fake-broker @m10-10`, feature 13): "A refused data call with a token-shaped password shows Sign-in refused with the hint and keeps the rows stale", "A refused data call with a plain password shows Credentials were refused", "A missing permission is not a refused sign-in" (the Not administrator user and Not management user paths keep their screens), "The stream refresh stops while the sign-in is refused" and "The token and the password never appear in the chip, the popup or the banner after a mid-session refusal". Part 1's nine scenarios keep their meaning ("Token expired" still shows when the fake gateway reports it; the real app just never does). Wording: NO new product wording is needed; all texts exist (`SIGN_IN_REFUSED`, `CREDENTIALS_REFUSED`, the hint at `LinkState.kt` l.82). `Main.dc.html` draws both states already (`sign-in-refused`, `credentials-refused`); a mid-session variant uses the same chip and popup, with the rows stale: no redraw. No owner decision is open.

## Tasks (one developer, in order; TDD)
| Id | Title | Module | Size | Tests first |
| --- | --- | --- | --- | --- |
| p2-1 | Typed `SignInRefused` from `ManagementErrors.map` (body-aware) and `ManagementAccessGateway.read`, with the paths that stay | data-rabbit | S | unit tests with a stubbed `ManagementHttp`: `Not_Authorized` 401 gives `SignInRefused`; `Not management user`, `Not administrator user`, `Access refused.`, empty or garbage body give `NotAuthorised`; 403 `NotAuthorised`; 404 unchanged; body text never in `toString` |
| p2-2 | `ActiveConnection.signInRefused(source)`, `RefreshLoop.ask` and `askAccess` branches, reason from the held secret, predicate renamed or widened, seven view models via the predicate, Topology/Streams/StreamClients no longer clear data on a refused sign-in | core (+ `core-testing` fake flags `signInRefused` on `FakeStreamCatalog`, `FakeTopologyCatalog`, `FakeAccessGateway`) | M | `ActiveConnectionSignInRefusedTest`, one view-model test per screen family (rows stay stale, no `cannotRead`), `SecretGuard` property test that no secret reaches state; 5 fake scenarios in feature 13 |
| p2-3 | MCP mapping to `Refused`, `McpServer` text for `CatalogResult.SignInRefused` | mcp-server, core `AccessToolReads` | S | `AccessToolReads` tests for `SignInRefused` and `TokenExpired` to `Refused`; an MCP test that the text has no body and no token claim |
| p2-4 | Live regression half `RealBrokerM10TokenExpiryTest` and the `@broker` scenario text | data-rabbit tests, feature 13 | S | the six checks of (e); runs after p2-1 and p2-2 are green |
Order: p2-1 and p2-2 may be written in parallel (the fake flag is the contract), p2-3 after p2-2, p2-4 last. The test developer writes the red tests first; the senior developer builds.

## Acceptance
- BDD: the five new fake scenarios and the one `@broker` scenario above in `tests/bdd/features/13_connection_lifecycle.feature`; part 1's nine `@m10-10` scenarios stay green (the predicate change must not break them; where a pin changes by design, say so in the hand-back).
- Live: `./gradlew :data-rabbit:brokerTest --tests '*RealBrokerM10TokenExpiryTest*'` and `*RealBrokerM10GateTest*` (8 of 8). Fast: `:data-rabbit:test`, `:core:jvmTest`, `:ui:jvmTest`, `:mcp-server:test`, acceptance once before merge.
- Rule checks: no plain path added, no queue message read, GET only, no body or token in any string, no token flag in `SessionState` or `LinkState`.

## Design notes
`data-rabbit` knows bodies (the only module that does); `core` knows only typed results. `ManagementErrors.map` gains a body parameter: all four callers (`ManagementStreamCatalog` l.61 and l.93, `ManagementTopologyCatalog` l.67, `ManagementMqttCatalog`) pass `reply.body`. The mapping decides by the parsed `reason` field only. `core`: one new entry point mirroring `tokenExpired`; no new pattern.

## UX
No new screen, no redraw (see (f)). States to see: connected, sign-in refused with stale rows (token-shaped), credentials refused with stale rows (plain), both with and without Not encrypted.

## MCP
Evaluated: no new tool and no new field; one mapping change (d). A headless call has no history and must not claim expiry.

## Open points
- None needing the owner. The developer reports where a pin changes (the `isLost` predicate) and where the code 8 mapping lives (c).
- Unmeasured and out of scope: MQTT connection outliving a token, `update-secret`, Keycloak (AQ11).
- Do not announce "Token expired" anywhere: the real app does not produce it.

## Definition of done
Red tests first, then green; `RealBrokerM10TokenExpiryTest` green on 4.4.1; `RealBrokerM10GateTest` unchanged and green; no unrelated change; spec and scenarios as listed; architect review.

## Status
- 2026-12-04 (architect): first brief (spike S-L2 spec).
- 2026-12-05 (architect): RE-SCOPED after S-L2 and D-B option 1. Read: S-L2 section of `M10-00-spike-results.md`, `ManagementErrors.kt`, `ManagementAccessGateway` (read, asAccess, andThen), `AccessShared.kt` (refused, askAccess), `TopologyViewModel`/`StreamListViewModel` (`notAllowed` on NotAuthorised), `AccessToolReads` l.489, `McpServer` l.598 and l.1070, `ActiveConnection` (heldSecret, tokenExpired), `ConnectionSession` l.126. Changed: this brief, the D-B line of `M10-10-chip-token-expired.md`, the Connections row of `docs/spec.md`, the README row. Found: Topology, Streams and Stream clients treat the bare 401 as "not allowed" and clear rows, so the fix is wider than a label. Not run: no Gradle, no broker.
