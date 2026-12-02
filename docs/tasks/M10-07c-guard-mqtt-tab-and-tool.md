# Guard the Topology MQTT tab and caerbannog_list_mqtt_clients

Milestone: M10    Depends on: M10-07 part A merged    Size: S    Status: WAITING for the owner's word, not started, not a dependency of M10-07

## Goal
The MQTT client id and the connection name that the Topology MQTT tab (M6) and the MCP tool `caerbannog_list_mqtt_clients` show or return pass the same `SecretGuard` (shape scan, held-password scan, hidden count) as the Clients tab of M10.

## Why
Found in the M10-07 brief (finding 8): `ManagementJson.parseMqttClients` (`ManagementMqttCatalog`) copies `client_properties.client_id` and the connection name unguarded. A client id can carry anything a device sends (for example a token). CLAUDE.md: secrets are never shown or returned by MCP.

## Scope
In: apply the guard in the gateway layer with the held password to `MqttClientRow.clientId`, `connectionName` and `username` (one place, used by the tab and the tool); a hidden value reads "hidden" as on the Clients tab; scenarios with a hostile client id; an MCP test that the tool output holds no secret-shaped value.
Out: subscriptions, new fields, changing the tool schema, any new endpoint, the M10 Clients tab (done in M10-07).

## Acceptance
- BDD: new scenario in `tests/bdd/features/` for the MQTT tab and one in the MCP feature (to write by the test developer, tags `@security @fake-broker`).
- Unit: `ManagementMqttCatalog` tests with a hostile `client_id`; `mcp-server` test on the tool output.

## Design notes
Reuse `SecretGuard.redactAll`; do not copy the rules. The held password lives only in the gateway holder, so the guard belongs next to `ManagementMqttCatalog`, not in the view model.

## UX
None new (a value shows "hidden" in the existing cells).

## MCP
Changes the output of the existing tool only (values may read "hidden"); no new tool.

## Open points
Owner's word whether to do it now or after M10. No product text is new.

## Definition of done
Tests first and passing; README updated.
