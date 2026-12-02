# M10-08: Read-only MCP tools for the Access view

Milestone: M10    Depends on: M10-02 (summary), M10-03 (permissions), M10-04 (matcher), M10-05 (sign-in), M10-06 and M10-07 (clients), all merged on main (c4ae1f98)    Size: M, two parts on one branch    Branch: `M10-08-access-mcp-tools` (not created yet)

## Goal
`:mcp-server` offers `caerbannog_get_access_summary`, `caerbannog_check_access` and `caerbannog_list_clients`, read only, through the same `AccessGateway`, `AccessMatcher` and `SecretGuard` as the screen, and no tool that changes access, closes a connection, reads a queue message or touches a Shovel.

## Why
Spec "Access view (M10)", "MCP evaluation" (architect 2026-11-25; owner confirmed AQ9 the same day), "Model Context Protocol (MCP) server & architectural rule". Safety: no secret leakage, no changes, no output that grows with the broker.

## What is merged and used here (checked in the code, 2026-12-02)
- `HeldConnection.access: AccessGateway` (core `connections/ConnectionGateway.kt`; `RabbitMqConnectionGateway` builds a `ManagementAccessGateway` with the profile's TLS setting and the held password; a 3.x connection gets `UnavailableAccessGateway`, every call `AccessResult.NotOffered`, nothing sent). `Main.getHeldConnection(profile)` already holds one connection per profile for the other tools.
- `AccessGateway` (core `access/AccessModel.kt`): `whoAmI()`, `virtualHosts()`, `users()`, `permissionsOf(user)`, `plugins()`, `connections(page)` (500 per page, `ClientsLimits.PAGE_SIZE`; `ConnectionPage.hidden`), `consumers()` (one call, at most `ClientsLimits.MAX_CONSUMERS` = 500, `ConsumerList.cut`), `queuePublishers(vhost, queue)` (`QueuePublishers.Told | PublishersUnknown`), `streamClients(vhost, stream)` (`StreamClientsRead.Rows | PluginMissing`; `AccessResult.NotFound` = stream gone). Results: `AccessResult { Loaded, NoManagementTag, NotAuthorised, Unreachable, Unexpected, NotFound, NotOffered }`. Every text leaves the gateway already guarded with the held password; the server never sees the password.
- `AccessMatcher.check(source: PermissionsSource, question: AccessQuestion): AccessAnswer` (`AccessAnswer { WouldMatch(hits), NoMatch(deciding, noRowForVhost), UnreadablePattern(kind), PermissionsNotReadable(reason) }`, `Hit(kind, pattern: DisplayPattern, exchange, checked)`, `DisplayPattern.noPermission`, `PermissionsUnavailable { Locked, TokenUser, NotLoaded }`), `AccessQuestion(action, vhost, name, routingKey)`, `AccessLimits.MAX_NAME` 255 and `MAX_PATTERN` 256.
- Presenter mappings with the settling rule: `ClientsPresenter` maps rows to `StreamPublisherView`, `StreamConsumerView` (`settling`, `userMissing`, text `StreamClientsTexts.UPDATING`) and `MqttClientView` (label = `clientId` or socket name). `isSettling()` is `internal` in core `streams/StreamClientsViewModel.kt`, so the server cannot call it: the tool shaping stays in core (see Design notes).
- Fixed texts to reuse, never rewrite: `SignInTexts` (honesty sentence, token statement, `PERMISSIONS_NOTE`), `PermissionsTexts.tokenDetail`, `StreamClientsTexts` (`PLUGIN_MISSING`, `STREAM_GONE`, `OWN_CONNECTIONS_NOTICE`, `UPDATING`), `ConnectionNotes.NOT_ENCRYPTED`, `SecretGuard.HIDDEN`, `GENERIC_ERROR`, `REASON_NO_MANAGEMENT_TAG`, `REASON_REFUSED`, `brokerErrorText`.
- The tag rules live in the view models: `ClientsViewModel.SEEING_TAGS` (administrator, monitoring, management; none of them is Locked), the own-connections-only notice for a management-only user, `PermissionsViewModel` (administrator tag needed; token user has no rows). The tools must follow the same decisions, from a shared pure function, not a second copy of the rules.
- `mcp-server` today: `McpServer` takes providers (`shovelStatusProvider`, `mqttCatalogProvider`, ...) and delegates a tool family to a class (`McpMigrationTools`: `tools: List<McpTool>`, `LIST_SHOVELS` name constants, fixed texts, size-capped output). `Main.kt` is the composition root. Follow that style.

## Findings of the architect (the brief is tightened by these)
1. **Where the logic lives.** Shaping and decisions go to `core/access` as pure, unit-tested code (new `AccessToolReads`, below), with the JSON encoding only in `mcp-server` (`McpAccessTools`). Reason: `isSettling()` is core-internal, the tag and token rules sit in view models, and CLAUDE.md says formatting and decisions go to `core`. `McpAccessTools` adds no redaction code and no tag rule.
2. **Wiring.** `McpServer` gets one new constructor parameter `accessGatewayProvider: ((ConnectionProfile) -> AccessGateway)? = null` (same style as `shovelStatusProvider`); `Main.kt` passes `{ getHeldConnection(it).access }`. Without it the three tools answer "not available on this MCP server". The profile's `tls` setting reaches the broker through the held connection, so no tool builds a URL. `encrypted = profile.tls`; a plain profile adds `ConnectionNotes.NOT_ENCRYPTED`.
3. **Opening a connection can fail with text from the broker.** `Main.getHeldConnection` throws `error("Failed to connect ...: ${reason}")`. The tools catch it (rethrow `CancellationException`) and return a fixed text without the reason; a failure on a call returns `SecretGuard.brokerErrorText(...)`-style fixed text, never an exception message or a response body (scenario "A broker error text is not passed on").
4. **The three tools never write.** The gateway has only GET calls; each tool test asserts the request log of the fake or the HTTP stub has GETs only, and for `check_access` that a second user's permissions are read at most with `permissionsOf` (two GETs), nothing else.
5. **The tool list scenario of `14` was incomplete.** It lacked the Shovel and connection-close denials; two lines are added to `14_mcp_server.feature` (same step texts as in `25`, one implementation in `McpSteps`: a name check that fails on any tool whose name contains `shovel` other than `caerbannog_list_shovels`, `close`, `delete`, `purge`, `ack`, `consume`, `get_message`, `create_user`, `set_permission`, `set_tag`, `add_`, `remove_`, and the old `read_queue`).
6. **`@needs-spike` on the queue/stream scenario was stale**: S-G and S-Q are measured. The scenario is split: queue (feature `25`, existing) and stream (new).
7. **`caerbannog_list_mqtt_clients` (M6) stays unguarded** until `M10-07c` has the owner's word. `caerbannog_list_clients` returns MQTT clients from the guarded connection records, never from `MqttCatalog`.

## Tool contracts

All three: input is a JSON object; `profile` (string, required) must be a saved profile name, otherwise `isError` with "Profile 'x' not found" (the name is the agent's own input, echoed with the length bound of 200 characters). Output is one JSON text; `isError: true` only for bad input or an unreachable broker. A readable-or-not state is a normal result with `readable: false`, not an error. Every output carries `profile`, `encrypted` (bool) and, when false, `encryptionNote: "Not encrypted"` (`ConnectionNotes.NOT_ENCRYPTED`). Every output carries `hiddenValues` (int, sum of `hidden` of every read; 0 when none) and, when it is above 0, `hiddenNote` with the screen's text (`ClientsTexts.hidden(n)`). A value hidden by the guard reads `hidden` (`SecretGuard.HIDDEN`). Unknown input fields are ignored (as in the other tools). The total JSON text of any output is capped at `AccessToolLimits.MAX_OUTPUT_CHARS` = 100,000 characters: rows are dropped from the end of the list until it fits, and `omittedRows` grows by exactly the dropped rows (test with a hostile 500-row input).

Shared states (same words in all three):
| State | How it is returned |
| --- | --- |
| 3.x connection, `AccessResult.NotOffered` | `{available: false, reason: "The Access view is not offered on a RabbitMQ 3.x connection (migration source only)."}`; nothing sent (AQ6). The text is a constant in core. |
| No management tag (`NoManagementTag`, or tags without administrator, monitoring or management) | `{readable: false, reason: SecretGuard.REASON_NO_MANAGEMENT_TAG}` |
| Refused (`NotAuthorised` on a call the tag allows, a sign-in refusal, an expired token) | `{readable: false, reason: SecretGuard.REASON_REFUSED}`; the tool never tries another credential. |
| Broker unreachable or answer unreadable (`Unreachable`, `Unexpected`) | `isError: true`, fixed text "The broker could not be read." (no reason, no body). |

### 1. `caerbannog_get_access_summary`
Input: `profile` (required); `includePermissions` (boolean, default false); `user` (string, only used with `includePermissions`; default the connection user). Calls: `whoAmI()`, `virtualHosts()`, `plugins()` only when the tags allow it (administrator or monitoring; otherwise `oauth2PluginLoaded: "unknown"`, same table as `SignInViewModel`), and with `includePermissions` `permissionsOf(user)` only when the tags allow it.
Output:
```json
{ "profile": "prod-eu", "encrypted": true,
  "user": {"name": "svc-orders", "tags": ["monitoring"], "tokenUser": false},
  "virtualHosts": ["/", "/orders"], "omittedVirtualHosts": 0,
  "signIn": {"tokenUser": false, "oauth2PluginLoaded": "unknown", "note": "..."},
  "note": "This shows what RabbitMQ resolved for the user, not the identity provider's setup.",
  "permissions": {"readable": false, "reason": "Only an administrator can read permissions."},
  "hiddenValues": 0 }
```
- `signIn.oauth2PluginLoaded` is `true`, `false` or `"unknown"` (never "oauth2 backend in use"); `note` is `SignInTexts` PLUGIN_* text; for a token user the statement is `SignInTexts.TOKEN_STATEMENT`. `tokenUser` is `!whoami.isInternalUser`. No token, claim or scope is ever decoded or returned (existing `AccessNoTokenDecodingTest` rule).
- `note` is the `SignInTexts.HONESTY_SHOWS` sentence (the scenario asserts meaning).
- Permissions (only with `includePermissions: true`; absent otherwise): `{readable: true, source: "broker", user, rows: [{vhost, configure, write, read}], topicRows: [{vhost, exchange, write, read}], omittedRows}` where each pattern is `{text, noPermission}` (the empty pattern is `noPermission: true`, shown by the flag, never by the words). Not readable: connection user lacks the administrator tag: reason "Only an administrator can read permissions." and NO permission call; token user (`!isInternalUser`): reason "Token user: permissions come from the token." and no call (a `404` for an unknown user is `{readable: false, reason: "The broker has no such user."}`).
- Size: `virtualHosts` at most 200 (`omittedVirtualHosts`), `rows` and `topicRows` together at most 200 (`omittedRows`).
- `user` other than the connection user needs the administrator tag, else not readable as above.

### 2. `caerbannog_check_access`
Input: `profile` (required); `action` (required, `publish` | `read` | `configure`; anything else, including a missing value, is `isError` with "Unknown action 'x'. Allowed: publish, read, configure." BEFORE any broker call); `vhost` (default the profile's virtual host); `name` (string, exchange for `publish`, queue for `read`, exchange or queue for `configure`; empty allowed only for `publish`, meaning the default exchange); `routingKey` (optional, default empty); `user` (optional, default the connection user). `name`, `routingKey`, `vhost`, `user` longer than `AccessLimits.MAX_NAME` are rejected as input errors before any call. Mapping: `publish` = `PublishToExchange`, `read` = `ReadFromQueue`, `configure` = `Configure` (the other `AccessAction`s stay matcher-only, as for the screen).
Calls: the same permission read as the summary (the administrator-only rule, the token-user rule), then `AccessMatcher.check`. Nothing else is sent; no message is published or read.
Output: `{result: "would_match" | "no_match" | "unreadable_pattern" | "permissions_not_readable", prediction: true, note: <the AQ5 note: "Prediction from the patterns above; the broker decides. Check sends nothing to the broker.">, user, vhost, action, hits: [{kind, pattern: {text, noPermission}, exchange?, checked}], deciding?: <Hit, with no_match>, noRowForVhost?: true, unreadableKind?, reason?: <for permissions_not_readable: "locked" | "token_user" | "not_loaded" with the fixed sentence>, hiddenValues}`. `checked`, `name` and `routingKey` echo the agent's own input, passed once through `SecretGuard.redact(value)` (shape scan, no held password in the server). Read the `DisplayPattern.noPermission` flag (M10-04e note), never compare text with "no permission".

### 3. `caerbannog_list_clients`
Input: `profile` (required); `user` (optional, case-insensitive substring like the tab's filter); `queue` or `stream` (optional, not both: both given is `isError` "Give either 'queue' or 'stream', not both."); `vhost` (default the profile's virtual host; used with `queue` or `stream`); `limit` (integer, default `AccessToolLimits.DEFAULT_LIMIT` = 100 (owner, 2026-12-02), maximum 500, below 1 or above the maximum is clamped, not an error; the response says `limit` used).
Without `queue` and `stream` (by user): reads all connection pages (`connections(page)` from 1 up to `ClientsLimits.MAX_PAGES`, stop on an empty page, the same rule as `ClientsViewModel`; 2,300 connections are 5 reads) and `consumers()`. Output:
```json
{ "profile": "prod-eu", "encrypted": true, "limit": 100,
  "visibility": "own connections only" | "all connections", "visibilityNote": "<OWN_CONNECTIONS_NOTICE, only when own>",
  "totalConnections": 2300, "readConnections": 2300, "readCut": false,
  "groups": [{"user": "svc-orders", "connections": 120, "channels": 340, "protocols": {"AMQP 0-9-1": 118, "MQTT 5-0": 2}}], "omittedGroups": 0,
  "rows": [{"user": "svc-orders", "name": "...", "vhost": "/", "peer": "10.0.0.5:51234", "protocol": "AMQP 0-9-1", "tls": true, "state": "running", "channels": 3, "connectedAt": "2026-12-02T08:00:00Z", "product": "...", "version": "...", "platform": "...", "connectionName": "...", "clientId": "sensor-7"}],
  "omittedRows": 2200, "sharedNameWarning": "<for a shared name such as unknown>", "hiddenValues": 0 }
```
- Groups: one per user, sorted by connection count descending then name, at most `limit` groups (`omittedGroups`); counts are over the connections read (exact when `readCut` is false; when `readCut` is true the response says "counts cover the first N connections" in `readNote`). Rows: connections sorted by user then name, filtered by `user` when given, at most `limit` (`omittedRows` = matching rows not returned). Row fields are the allow-listed `ClientConnection` fields only (no `client_properties` map, never a raw record); `clientId` only on an MQTT connection (S-Q: the only client property of an MQTT connection); `connectionName` and every text have passed the guard in the gateway. `omittedRows` is an integer, `0` when none.
- `sharedNameWarning`: the existing shared-user-name notice of the tab (`ClientsTexts`), only when a listed user name is one such name.
- MQTT clients are the rows whose `protocol` starts with `MQTT` (case-insensitive); they appear in `groups` and `rows` like every connection and again in `mqtt: [{user, label, peer, protocol, tls}]` only when the `user` filter or no other mode is given (the same `MqttClientView` list as the tab, bounded by `limit`, `omittedMqtt`). No subscriptions, no bindings.
- Queue mode (`queue` given): `consumers` of that queue and vhost from `consumers()`: `[{consumerTag, channel, connection, user, active, prefetch}]` (bounded by `limit`, `omittedConsumers`; `consumersCut: true` when the broker list was cut at 500 so the list may be incomplete) and `publishers`: from `queuePublishers(vhost, queue)`: `Told` gives `publishers: [{exchange, user}]` (no `routesTo`), `publishersAvailable: true`; `PublishersUnknown` gives `publishers: []`, `publishersAvailable: false`, `publishersNote: "Publishers could not be told: the broker needs management.rates_mode = detailed."` (the screen's wording, `ClientsTexts`). A queue that does not exist (`NotFound`) is `{found: false}`.
- Stream mode (`stream` given): `StreamClientsRead.Rows` gives `publishers: [{reference, connection, user, published}]` and `consumers: [{name, connection, user, offset}]`, built from the same presenter mapping as the tab: a settling row has `settling: true` and the value `"updating"` (`StreamClientsTexts.UPDATING`, never 0, never an empty string), a settled row without user has `user: null` and `userMissing: true`; `PluginMissing` gives `{streamClientsAvailable: false, reason: StreamClientsTexts.PLUGIN_MISSING}` (a normal result, not an error); `NotFound` gives `{found: false, note: StreamClientsTexts.STREAM_GONE}`. A management-only user's stream rows are its own only (S-Q), so `visibility` and `visibilityNote` apply here too. Super streams: the partition name is a stream like any other; never merged.
- Rule for `connection` in queue and stream rows: it is the guarded connection name, or `"unknown"` for a settling row.

## Scope
In: the three tools with the contracts above; `AccessToolReads` and `AccessToolLimits` in core; `McpAccessTools` and the `McpServer`/`Main` wiring; scenarios and tests; the two denial lines in `14`.
Out: any tool for part 3 beyond the sign-in method in the summary; any write tool; a tool listing raw connections or raw records; channels as their own list; changing `caerbannog_list_mqtt_clients` (M10-07c); the MCP initialize version (owner's decision, not part of this task); a refactor of `ClientsViewModel` (the connection page loop is copied into one small core function `readConnections`, pinned by a test to the same constants; merging the two loops is optional follow-up `M10-08b`).

## Parts (one branch, merge once, in this order)
| Part | Content | Scenarios (feature `25`, tag `@m10-08`) |
| --- | --- | --- |
| A | `AccessToolLimits`, shared states, `AccessToolReads.summary` and `.check`, `McpAccessTools` skeleton with the two tools, `McpServer`/`Main` wiring, the `14` and `25` tool-list denial steps | tool list (@smoke); summary names user, tags, virtual hosts, sign-in; permissions only when readable; administrator permissions with source; check as prediction; check rejects unknown action; no-secret outline for the summary and check rows; plain profile not encrypted; broker error text not passed on; summary for a token user; summary on a locked user; check with permissions not readable; 3.x not offered |
| B | `AccessToolReads.clients` (by user, queue, stream, MQTT) and `readConnections`, the third tool | client list grouped and bounded; consumers and publishers of one queue; stream publishers and consumers; stream plugin missing; settling stream row; list limit clamped; queue and stream together rejected; MQTT clients listed with the client id; no-secret outline row for the list |

Part A is a working slice (the two tools an agent needs for "why can svc-orders not publish"). Part B adds the heavy tool.

## Acceptance
- BDD (`25_access_mcp.feature`, all `@m10-08`; see the Parts table). The existing scenarios of `25` stay; 12 scenarios were added by the architect on 2026-12-02 (listed in the Status block). The tool list scenario in `14_mcp_server.feature` is extended; all other `14` scenarios still pass.
- Unit (core): `AccessToolReadsSummaryTest`, `AccessToolReadsCheckTest`, `AccessToolReadsClientsTest` over `FakeAccessGateway` (incl. `HostileValues`): states table, bounds, hidden counts, `noPermission` flag, settling, a 2,300-connection input reads exactly 5 pages and returns at most `limit` rows.
- Unit (mcp-server): schema test for each tool (required fields, enums, types), output bound test (`MAX_OUTPUT_CHARS`), a request-log test (GET only, no `/get`, no `shovels`, no `DELETE`, `PUT`, `POST`), hostile-value test for every tool (a JWT `connection_name`, a URI with credentials, the held password, `hunter2`: none appears in the text of the output).
- No test may contain a real token, password or URI; use `HostileValues`.

## Design notes
- Core: `core/access/AccessToolReads.kt` (`class AccessToolReads(access: AccessGateway, matcher: AccessMatcher = AccessMatcher())`; `suspend fun summary(...)`, `check(...)`, `clients(...)` each returning a sealed typed result, e.g. `SummaryResult { Available(...), NotOffered, NoManagementTag, Refused, Unreadable }`), `AccessToolLimits` (`DEFAULT_LIMIT`, `MAX_LIMIT` = 500, `MAX_OUTPUT_CHARS` = 100,000, `MAX_SUMMARY_ROWS` = 200, `MAX_PROFILE_ECHO` = 200). Tag and token decisions come from one pure function reused by the tools (extract it from the view models if it is private there, view models call it too; if that touches too much, copy it with a test that pins both to the same table and file a follow-up).
- Server: `mcp-server/.../McpAccessTools.kt` (internal class like `McpMigrationTools`): `tools`, three name constants, input parsing with fixed error texts, JSON encoding of the sealed results, the output cap. `McpServer.executeTool` gets three `when` branches; `toolsList` gets `accessTools.tools`.
- Fakes: `FakeAccessGateway` (already has whoami, permissions, connections, consumers, queue publishers, stream rows, plugin missing, settling, hostile values, `streamEndpointsFilterByUser` default true) serves core tests; mcp-server tests use it via `core-testing` through the provider (the module already depends on `core-testing` for tests). For the "request used the plain port" scenario use the data-rabbit HTTP stub of `ManagementAccessGateway*Test` through the real gateway, or assert the profile's `tls` reached the held connection factory; the scenario's step decides, no live broker.
- No new dependency. No `java.*` in core.
- The 2,300-connection scenario is a fake with 5 pages; assert the request log shows pages 1 to 5 only, each `page_size=500`.

## UX
None (headless).

## MCP
This task. Tool names, inputs and outputs: above; spec "Access view (M10)", "MCP evaluation" updated to match. Safety rules re-checked against CLAUDE.md: no tool creates or removes a Shovel (none touches `ShovelGateway`), no queue message read (`ManagementQueueMessageInspector` untouched), secrets never in output (guard in the gateway, shape scan on echoed input, fixed error texts), password never in the server's reach, GET only, profile's TLS setting as saved with no fallback.

## Open points
- Q-08-1 DECIDED (owner, 2026-12-02): the default `limit` of `caerbannog_list_clients` is 100, maximum 500 (clamped). `AccessToolLimits.DEFAULT_LIMIT = 100` stays one constant and tests use the constant. The 200 of the 2026-11-25 brief was a placeholder.
- Resolved by M10-00 and the owner: the sign-in is `{tokenUser, oauth2PluginLoaded: true|false|"unknown", note}`, never "oauth2 backend in use"; token user permissions `{readable: false, ...}`; queue publishers `{exchange, user}` with `publishersAvailable: false` without detailed rates; `sharedNameWarning`; `user_provided_name` and every free-text field go through the guard (gateway).
- Unverified, stay open (not blocking): stream endpoints and `client_id` were measured on 4.4.1 only (S-Q); a different version is not claimed.
- Note (M10-04e review, 2026-11-27): `DisplayPattern` has a `noPermission` flag for the empty pattern. The `caerbannog_check_access` output must read the flag, never compare `text` with the words "no permission", because a real pattern may be spelled that way.

## Definition of done
Tests first and passing (core, mcp-server, acceptance `@m10-08`); `docs/spec.md` MCP section and the README line match the final names and limits; no unrelated change; broker tests not needed (nothing here depends on live broker behaviour that is not already measured; `M10-09` is the gate).

## Status
- Briefed (architect, 2026-12-02, main c4ae1f98): checked against the merged code (`HeldConnection.access`, `AccessGateway` with `connections(page)`, `consumers()`, `queuePublishers`, `streamClients`, `AccessMatcher`, `SecretGuard`, presenter mappings, `McpMigrationTools` pattern) and tightened: exact inputs and outputs, limits and caps, states table, wiring (`accessGatewayProvider`), core `AccessToolReads` so no rule is copied into the server, split into parts A (summary and check) and B (clients) on one branch `M10-08-access-mcp-tools`. Spec MCP table and feature `25` and `14` updated (uncommitted in the main checkout, to be carried onto the branch by the test developer). Q-08-1 decided by the owner on 2026-12-02: default limit 100, maximum 500; no open product question remains. Nothing built. Next: step 2, test developer (tests first, red for the right reason).
