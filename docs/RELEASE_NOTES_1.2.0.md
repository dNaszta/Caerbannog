# Caerbannog 1.2.0

Changes since 1.1.1. Source: `git log v1.1.1..main` and the task briefs in `docs/tasks/`. The safety rules in the README are unchanged: the new Access view only reads, no new write path, no new read path for queue messages, no MCP tool that creates or removes a Shovel.

## What you can see in the app

- **A new Access view (M10), read only.** A drawer item "Access" on RabbitMQ 4.x connections (it is absent on a 3.x connection, which stays a migration source). It changes nothing on the broker: no user, tag, permission or virtual host is created, edited or deleted, no connection is closed, no queue message is read. It has four tabs:
  - **Who am I (`M10-02`, `M10-02b`).** The connection user, its management tags and the virtual hosts the broker lists for it. An unreadable `whoami` shows a banner with the data kept.
  - **Permissions (`M10-03`, `M10-03b`).** The configure, write and read patterns and the topic permissions per virtual host. Only an administrator can read them (measured, also for token users); everyone else is told so and sees the profile's declaration, labelled as declared. Tables scroll sideways instead of breaking words per letter (`M10-04h`).
  - **Match preview (`M10-04` to `M10-04f`).** "Can this user publish to, read from or configure X?", computed from the patterns the broker returned, never by trying. It is a prediction, and the screen says the broker decides. The pattern engine is RE2/J; it agreed with a live RabbitMQ 4.x broker on 262 measured rows, and the known differences (`$` before a line feed, a conservative `(?i)`) are listed in the spec.
  - **Sign-in (`M10-05`).** For a token user the tab says "you are signed in with a token". For an administrator or monitoring user it can say the OAuth 2 plugin is loaded, with the sentence that the view cannot tell whether it is used. It shows what RabbitMQ resolved, not the identity provider's setup (Keycloak clients, roles, mappers); the app never talks to an identity provider.
  - **Clients (`M10-06`, `M10-07`).** Connections, consumers and queue publishers by user, stream publishers and consumers (which always carry the user), and MQTT clients by user (with the MQTT client id). Visibility follows the broker: a `monitoring` user sees the whole broker, a `management` user only its own connections, and the screen says so. Users can share a name, and the view warns about it.
- **Secrets are guarded everywhere (`M10-02`, `M10-07c`).** One `SecretGuard` decides what is kept: an allow-list of connection fields, a scan for token, bearer, password and URI-with-credentials shapes, and the held password. A matching value shows as "hidden" with a count. The same guard covers the Topology MQTT tab and `caerbannog_list_mqtt_clients`, which gained one additive `hiddenValues` key.
- **Sign-in refused is named (`M10-10`, `M10-10p2`).** A broker 401 on a live connection is shown as a refused sign-in, with a hint when the saved password looks like a token. The connection state "Token expired" exists in the code but the real app never produces it (owner decision D-B, 2026-12-05): the broker gives no certain signal on a fresh connect.
- **Minimum window size (`M10-04h`).** The window cannot be dragged below 900 x 600 dp (the default stays 1280 x 800).

## MCP server

Three new read-only tools (`M10-08`, `M10-08c`): `caerbannog_get_access_summary` (user, tags, virtual hosts, sign-in method, and with `includePermissions` the patterns, administrator only), `caerbannog_check_access` (the same prediction as the preview, for publish, read or configure) and `caerbannog_list_clients` (clients by user, paged). Their output goes through the same `SecretGuard`; an unknown profile name is not echoed. The MCP server still reports the server version `1.0.0` in its initialize answer; the owner has not answered whether to bump it.

## Things to know

- **Broker access.** Permissions need an administrator; Who am I and Clients work for any user, but a `management` user sees only its own connections and consumers, and a user without a tag is refused. The Access view is built and measured on RabbitMQ 4.4.1 (a live gate, `RealBrokerM10GateTest`, passes).
- **Token users.** No endpoint shows what RabbitMQ resolved from a token (spike `M10-00`, outcome B), so the view shows the user, tags and virtual hosts only and says so. A JWT stored as the profile password is a short-lived secret and is treated like any password: keychain and memory only.
- **Default exchange bindings (`M10-09`).** The MQTT client parser ignored bindings to the default exchange; fixed.
- **Installers ship the licences (`M10-04c`, `M10-04g`).** `THIRD_PARTY_NOTICES.md` and a `licenses/` folder (the texts and NOTICE files of RE2/J, Netty, snappy-java, SLF4J and the other shipped libraries) are inside every installer, and a test guards the list. RE2/J 1.9 (BSD-3-Clause) is the one dependency added since 1.1.1.

## Test and build infrastructure (not visible in the installers)

- CI fixes: `AccessSignInRefusedAtConnectTest` moved to its own file for the discovery guard (`M10-10f`); two flaky tests now print what they saw and two likely races are closed (`M10-10g`); Gradle inputs declared so a licence-only edit reruns the tests and the packaging copy (`M10-04g-b`).
- Live-broker spikes recorded in `docs/tasks/M10-00-spike-results.md` (S-A to S-Q, S-L2).

## Other

- The windows packaging version is 1.2.0 (`packageVersion` in `desktopApp/build.gradle.kts`).

## Not part of this release

- Optional polish briefs stay unbuilt: `M10-05b` (Sign-in tab visual polish), `M10-06c`, `M10-06d`, `M10-07d` (Clients tab polish), `M10-10d`, `M10-10e`. `M10-10c` was dropped by the owner and its branch is not merged.
- `M2-20`, the `M2-18` red-step demo and Podman run, and the follow-up briefs named in `docs/tasks/README.md` are still open.
- The owner's review of the Access mockup as a whole and the formal acceptance of M9 and M10 are not recorded.
