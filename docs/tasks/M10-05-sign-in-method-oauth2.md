# M10-05: Sign-in method tab (token user and OAuth 2 plugin awareness)

Milestone: M10    Depends on: M10-02, M10-03 (both merged), M10-00 (DONE: S-A, S-B, S-C, S-J, S-L, S-M), AQ3 (no) and AQ4 (decided)    Size: L, delivered as two parts of size M (part 1 core and data, part 2 UI), same branch `M10-05-sign-in-method`, part 2 after part 1

## Goal
The Sign-in tab (third tab of the Access view) tells a token user "This connection signs in with a token from an identity provider.", always says what the view shows and does not show, shows the user, tags and virtual hosts RabbitMQ gives for that user labelled "Resolved by RabbitMQ from the token", says the permissions come from the token and cannot be listed, and tells an administrator or monitoring user whether the OAuth 2 plugin is loaded, without ever claiming the broker uses tokens or uses only its own users.

## Why
Spec "Access view (M10)" goal 3 and the honesty rule; spec "Spike `M10-00`: closed" (outcome B, detection decision). The owner's Keycloak users need to see that the view shows what RabbitMQ resolved and not the identity provider's setup.

## What is decided (outcome B, from `docs/tasks/M10-00-spike-results.md` S-A, S-B, S-C, S-J, S-L, S-M)
- No resolved permissions exist for a token user (404 on `/api/permissions/{vhost}/{user}` and `/api/users/{user}/permissions`; a `monitoring` or `management` token gets 401). The tab never shows a pattern table for a token user. Outcome A is dead; remove it from the plan.
- The OAuth 2 backend cannot be detected (`/api/auth` is 404; `/api/nodes` shows `applications` and `enabled_plugins`, not `auth_backends`). The tab therefore has no `InUse`, `NotDetected` or `CannotTell` for the backend. Replaced by two independent facts:
  1. **Statement** from `whoami.is_internal_user`: `false` is "token", `true` is "stored on the broker" (P11 text).
  2. **Plugin line** from `GET /api/nodes`, only for a user with the administrator or monitoring tag: `Loaded`, `NotLoaded`, `CannotTell(reason)`.
- Never "this broker uses tokens" for an internal user, never "this broker uses only its own users", never a guess.
- Token refusal and token expiry texts are not built here: they belong to `M10-10` (chip, popup, connection state; scenarios moved, see below). The Sign-in tab renders the banner that state gives it, the same component the Who am I tab uses (`refusalBanner`, `connectionBanner`, stale dimming).
- Scopes of the user's own token are never read (AQ3 answered no): there is no JWT decoding code at all in this task. The negative scenario asserts it.

## Scope
In, part 1 (core, data-rabbit, acceptance steps):
1. `AccessGateway.plugins()`: new read-only call `GET /api/nodes` -> `AccessResult<OAuthPlugin>`; `OAuthPlugin` is `Loaded | NotLoaded` (a typed value, not a Boolean). Parse rule: a node counts only when its object has the key `enabled_plugins` (S-C: the first call right after start returned 6 keys, later 98; a partial answer must be `CannotTell`, never `NotLoaded`). Loaded when the plugin name `rabbitmq_auth_backend_oauth2` is in `enabled_plugins` (or `applications`) of every node; mixed nodes -> `Unexpected("nodes differ")` which the view maps to `CannotTell`. The allow-list of fields kept is `name`, `enabled_plugins`, `applications`; nothing else of the answer is kept (no `config_files`, no `auth_mechanisms`). Add the path to the allow-list test `AccessAllowListTest` and to `AccessRequests`.
2. The view model asks `/api/nodes` only when the tags of `whoami` contain `administrator` or `monitoring` (S-C: 401 otherwise). Without the tags the plugin line is `CannotTell(NoTag)` and no request is sent. A 401 or 403 on `/api/nodes` anyway is `CannotTell(NotReadable)` and is NOT a sign-in refusal: it never sets `refusalBanner` or `Failed` (the user was read fine).
3. `SignInViewModel` in `core/access` (state in, events out, same shape as `PermissionsViewModel`: own shown flag, shared `RefreshLoop`, D2 stale handling, D3 stop refreshing when not shown, AQ6 nothing asked for a 3.x broker, the `NotEncrypted` banner). It reads `whoAmI`, `virtualHosts`, `plugins` (in that order; plugins only after whoami and only with the tag). It does not read permissions. Pure mapping `SignInPresenter` (whoami, vhosts result, plugin result) -> `SignInState`, unit-tested without coroutines.
4. `SignInState` (immutable, all display text, what is shown is what is copied): `screen` (NotConnected, Connecting, Loading, Loaded, Locked, Failed(reason)), `honesty` (P2, always set when `screen` is Loaded or Loading), `statement` (P9 token sentence or P11 internal sentence), `tokenExplanation` and `permissionsNote` (P9, token user only; null otherwise), `user`, `tags`, `resolvedLabel` ("Resolved by RabbitMQ from the token", token user only), `vhosts` (same `VhostRowView` model and the same order rule as Who am I), `vhostsStatus`, `plugin` (`PluginLine`: sealed Loaded, NotLoaded, CannotTell(reason); drawn in every state, see UX), banners as in `AccessState`, `stale`.
5. Texts in a `SignInTexts` object in `core/access` (the strings drawn in `Access.dc.html`, P2, P9, P10, P11; exact-string tests only for the short stable ones, see Acceptance).
6. Security: the held secret reaches the guard only through the connection holder (no new place keeps it). Every value shown (user, tags, vhost names, plugin names) goes through `SecretGuard.redact(value, heldSecret)`; a hidden value reads "hidden". The app makes no request to any host except the profile's own broker (a fake HTTP seam counts the hosts requested).
7. Wire the feature `23` into acceptance: a new runner `RunAccessSignInAcceptanceTest` (same glue package `dev.caerbannog.acceptance.accessview`, `@SelectClasspathResource("23_access_sign_in_method.feature")`, tags `@m10-05 and @fake-broker and not @broker`). `RunAccessViewAcceptanceTest` stays on feature `22`.

In, part 2 (ui):
8. Third tab "Sign-in" in `AccessScreen.kt`: `AccessTab.SignIn`, tag `accessTabSignIn`, the refresh control and the age text follow the tab like Permissions does (`refreshNow`, `canRefresh`). The fourth tab "Clients" is `M10-06`; leave room, do not draw it.
9. `SignInTab.kt` in `ui/access`, thin: draws `SignInState`, no decisions. Frames of `docs/ux/Access.dc.html`: `sign-token`, `sign-token-nonodes`, `sign-internal-loaded`, `sign-internal-noplugin`, `sign-internal-nonodes`, `sign-loading`, `sign-error`, `sign-stale`, `sign-plain`; `sign-expired` and `sign-refused` are drawn by `M10-10` (this tab only hosts the banner).
10. Opt-in screenshot test of these frames for a by-eye check (pattern of `MatchPreviewScreenshotTest`), including the narrow window (900 dp minimum, font scale 1.5).

Out: Keycloak or any identity provider call, token refresh, decoding any token, scopes or claims, a token-expiry timer, the chip and its texts (`M10-10`), Clients tab (`M10-06`), MCP tools (`M10-08`), the live gate (`M10-09`), any change to the broker.

## Acceptance
BDD, feature `tests/bdd/features/23_access_sign_in_method.feature`, tag `@m10-05`, all `@fake-broker`, none needs a live broker. Changes made to the feature by the architect in this brief: scenario 5 now says the user is a token user (it asserted that a token user is still told, with no Given for it); scenarios "The token never appears" and "The app makes no request to the identity provider" no longer assume "the broker reports that the OAuth 2 backend is in use" (impossible after S-C) and use the whoami step; one new scenario for a partial node answer; the two refusal and expiry scenarios are retagged `@m10-10` (they need the chip state and duplicate `13`); the gate scenario is reworded to what a real broker can show.

| # | Scenario (exact name) | Tags |
| --- | --- | --- |
| 1 | A token user is told that the connection signs in with a token | @smoke @fake-broker @m10-05 |
| 2 | The view says what it can and cannot show | @fake-broker @m10-05 |
| 3 | An internal user on a broker with the OAuth 2 plugin loaded is told what the view cannot tell | @fake-broker @m10-05 |
| 4 | An internal user on a broker without the OAuth 2 plugin does not claim the opposite | @fake-broker @m10-05 |
| 5 | The plugin list cannot be read for this user | @negative @fake-broker @m10-05 |
| 6 | A node list that is still starting is not read as a missing plugin (new) | @negative @fake-broker @m10-05 |
| 7 | For a token user, what RabbitMQ gives is shown and labelled | @fake-broker @m10-05 |
| 8 | The view says that the permissions of a token user cannot be listed | @fake-broker @m10-05 |
| 9 | The token never appears | @security @fake-broker @m10-05 |
| 10 | The app makes no request to the identity provider | @security @fake-broker @m10-05 |
| 11 | Scopes in the user's own token are not read or shown | @security @fake-broker @m10-05 |

Not in this task: "A token the broker refuses is reported without echoing it" and "A live connection closed because its token expired says so" (both now `@m10-10`; they duplicate `13_connection_lifecycle.feature` scenarios 1, 2 and 6 and need the chip), and "A real broker with the OAuth 2 backend recognises the token user and no token leaks" (`@gate-M10 @broker @m10-09`, built in `M10-09`).

Step definitions: reuse `whoami reports the connection user as not an internal user` (with and without the tag), `the broker answers 404 for the permissions of that user`, `the connection {string} is the held connection`, and the fake gateway in `AccessHarness`. New steps (small, no logic): `the node list shows the OAuth 2 plugin as loaded`, `the node list does not show the OAuth 2 plugin`, `the connection user may not read the node list`, `the node list answers without the list of enabled plugins`, `the broker lists for this user the virtual hosts {string} only`, `whoami reports the token user {string} with the tag {string}`, `the held password is a JWT`, `the held password is a JWT with the scopes {string}`, `I open the Sign-in tab of the Access view`, and the `I see ...` and `I do not see ...` steps over `SignInState`. "The only requests made went to the profile's own broker": the fake seam records the host of every request; assert the set equals the one profile host.

Unit tests (core, `jvmTest`):
- `SignInPresenterTest`: the table of the three inputs (whoami internal or token, plugin Loaded, NotLoaded, CannotTell(NoTag), CannotTell(NotReadable), CannotTell(Starting)) -> state. Includes: internal user never gets the token statement; internal user with NotLoaded never gets "only its own users" (assert the state text does not contain "only"); the token statement does not depend on the plugin result.
- `SignInViewModelTest` (virtual time): reads whoami then vhosts then plugins only with the tag; no `/api/nodes` request for a `management` or untagged user; 401 on nodes gives CannotTell and no refusal banner; D2 stale; D3 no refresh while not shown; 3.x sends nothing; locked (no management tag) shows the lock text and no plugin line.
- `SignInTextsTest`: exact strings only for the stable ones: "This connection signs in with a token from an identity provider.", "This connection signs in as a user stored on the broker.", "Resolved by RabbitMQ from the token", "The OAuth 2 plugin is loaded on this broker.", "It could not be told whether the OAuth 2 plugin is loaded." The long P2 and P9 explanation sentences are meaning-only: test that they are non-blank and contain the words "RabbitMQ resolved" and "identity provider" (P2), "not stored on the broker" and "cannot list" (P9).
- Property test (`SecretGuardSignInPropertyTest` or in `SignInPresenterTest`): for generated JWT-shaped held secrets and for whoami names, tags, vhost names and plugin names that embed a window of 7 or more characters of the secret, no text field of any `SignInState` (every string reachable through reflection-free `toDisplayText()`) contains a window of 7 or more characters of the secret.
- Gateway (`data-rabbit`, `ManagementAccessGatewayNodesTest` on the S-C fixtures `s-c-*`): administrator and monitoring answers parse to Loaded or NotLoaded; the 6-key early answer parses to `Unexpected`; 401 maps to `NotAuthorised`; no other field of the answer is kept; the request is a GET on `/api/nodes` with the profile's scheme and port (extend `AccessAllowListTest`).
- A source guard test that no class under `core/access` imports a Base64 or JWT decoder (AQ3: no token decoding): a simple grep test in `AccessNoTokenDecodingTest` over the `core` and `data-rabbit` access sources for `Base64` and `decodeJwt`. Keep it small.

Compose UI tests (`ui` `jvmTest`, `SignInTabUiTest`, with the test tags below):
- Token user frame: statement, explanation, label, user, tags, vhosts, permissions note present; plugin line present for a monitoring token user.
- Internal user with plugin loaded: plugin line and "This view cannot tell whether the broker uses it."; `signInStatement` is the P11 text; no token sentence in the tree (assert none of the token texts exist).
- Plugin not loaded: the not-loaded line and "This view does not say which sign-in methods the broker uses."; assert no node text contains "only its own users".
- Node list not readable and still starting: "It could not be told whether the OAuth 2 plugin is loaded." with the reason line.
- Loading, error (Retry), stale (content dimmed, tags kept), Not encrypted banner, narrow width 900 dp at font scale 1.5 with no per-letter word break (same checks as `M10-04h`).
- Copy: what is copied from the tab equals what is shown (via `rememberCopyToClipboard()` as on the other tabs), and contains no secret.

Test tags (stable, new; existing tags unchanged): `accessTabSignIn`, `signInScreen`, `signInHonesty`, `signInStatement`, `signInTokenExplanation`, `signInUser`, `signInTags`, `signInTag:<tag>`, `signInResolvedLabel`, `signInVhostsTable`, `signInVhostsEmpty`, `signInPermissionsNote`, `signInPluginLine`, `signInPluginDetail`, `signInLoading`, `signInMessage`, `signInContent` (dimmed while stale), `signInRetry`, `signInReadError`.

By eye (opt-in screenshot test, owner or developer, recorded in the Status): the nine frames listed in item 9, narrow width at font scale 1.5.

## Design notes
- `core/access`: `SignInState`, `SignInTexts`, `SignInPresenter`, `SignInViewModel`, `OAuthPlugin`; extend `AccessGateway` with `plugins()` and `UnavailableAccessGateway` answering `NotOffered`; the fake gateway in `core-testing` gets a `plugins` script. Reuse `AccessBanners`, `askAccess`, `SecretGuard`. No `java.*` in `core`.
- `data-rabbit`: `ManagementAccessGateway.plugins()`, `AccessRequests.nodes()`. GET only; the profile's TLS switch decides the scheme and port (D9a); nothing is sent before the profile is chosen. The error mapping is by the broker's `reason` through `SecretGuard.brokerErrorText`, never a body.
- Do not extend `AccessViewModel` (311 lines): the Sign-in tab has its own shown flag and refresh, as the Permissions tab has. Duplicated reads of whoami and vhosts across tabs are accepted for v1 (each tab reads only while shown, D3); if the duplication hurts, a shared `WhoAmISnapshot` is a follow-up, not a reason to couple the view models now.
- `desktopApp`: wire the new view model in the composition root the way `PermissionsViewModel` is wired. No logic.
- The fake is used for every scenario of this task; the real broker is used only by the gate `M10-09`.

## UX
`docs/ux/Access.dc.html` frames `sign-*` (round 4, `M10-01b`). States to build: token user (plugin line Loaded), token user (node list not readable), internal user (plugin loaded, not loaded, not readable), loading, error, stale, Not encrypted. The honesty banner (P2) is at the top in every state and not collapsible. Wording is approved by the owner (2026-11-25); P12 and P13 belong to `M10-10`. The plugin line is drawn in every state (it is the "could not be told" line when the node list is unreadable), so the earlier "plugin line only for administrator or monitoring" remark in the mockup note means only that the request is made only for them.

## MCP
`caerbannog_get_access_summary` (`M10-08`) carries `{signIn: {method, note}}` where `method` is `token` or `internal` (from `is_internal_user`) and `plugin` is `loaded`, `notLoaded` or `unknown`, with the same honesty note. This task builds no tool; `M10-08` consumes `SignInPresenter` so that the text and the rules are the same. No scopes, claims or token text in MCP in any case; no tool changes anything.

## Open points
- None for the owner. Decided by the architect ("use recommended"): outcome A is dropped; the plugin is "Loaded" only when every node lists it; a node answer without `enabled_plugins` is "could not be told"; a 401 on `/api/nodes` is not a sign-in refusal; refusal and expiry scenarios move to `M10-10`; two parts, one branch.
- Not measured and stays so: `/api/nodes` on a cluster with mixed plugin sets; on 4.0.9 and 3.x (3.x is never asked, AQ6). The gate `M10-09` may add a 4.0.9 check of the node fields; until then the parser is strict (missing key means "could not be told").
- `M10-10` must reuse the banner components of part 2 (`refusalBanner`, `connectionBanner`); agree on that when `M10-10` is briefed in detail.

## Status
- Briefed 2026-12-01 (architect, branch `M10-05-sign-in-method`): brief rewritten to the current code and the spike outcome B; feature `23` adjusted (scenario 5 given, scenarios 9 and 10 without the impossible "backend in use", new scenario for a partial node answer, refusal and expiry scenarios retagged `@m10-10`, gate scenario reworded); spec decision added. Nothing built.
- Part 1 step 2 done 2026-12-01 (test developer, branch `M10-05-sign-in-method`): tests first, red for the right reason. Added: `SignInPresenterTest` (12), `SignInViewModelTest` (24), `SignInTextsTest` (5), `SignInStateDisplayTextTest` (1, guards that `toDisplayText()` holds every text), `SecretGuardSignInPropertyTest` (3, secret windows of 7), `AccessNoTokenDecodingTest` (2, green by design), all in core `jvmTest`; `ManagementAccessGatewayNodesTest` (15, on `s-c-nodes-A`, `s-c-nodes-D-as-t-admin` and hand-edited bodies) and an extra test in `AccessAllowListTest` in data-rabbit; `RunAccessSignInAcceptanceTest` and the Sign-in section of `AccessViewSteps` (11 scenarios). Compile-only stubs: `AccessGateway.plugins()`, `OAuthPlugin`, `SignInState`, `SignInTexts` (final words), `SignInPresenter` (throws), `SignInViewModel` (reads nothing), `ManagementAccessGateway.plugins()` (Unreachable). Red: 36 of 36 behaviour tests in core, 15 of 15 in data-rabbit, 11 of 11 scenarios. Nothing built.

## Definition of done
Tests written first and failing for the right reason, then passing: the eleven `@m10-05` scenarios, the unit tests and the Compose UI tests above; no unrelated changes; `AccessAllowListTest` extended; README, spec and scenarios match the outcome; the by-eye frames recorded in the Status.
