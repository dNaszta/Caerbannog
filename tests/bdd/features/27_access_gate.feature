@M10 @access-view @security @gate-M10 @broker @m10-09
Feature: The Access reads on a real broker (gate M10)
  As the owner
  I want the Access gateway and the core shaping behind the MCP tools proven once on a real RabbitMQ 4.x broker
  So that a leaked secret, a wrong answer or a request that changes something is found before a release

  Implemented by RealBrokerM10GateTest (data-rabbit, tag broker, brokerTest), one container for the class: the OAuth 2
  backend with a static signing key, internal and token users, the pinned image BrokerImages.CURRENT_4X (4.4.1).
  Together with "A real broker with the OAuth 2 backend recognises the token user and no token leaks" (feature 23) and
  "A real broker's clients are listed by user and nothing leaks" (feature 24) these are the scenarios of M10-09.
  "The preview agrees with a real broker for a table of cases" (feature 22) is run by RealBrokerAccessMatchTest (M10-04),
  not again here. No scenario here is selected by an acceptance runner (every runner filters "not @broker").
  Every request the gateway sends in these scenarios goes into one request log, checked by the last scenario.

  Scenario: Hostile connection values on a real broker never reach a result
    Given a real broker with a connection whose connection name looks like a token
    And another connection whose client property is a URI with a user name and a password
    When the clients are read through the app's gateway and through the core read behind the MCP tool
    Then no value read, as text or as JSON, contains the token, the URI, its password or the held password
    And the hidden values are counted

  Scenario: A real queue's and a real stream's clients are listed, and a management user sees only its own
    Given a real quorum queue with a consumer of one user and a real stream with a publisher and a consumer of another user
    When the clients of the queue and of the stream are read as an administrator
    Then each consumer and publisher appears under the user the broker reports
    When the same reads are made as a user who has only the tag "management"
    Then only that user's own connections are listed and the result says so

  Scenario: The summary and the check agree with a real broker for an administrator
    Given a real broker with a user whose write permission is a known pattern
    When the summary and the check are read through the core read behind the MCP tools
    Then the summary lists the permission rows the broker holds
    And the check answers the same as the broker does for a name that matches and a name that does not

  Scenario: A user with only the management tag gets no permission request
    Given a real broker with a user who has only the tag "management"
    When the summary and the check are read as that user
    Then the answer says the permissions cannot be read
    And no request for users or permissions was sent

  Scenario: A JWT-shaped MQTT client id and topic are hidden on a real broker
    Given a real broker with an MQTT 5 client whose client id looks like a token and which is subscribed to a topic that looks like a token
    When the MQTT clients are read through the app's catalog with the profile password
    Then the client id and the topic are shown as hidden
    And 2 values are counted as hidden
    And neither string appears in the result's text form

  Scenario: Every request of the Access reads on a real broker is a GET
    Given the request log of the gateway during all the scenarios of this gate
    Then it holds only GET requests
    And none of them asks a message, shovel or parameters endpoint
