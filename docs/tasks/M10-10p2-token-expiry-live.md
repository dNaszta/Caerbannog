# M10-10 part 2: "Token expired" from the live broker (spike S-L2, then data-rabbit)

Milestone: M10    Depends on: M10-10 part 1 (branch `M10-10-chip-token-expired`, HEAD 37eb1b87, NOT merged to main da7e4260), M10-00 (S-A, S-L, S-J)    Size: M (spike S, production S to M)

Status: BRIEFED 2026-12-04 (architect) on branch `M10-10p2-token-expiry-live`, created from `M10-10-chip-token-expired`. Step 1 (spike S-L2) has no blocker and needs no owner decision. D-B is framed for the owner AFTER the spike, not before.

**Merge order: part 1 first** (`M10-10-chip-token-expired`, which M10-10c and M10-10d stack on), then this branch. This branch contains part 1's commits; do not merge it into main before part 1.

## Goal
In the shipped app, "Token expired" appears exactly when the app can observe expiry with certainty, and never for a wrong password or a fresh refused connect. Today nothing in `data-rabbit` produces `CatalogResult.TokenExpired` or `AccessResult.TokenExpired` (the part 1 state is dormant); this task decides from measured facts what produces them.

## Why
Spec "Connection lifecycle (M2 D1, D2, D6, D7)" and "Access view (M10)"; owner decision Q4 (2026-11-25); `docs/tasks/M10-10-chip-token-expired.md` (Update 2026-12-03, finding 2 and 3, D-B). The honesty rule: the app never claims what it cannot observe.

## What is already measured (do not re-measure; cite)
- S-L (`M10-00-spike-results.md`): fresh connect with expired, badly signed, unknown-key or garbage token = management 401 `{"error":"not_authorized","reason":"Not_Authorized"}`, same as a wrong password; AMQP connection outliving its token was closed with 320 `credential expired` about 10 s after the end.
- S-A and M10-09 G1: `GET /api/whoami` of a token user returns `is_internal_user=false`; a user without a management tag gets 401 (S-A: `i-none`, `t-none`); basic auth with the token as password works with any user name.
- The app has no AMQP connection: only the stream client (Environment) and per-call management HTTP. So 320 on AMQP says nothing about what this app sees.

## Step 1: spike S-L2 (run FIRST, before any production line)
Class `RealBrokerM10SpikeTokenExpiryTest` (name contains `Spike`, tags `broker` and `spike`, so it runs in `:data-rabbit:brokerSpikeTest`; `BrokerTestSplitGuardTest` enforces this). Broker: `accessBroker()` from `AccessSpikeSupport.kt` (RabbitMQ `BrokerImages.CURRENT_4X`, 4.4.1, OAuth 2 backend with the spike signing key), personas and clients from `AccessSpikeClients.kt` (`AccessEnv`, `streamOp`, `outcomeOf`, `LiveClients`), minting with `mintJwt`/`accessToken`, leaks scanned with `AccessSecrets`/`AccessFacts` as in `RealBrokerM10GateTest`. Token lifetime 20 to 30 s (S-L used 12 s and saw the broker act about 10 s after the end; keep the wait bounded, poll with a clear failure message, no bare sleep). One token user with the management tag `administrator` and full scopes on `/`. Use the app's OWN clients (`ManagementHttp`/`ManagementAccessGateway`/`ManagementStreamCatalog`, `RabbitMqConnectionGateway`, the Stream Java client built as the app builds it), not the raw helper, wherever the question is "what does the app see".

Questions (record every answer, with the 4.4.1 image tag and date, in a new section "S-L2 token expiry seen by the app" of `docs/tasks/M10-00-spike-results.md`; fixtures `s-l2-*`):

- **Q1 management, expired token.** Before expiry: `GET /api/whoami` and one data call (`/api/queues` or a stream list) with the token as password: 200. After expiry (same token, same call): status, full body, any header (`WWW-Authenticate`), any text that differs from a wrong credential. Is there any difference at all?
- **Q2 comparison table, same call, same endpoint.** Statuses, bodies and headers for: (a) expired token; (b) token with bad signature; (c) unknown `kid`; (d) garbage text; (e) a never-valid token for a user that does not exist; (f) wrong password of an internal user; (g) internal user without a management tag (expect 401 `Not management user`, see `ManagementErrors.isNotManagementUser`); (h) token user without a management tag; (i) a valid token with the permission missing for the call (403). The result is a matrix; the question it answers: is "expired" distinguishable from "wrong" on a data call, in status, body or header?
- **Q3 stream client, connection outliving its token.** With the Stream Java client as the app builds it: open an Environment with the token as password, create a producer or a short unnamed consumer connection and keep it open past expiry (bounded wait). Does the broker close the stream connection? When (seconds after exp)? What do the app's client and its shutdown/state listeners see (listener status, exception type, close code, reason text)? Is the text exactly distinguishable (for example `credential expired`) or generic? Does a NEW stream call on the same Environment after expiry fail, and how (exception type, stream response code)? Does the app's existing browse path (short-lived unnamed reads) simply fail with auth code 8 on the next read?
- **Q4 stream, what the app can observe in practice.** Is the close of an idle stream connection visible to the app code at all (the app opens short-lived readers), or is the only observable event the next failing call? State this plainly.
- **Q5 the token fact.** Which of these is recognisable from `/api/whoami` while the token is valid: `is_internal_user=false`; anything else (S-A says `tags` come from the token scope)? Therefore: can the held connection record "this profile signs in with a token" at connect from `whoami` (`is_internal_user=false`), without decoding the token? After expiry `whoami` is a 401, so the fact must be taken at connect and kept. Also check: does the token-shaped saved password (`SecretGuard.isTokenShaped`, part 1) agree with `is_internal_user=false` for every token persona of S-A (a token user whose password is not a JWT cannot exist on this broker; confirm), and is there an internal user whose password is JWT-shaped (the false-positive case)?
- **Q6 timing.** Does the management API stop accepting the token exactly at `exp`, or after a grace (clock skew)? Report the offset in seconds measured over one token (not a guarantee; label it as one measurement). Matters for the test's bounded wait only.
- **Q7 (optional)** `update-secret` is out of scope (the app never refreshes). Do not measure.

Spike output: the new section in `M10-00-spike-results.md` with the matrix of Q2, a verdict line per question, a "leaks: none" scan line, and `README.md` row note. No production code in this step. The spike test records facts and asserts only that the scan found no leak and that the facts it needs to be reproducible hold (it is a measuring class; assertions on measured facts belong to step 3's regression half).

## Step 2: owner decision D-B, AFTER the spike (the architect writes the options, the owner decides)
Frame with the measured Q1 to Q4 facts. The question: a mid-session data call (profile known to hold a token from the connect-time `whoami`, earlier calls succeeded) gets 401. Options:
- **(1) Certain only.** "Token expired" only when the app observes something distinguishing (an expired-specific body or header from Q1/Q2, or a stream close reason from Q3/Q4); the bare 401 is "Sign-in refused" with the hint "The token may have expired or be wrong." (the part 1 fresh-connect wording). Always honest.
- **(2) Inference.** Bare 401 on a profile that held a token and worked before = "Token expired". It can also be a revoked key or a changed audience; the app would claim what it did not observe.
- **(3) Hybrid.** Stream close reason says expired (certain) -> "Token expired"; bare management 401 -> "Sign-in refused" with the hint.
RECOMMENDATION: (1), which is (3) if Q3 shows a readable close reason the app can observe, and plain (1) with the bare-401 fallback if Q2 shows no difference. Never (2) without the owner's explicit acceptance, since a wrong claim is worse than a generic hint. If the spike finds a certain management signal (Q2), D-B disappears: the typed result is certain by construction.
Blocked until D-B: the choice of the 401 mapping only (below, item P1). Everything else in step 3 that does not depend on it may start after the spike.

## Step 3: production work in `data-rabbit` (after step 1; P1 also after step 2)
- **P1 typed 401 result.** In `ManagementErrors.map` (today `401, 403 -> NotAuthorised`): a 401 whose body is not `Not management user` becomes a distinct typed result. Names (the part 1 contract): `CatalogResult.TokenExpired` / `AccessResult.TokenExpired` ONLY if the spike shows it certain for a token profile (Q2 distinguishing signal, or D-B option (2) accepted by the owner). Otherwise the 401 maps to the fresh-refusal result (suggested `CatalogResult.SignInRefused` / `AccessResult.SignInRefused`, a new typed value; the Access view models already show their refusal banner, wording "Sign-in refused" plus hint when the connection holds a token) and `TokenExpired` stays produced only by the stream close reason if Q3 gives one. A 403 stays `NotAuthorised`. Match by status and mapped reason, never pass the body through (SecretGuard rules).
- **P2 token fact in the held connection.** `RabbitMqConnectionGateway.probe` today discards the `whoami` body. Read `is_internal_user` at connect (Q5) and keep a boolean "signs in with a token" in the per-connection holder next to the secret. NEVER in `SessionState`, `LinkState`, logs or errors. It selects between the typed 401 result of P1 and the plain refusal for a profile that is not a token profile (an internal user's 401 stays "Credentials were refused").
- **P3 stream close reason** only if Q3/Q4 show the app can see it: map it to the same `TokenExpired` entry point, through `ActiveConnection.tokenExpired(source)` (the part 1 single entry). If the app cannot observe it, write that in the spike results and build nothing.
- **P4 MCP.** `mcp-server` `AccessToolReads.asToolState` (follow-up (3) of the part 1 review) maps `AccessResult.TokenExpired` to `Unreadable`; change it to `Refused` (a token refusal is a refusal) with `SecretGuard.REASON_REFUSED` and the new `SignInRefused` value to `Refused` too. No new field, no `tokenExpired` claim (a headless call has no history; decision in the part 1 brief stays), no new tool.
- Also add the small unit test the part 1 review asked for if still missing (`SecretGuard.isTokenShaped` with an empty third part, finding 2).
- Out: refreshing a token, reading `exp`, any identity provider call, `update-secret`, automatic reconnect, any fallback to plain (D9a untouched), changes to `core`/`ui` beyond what a new typed value forces.

## Tests (TDD order)
1. Spike class (step 1), then facts recorded.
2. Red tests first, fakes only, in `data-rabbit` unit tests with a stubbed `ManagementHttp`: 401 with `Not management user` stays as today; 401 `Not_Authorized` on a token-holding connection gives the typed result chosen by D-B; the same on a non-token connection gives the plain refusal; 403 gives `NotAuthorised`; the token flag is never in any `toString` of a state/result; `AccessToolReads` mapping test for `Refused`.
3. Live regression half `RealBrokerM10TokenExpiryTest` (tag `broker`, NOT `spike`, no `Spike` in the name), in `:data-rabbit:brokerTest`, outside the M10-09 gate (`RealBrokerM10GateTest` is not touched and stays green): one token user, a token with a short life, a held connection from the app's gateway; before expiry the calls work and the token fact is true; after expiry (bounded wait) the app's gateway returns the typed result that D-B chose, and a wrong-password internal user on the same broker returns the plain refusal, not the token result; no token text, payload or secret in any result `toString` (scan with `AccessSecrets`). If Q3 gave a close reason: a second scenario in the same class for the stream connection. Cleans up users and connections it created.

## Acceptance
- BDD: part 1's nine `@m10-10` scenarios stay green (`13_connection_lifecycle.feature`, `23_access_sign_in.feature`; fakes). New scenario for the live case: one `@broker` scenario added to `tests/bdd/features/13_connection_lifecycle.feature` (tags `@M10 @broker @m10-10`), written by the test developer in step 2 AFTER the spike facts, titled by what D-B decided ("A real broker closing a token connection after expiry shows Token expired" or "... shows Sign-in refused with the token hint"); acceptance suites filter `not @broker`, so nothing new runs there. Its steps are covered by `RealBrokerM10TokenExpiryTest`.
- Live: `./gradlew :data-rabbit:brokerSpikeTest --tests '*RealBrokerM10SpikeTokenExpiryTest*'` (step 1), `./gradlew :data-rabbit:brokerTest --tests '*RealBrokerM10TokenExpiryTest*'` and `*RealBrokerM10GateTest*` (step 3; the gate must stay 8 of 8).
- Fast: `:data-rabbit:test`, `:mcp-server:test`, `:core:jvmTest` (no change expected), acceptance suites once before merge.
- Rule checks: no plain path added, no queue message read, no body or token in any string, the token fact absent from `SessionState`.

## Design notes
Module `data-rabbit` (gateways), one line in `mcp-server`. Broker is real in the spike and the regression half, stubbed `ManagementHttp` in unit tests, the part 1 fakes in core and acceptance. The typed result flows through the part 1 entry points `RefreshLoop.ask` and `askAccess` into `ActiveConnection.tokenExpired(source)`; no new path in `core`. If D-B chooses a fresh-refusal result for the bare 401 and the name `SignInRefused` is new in `CatalogResult`/`AccessResult`, the `when` branches in core and `ManagementAccessGateway` get one more case and the view models show the existing refusal wording; keep that change minimal and call it out in the hand-back.

## UX
No new screen. Words are the part 1 texts (`Main.dc.html` section "Token expired and sign-in refused (M10-10)", `Access.dc.html` P12, P13). If D-B changes which of them appears for the bare 401, nothing is redrawn: both wordings exist.

## MCP
Evaluated. No new tool and no new field. One mapping change: token refusal results become `AccessToolResult.Refused` instead of `Unreadable` in `AccessToolReads.asToolState` (P4). Reason for no expiry claim: a headless call opens a held connection per tool call and has no "was connected before" history; it cannot tell expiry from a wrong password (honesty rule). No Shovel tool, none touched.

## Open points
- D-B (owner, after the spike, step 2). Meanwhile nothing in the app says "Token expired".
- Facts that stay unmeasured unless the spike takes them: clock-skew grace beyond one measurement (Q6), MQTT connection outliving its token, `update-secret`, Keycloak (AQ11, skipped).
- If Q3 shows the broker never closes a stream connection on expiry (or the app cannot see it), part 2 ships only P1, P2 and P4, and the spike result says so; that is a valid outcome.
- Do not announce "Token expired" as working before the live regression half is green.

## Definition of done
Spike facts recorded in `M10-00-spike-results.md`; D-B decided and written in the part 1 brief and the spec D2 line; tests written first and red for the right reason, then green; `RealBrokerM10TokenExpiryTest` green on 4.4.1; `RealBrokerM10GateTest` unchanged and green; no unrelated change; spec and scenarios updated; architect review.

## Status
- 2026-12-04 (architect): brief written against `M10-10-chip-token-expired` HEAD 37eb1b87 (main da7e4260). Read: part 1 brief (update, D-A, D-B, status lines, review follow-ups), `M10-00-spike-results.md` (S-A, S-J, S-L, S-M), `ManagementErrors.kt`, `RabbitMqConnectionGateway.probe` (l.96 to 104), `AccessSpikeSupport.kt`/`AccessSpikeClients.kt` helper list, `RealBrokerM10GateTest` G1 header. Not run: no Gradle, no broker. No spec or scenario change yet (the live scenario is written after the spike).
