# M10-09: Gate: the Access view on a real broker (`RealBrokerM10GateTest`)

Milestone: M10    Depends on: M10-02 to M10-08, M10-07c (all merged on main a204fffb); not on M10-10    Size: M    Status: STEP 5 done (architect, 2026-12-03): ACCEPTED with follow-ups, pending the test developer's full verify; no owner decision open

## Goal
`RealBrokerM10GateTest` (`@gate-M10`, tag `broker`, in `brokerTest`) proves on a real RabbitMQ 4.4.1 broker that the product gateways read who am I, sign-in method, clients, the MQTT catalog and the summary and check answers correctly, that no value read holds a token, a password or a credential URI, that the answers agree with the broker, that every request sent is a GET, and that no queue message was read.

## Why
Every milestone from M2 has a live gate (spec "Milestones"). The risks of M10 (a leaked secret, a wrong answer) are the kind only a real broker answers. Several earlier tasks left live checks for this gate (listed below).

## Update 2026-12-03 (what changed since the first version of this brief)
1. **Scenario 22 is not part of this class.** "The preview agrees with a real broker for a table of cases" is already implemented and green as `RealBrokerAccessMatchTest` (M10-04, M10-04d, M10-04e: 266 rows, 262 asked of the matcher, plus `RealBrokerAccessMatchOldestImageTest` on 4.0.9). Running the table again here would only add minutes. The gate class asks a small fixed sample through the new core reads instead (G5).
2. **No helper move.** The first version said to move the token helper to a shared file in its own commit. `AccessSpikeSupport.kt` and `AccessSpikeClients.kt` are already `internal` test helpers used by several classes (`RealBrokerAccessMatchTest`, the spike classes); keep and reuse them. No rename, no churn.
3. **Scenario names corrected.** The first version named them "23", "24", "22", which are file numbers. Exact names are in the table below.
4. **New scenarios** for what M10-06, M10-07, M10-07c and M10-08 left to the gate, in the new `tests/bdd/features/27_access_gate.feature` (feature-level tags `@broker @gate-M10 @m10-09`; they cannot live in `25` or `26` because those are `@fake-broker` features).
5. **M10-10 is out of the gate** (ruling below).
6. S-Q and S-Q2 are done, so the inputs of the stream and MQTT scenarios are measured facts, not guesses.

## Scope
In: one container class built as in the spikes (`accessBroker(...)` of `AccessSpikeSupport`: `auth_backends.1 = oauth2`, `auth_backends.2 = internal`, the static signing key, plugins `rabbitmq_stream`, `rabbitmq_stream_management`, `rabbitmq_mqtt`, `rabbitmq_auth_backend_oauth2`; image `BrokerImages.CURRENT_4X`; `management.rates_mode = detailed` through `extraConf` for the publisher rows). One container per class. The product code under test, never the spikes' raw calls:

- `ManagementAccessGateway` (whoami, vhosts, nodes/plugins, users, permissions, connections, consumers, queue publishers, stream clients) with the profile password or token as `heldSecret`;
- `ManagementMqttCatalog` (client rows, subscription topics, guard of M10-07c);
- the core `AccessToolReads` (`summary`, `check`, `clients`) over that gateway, its result JSON-encoded the way `McpAccessTools` encodes it, or scanned as text (the stdio server is not a dependency of `data-rabbit` tests and is not part of the gate).

Personas: internal administrator, internal `monitoring`, internal `management`-only, token administrator (`is_internal_user = false`). Clients: an AMQP consumer and publisher, a stream publisher and consumer, an MQTT 5 client, of different users; one connection with a JWT-shaped `connection_name`; one with a client property that is a URI with credentials; an MQTT client with a JWT-shaped client id subscribed to a JWT-shaped topic. Scans: every string any read returned is searched for the token, the passwords, the URI and its password (`AccessSecrets.register` / `scan` of the spike helper). One request log over the whole class. Queue depth: publish N messages to a quorum queue, run every read, the queue still has N and the app had no consumer.

Out: UI, MCP stdio transport, clusters, 3.x (never asked, AQ6), Keycloak (S-K), TLS variants (S-P measured identical answers on HTTPS; the gate uses the plain test listeners of the throwaway container, which a profile with "Use TLS" off allows, D9a), 4.0.9 and other 4.x images, the full case table (Update 1), `M10-10`.

## Acceptance
Exact gate scenarios (8; the class implements all, test names are the scenario names):

| # | Scenario (exact name) | File |
| --- | --- | --- |
| G1 | A real broker with the OAuth 2 backend recognises the token user and no token leaks | `tests/bdd/features/23_access_sign_in_method.feature` |
| G2 | A real broker's clients are listed by user and nothing leaks | `tests/bdd/features/24_access_clients.feature` |
| G3 | Hostile connection values on a real broker never reach a result | `tests/bdd/features/27_access_gate.feature` |
| G4 | A real queue's and a real stream's clients are listed, and a management user sees only its own | `27` |
| G5 | The summary and the check agree with a real broker for an administrator | `27` |
| G6 | A user with only the management tag gets no permission request | `27` |
| G7 | A JWT-shaped MQTT client id and topic are hidden on a real broker | `27` |
| G8 | Every request of the Access reads on a real broker is a GET | `27` |

All `@gate-M10 @broker`. Not in the class: "The preview agrees with a real broker for a table of cases" (feature `22`), owned by `RealBrokerAccessMatchTest`.

What each one pins (facts already measured, so red means a regression or a new fact):
- **G1**: `whoami.is_internal_user = false` for the token user; plugin line from `/api/nodes` (administrator token: loaded). M10-05 owes a `monitoring` capture of `/api/nodes`: record it through `AccessFacts` as fixture `s-c-nodes-monitoring-*` and add the parser case to `ManagementAccessGatewayNodesTest` in its own commit. The backend is never reported as detected (S-C: the broker offers no such read). User derivation `sub` then `client_id`; scope `%2F` notation for `/orders`; basic auth with the token as password works with any name; no response, state or `toString` holds the token.
- **G2**: AMQP consumer, AMQP publisher, stream publisher and MQTT client of different users, each row under the broker's `user`; the MQTT row's `clientId` is the `client_id` property (S-Q: the only client property of an MQTT connection); MQTT `auth_mechanism` is `none`; `columns` keeps client properties out; no password or token anywhere; queue depth unchanged (publish N, read all lists, queue still N).
- **G3** (hostile connections, M10-07c and M10-08): a `connection_name` shaped like a JWT and a client property holding `amqps://svc:hunter2@broker.internal`, read by the gateway and by `AccessToolReads.clients` encoded as JSON: no field holds the token, the URI, `hunter2` or the held password; the hidden count is above 0 and the rows still appear (hidden, not dropped).
- **G4**: a quorum-queue consumer and a stream publisher and consumer read through `queuePublishers`/`consumers`/`streamClients`; the first read after attach may show settling rows (S-Q), so poll with a bound until `connection_details` is not `{}`. For the `management`-only user the stream and queue endpoints list only its own rows and the result carries the own-connections-only note (S-Q: stream endpoints filter by user like the connection endpoints; another user's stream gives an empty list).
- **G5**: a throwaway user with write pattern `^ex\..*` on a throwaway vhost; the summary lists the rows the broker returns (`/api/users/{u}/permissions` and `/topic-permissions`); the check for a matching and a non-matching name agrees with the real operation on a fresh connection (permissions are checked per connection, as in `RealBrokerAccessMatchTest`). Take a handful of rows from `AccessMatchCases`, including one `UnreadablePattern` row; do not copy the table.
- **G6**: the `management`-only user: `summary` and `check` answer "permissions cannot be read" and the request log holds no `/api/users/...` request (the tag rule decides, not the broker's 401).
- **G7** (from M10-07c step 5): an MQTT 5 client with a JWT-shaped client id subscribed to a JWT-shaped topic, read through `ManagementMqttCatalog` with the profile password: client id and topic show as hidden, `hiddenValues` is 2, neither string appears in the result's `toString()`. S-Q2: the raw routing key keeps the JWT's dots (the parser's dot-to-slash translation is what destroys the shape), so the raw scan is the one under test.
- **G8**: one request-recording layer on the `ManagementHttp` client used for all of the above (a Ktor client plugin or engine wrapper recording method and path, as `AccessToolRequestLogTest` does against its stub): only GET; no path ends in `/get` or contains `/get/`, `shovel` or `/api/parameters`; every path is in the Access contract list of `AccessToolRequestLogTest.allowedPaths` plus the MQTT catalog paths. The log must be non-empty.

Extra checks:
- `./gradlew :data-rabbit:brokerTest --tests '*RealBrokerM10Gate*'` green on the pinned image, run twice for determinism. Bounded polling on values (`AccessEnv.awaitJson`), no sleeps, statistics lag respected; throwaway users, vhosts, queues, streams and connections removed in `@AfterAll`/`finally`; each test makes its own names, no order dependence.
- No password or token in the facts file or any new fixture (`AccessFixtureGuardTest` stays green).
- The report states the time the class adds to the `brokerTest` budget (limit 25 min in the root `build.gradle.kts` and the `ci.yml` step, M2-18). If the total passes 90 percent of the limit, the architect raises it in both places in the same commit; no sleep or skip to fit.

## Design notes
`data-rabbit` test code only; no production change expected and no production hook is to be added. `ManagementHttp(HttpClient(engine), user, password)` already takes the client, so the test builds its own with the recording layer.

Build the gateway as `ManagementAccessGateway(http, ManagementRequests.forProfile(profile), "4.4.1") { secret }` with a profile whose `tls` is false (the switch decides). Reuse `accessBroker`, `AccessEnv`, `Persona`, `LiveClients`, `accessAmqp`, `streamOp`, `mqttOp`, `mintJwt`/`accessToken`, `AccessSecrets`, `AccessFacts`, `AccessMatchCases`. For the hostile `connection_name` use `accessAmqp(env, ..., connectionName = <JWT>)`; for the URI add a client property on the AMQP connection factory. Close every connection in `finally`.

Queue safety inside the test: the AMQP client only publishes and holds a consumer for G4 (test code against a throwaway container, as `RealBrokerM7GateTest`). The product reads nothing from the queue; the proof is the queue depth through the management API plus no `/get` request in G8.

One container, shared by the class. A second broker (for example D with `management.oauth_enabled = true`) is not needed.

## UX
None.

## MCP
No tool is run here (the server is not a dependency of `data-rabbit` tests). The live checks the three tools depend on are in this class through the core `AccessToolReads`, JSON-encoded as the tools do: hostile connection values (G3), summary and check as administrator and as `management`-only (G5, G6), clients for a stream and a queue with a real consumer and the own-connections-only behaviour (G4), request log GET only (G8). `caerbannog_list_mqtt_clients` (M10-07c) is covered by G7. Nothing is added to the tool list.

## Decisions taken in this brief (technical, architect)
- **M10-10 (Token expired chip) is out of the gate.** It is not built; it is a connection state decided in the app, and the one broker fact it rests on (a live connection of an expired token is closed with 320 `credential expired`; a fresh connect with a bad token is a generic 401) was measured by S-L and no Access read depends on it. The two `@m10-10` scenarios of feature 23 stay unselected. M10-10 may add its own live case (hold a connection past the token's end, about 10 s) in its own task.
- **4.4.1 only.** The facts of S-A to S-Q2 are single-node 4.4.1. The 4.0.9 node-field check offered in M10-05 costs a second container for a parser that is already strict ("missing key means could not be told"); recorded as not done.
- **Scenario 22 stays with `RealBrokerAccessMatchTest`** (Update 1).

## Open points
- None for the owner.
- Unverified, may become facts in this class (record under "Measured by M10-09" in `M10-00-spike-results.md`): the `/api/nodes` answer for a `monitoring` caller (no capture exists, G1); which client property a Java AMQP client can set so a URI shows in a field the gateway reads (`columns` keeps client properties out of the connection list). If none is readable, G3 puts the URI in `connection_name` of a second connection and the report says so.
- S-K (Keycloak) is not part of the gate.

## Definition of done
Tests written first; gate green on the pinned image and run twice; time against the `brokerTest` budget stated; no unrelated change; the eight scenario names appear as test names; milestone status updated by the architect; README rows closed (`docs/tasks/README.md`, `tests/bdd/README.md`).

## Status

**Closed 2026-12-06: merged to main (da7e4260, 2026-12-03), shipped in 1.2.0.** Anything below that says "pending merge", "not merged" or "ready to merge" was true when written and is history.
- 2026-12-03 (architect): brief checked against merged main a204fffb and updated (see "Update 2026-12-03"). Read: M10-00 spike results (S-C, S-Q, S-Q2, M10-04 rows), briefs and status of M10-02 to M10-08, M10-08b/c, M10-07c, M10-07c-b, M10-10, helpers `AccessSpikeSupport` and `AccessSpikeClients`, `AccessToolRequestLogTest`, `RealBrokerM7GateTest`. Written: `tests/bdd/features/27_access_gate.feature` (6 scenarios) and README lines. Not run: no test, no broker. Next: step 2 (test developer, tests first); senior developer only if a production gap shows.
- 2026-12-03 (test developer, step 2): `RealBrokerM10GateTest` written (G1 to G8, test names = scenario names, `@Tag("broker")`, one container, one recording `ManagementHttp` per reader). Run twice, same result: 7 green, 1 red (G7). G7 is red for a PRODUCTION gap, not a test mistake: `GET /api/bindings/%2F` lists two bindings per MQTT subscription queue (the `amq.topic` one and the default exchange's implicit one, `source` empty, routing key = the queue name), and `ManagementJson.parseMqttClients` joins on the destination only, so a row gets a second subscription (here `[hidden, hidden]`, `hiddenValues` 3 instead of 2); an ordinary client gets a stray topic "mqtt-subscription-<id>qos1". Needs the senior developer (skip bindings whose `source` is not the topic exchange, or at least the empty one) and a unit test on a captured fixture; the test is not to be weakened. Measured facts are in `M10-00-spike-results.md` "Measured by M10-09" (monitoring `/api/nodes` capture added as fixture and parser case, client property `product` readable and hidden). Class time about 34 s (whole `brokerTest --tests` call 37 s) against the 25 min limit: no change of the limit needed. Not run: the rest of `brokerTest` and `brokerSpikeTest`.
- 2026-12-03 (senior developer, step 3): G7 gap fixed. `ManagementJson.parseMqttClients` now ignores bindings whose `source` is empty (the default exchange); it does not filter on the exchange name, the MQTT exchange is configurable. Unit test on a live-shaped fixture (red before, green after); raw/%2E/translated scan and dedupe unchanged. Run: `:data-rabbit:test` 1204 pass; `:data-rabbit:brokerTest --tests '*RealBrokerM10GateTest*' --rerun` 8 of 8 pass; `:core:jvmTest` 4324 and `:mcp-server:test` 124 pass. Not run: the rest of `brokerTest`, `brokerSpikeTest`. Ready for step 4 (test developer verifies).
- 2026-12-03 (architect, step 5): ACCEPTED with follow-ups. Read: the whole diff main..HEAD, the gate class (G1..G8 names equal to feature 23, 24, 27 scenarios; `@Tag("broker")`; G8 log is the recording layer of every Rig, GET only, no `/get`, shovel or parameters, allowed-path list, non-empty), the `parseMqttClients` change, the spike facts, the monitoring fixture (same shape as the S-C fixtures, no password, token or URI found by grep; `AccessFixtureGuardTest` covers the directory). Fix check: a binding is skipped only when the key `source` is present and empty or null; a binding with no `source` key is kept (so the older unit fixtures and any shape without the key still work); a topic binding always has a non-empty exchange name, so no real topic binding is lost; the exchange name is not hard-coded; vhost filter, destination prefix, raw/%2E/translated scan, dedupe and the held-password windows are untouched; no new request, 3.x path unchanged (GET only, no write). Test results taken from the hand-backs (not run by the architect): data-rabbit 1204, core 4324, mcp-server 124, gate 8 of 8. Decision: the 4.0.9 second-container node check is NOT done now (the brief already recorded it as not done; the parser is strict, the monitoring capture shows the same shape as the admin one); recorded as optional follow-up M10-09b, no release depends on it. Follow-ups: see the review hand-back (unit test for a binding without `source`; scan the raw `source`-less case; optional 4.0.9 check; `brokerTest` total time to be measured on the CI run).
- 2026-12-03 (test developer, step 4 verify): pass, no blocker or major. Fast suite (core, data-rabbit, ui, desktopApp, acceptance-tests, mcp-server, `--continue`): BUILD SUCCESSFUL, 6275 tests, 0 failed (2364 skipped, the Cucumber `@broker`/tag filters). `RealBrokerM10GateTest --rerun` run twice: 8 of 8 green both times (34.0 s, 33.7 s). Neighbours: `RealBrokerM7GateTest` 4 of 4, `RealBrokerMqttHeadersTest` pass; spikes `RealBrokerM10SpikeQClientsTest`, `RealBrokerM10SpikeQTopicsTest`, `RealBrokerM9SpikeMqtt*` (3 classes) all green. `RealBrokerMqttIntegrationTest` fails in 0.3 s with ConnectException to localhost:1883 (needs the `task dev:up` broker, not Testcontainers, untouched by this branch): environment, not a regression. Read the gate class: G7 asserts the subscription list equals exactly `[hidden]` (a stray queue-named topic would fail it), `hiddenValues == 2`, no leak; G8 checks every request of every reader is GET, no `/get`, shovel or parameters path, allowed-path list, at least 10 requests; G3 scans results for the JWT, URI, `hunter2`, the password and the payload. Scenario names in features 23, 24, 27 equal the 8 test names. Not run: rest of `brokerTest`, `RealBrokerMqttIntegrationTest` (needs dev broker), 4.0.9 check (M10-09b).
