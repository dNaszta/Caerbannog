@M10 @access-view @security @fake-broker @m10-07c
Feature: The MQTT client list hides what looks like a secret
  As an engineer
  I want the Topology MQTT tab and the MCP tool "caerbannog_list_mqtt_clients" to hide client values that look like a secret
  So that a token a device sends as its client id is never shown, copied or returned

  A client id, a user name and a subscription topic are whatever the device sends.
  They pass the same guard as the Clients tab (spec "Access view (M10)", "Redaction rules"):
  a value that looks like a secret, or holds the profile's password, is replaced whole by "hidden".
  The guard sits at the gateway with the held password, so the tab, the Bindings graph and the tool all get guarded rows.
  What is read does not change (GET only, no queue message).

  Background:
    Given the app holds a profile "prod-eu" with MQTT port 8883 and the password "correct-horse-battery"
    And the Topology screen of "prod-eu" is open on the MQTT tab

  Scenario: A client id that looks like a token is hidden on the MQTT tab
    Given an MQTT client whose client id looks like a token is connected
    Then the MQTT tab shows one client with the client id "hidden"
    And the token is nowhere in the text of the MQTT tab

  Scenario: A client id that holds the profile password is hidden on the MQTT tab
    Given an MQTT client whose client id contains the profile password is connected
    Then the MQTT tab shows one client with the client id "hidden"
    And the password is nowhere in the text of the MQTT tab

  Scenario: Two hidden client ids stay two rows on the MQTT tab
    Given two MQTT clients whose client ids look like tokens are connected, one subscribed to "sensors/a" and one to "sensors/b"
    Then the MQTT tab shows two clients with the client id "hidden"
    And one of them shows the subscription "sensors/a" and the other "sensors/b"
    And the Bindings graph shows two separate MQTT client nodes

  Scenario: A subscription topic that looks like a secret is hidden on the MQTT tab
    Given an MQTT client "sensor-01" is subscribed to a topic that looks like a token
    Then the MQTT tab shows the client "sensor-01" with the subscription "hidden"
    And the token is nowhere in the text of the MQTT tab

  Scenario: An ordinary client is shown unchanged on the MQTT tab
    Given an MQTT client "sensor-01" of the user "svc-iot" is connected and subscribed to "sensors/temp"
    Then the MQTT tab shows the client "sensor-01" of the user "svc-iot" with the subscription "sensors/temp"
    And no value of the MQTT tab is hidden
    And the MQTT tab shows no notice line

  Scenario: Hidden values are counted on the MQTT tab
    Given an MQTT client whose client id looks like a token is connected
    Then the MQTT tab shows the notice line "1 value was hidden because it looked like a secret"
    And the notice line is shown above the table only because the count is above 0
    And the notice does not name the value

  Scenario: The MCP tool returns no secret-shaped client id
    Given the profile "prod-eu" has an active MQTT client whose client id looks like a token
    When the client calls MCP tool "caerbannog_list_mqtt_clients" with profile "prod-eu"
    Then the tool result holds the client id "hidden"
    And the token is nowhere in the tool result

  Scenario: The MCP tool counts hidden values
    Given the profile "prod-eu" has an active MQTT client whose client id looks like a token
    When the client calls MCP tool "caerbannog_list_mqtt_clients" with profile "prod-eu"
    Then the tool result says that 1 value was hidden
    And the tool result keeps the same keys as before for every client
