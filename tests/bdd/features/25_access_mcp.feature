@M10 @access-view @mcp @security @fake-broker
Feature: Model Context Protocol tools for the Access view
  As an AI developer assistant
  I want read-only tools that tell me who the connection user is, what it may do and who is connected
  So that I can explain an access problem without ever being able to change access or see a secret

  Decision (architect, 2026-11-25, owner leaning confirmed in the brief M10-08): three read-only tools,
  no tool that changes access. Same redaction as the screen, from the same core code. The tools use the
  saved profile's own TLS setting; there is no fallback.

  Background:
    Given the app holds a profile "prod-eu" for host "broker.internal" vhost "/" with TLS on
    And the broker reports the connection user "svc-orders" with the tag "monitoring"
    And the profile's password is a JWT

  @smoke @m10-08
  Scenario: The tools list has the three Access tools and no tool that changes access
    When the client requests the list of MCP tools
    Then the tools list contains "caerbannog_get_access_summary"
    And the tools list contains "caerbannog_check_access"
    And the tools list contains "caerbannog_list_clients"
    And the tools list contains no tool that creates, edits or deletes a user, tag, permission, topic permission or virtual host
    And the tools list contains no tool that closes a connection
    And the tools list contains no tool that gets, consumes, acknowledges or purges queue messages
    And the tools list contains no tool that creates or removes a Shovel

  @m10-08
  Scenario: The summary names the user, tags, virtual hosts and sign-in method
    When the client calls "caerbannog_get_access_summary" for "prod-eu"
    Then the result has the user "svc-orders", the tag "monitoring", the virtual hosts and the sign-in method
    And the result says that it shows what RabbitMQ resolved and not the identity provider's setup

  @m10-08
  Scenario: Permissions are returned only when the user may read them
    When the client calls "caerbannog_get_access_summary" for "prod-eu" with permissions
    Then the result says that only an administrator can read permissions
    And no pattern is returned
    And the tool did not try another credential

  @m10-08
  Scenario: Permissions of an administrator are returned with their source
    Given the broker reports the connection user "ops-admin" with the tag "administrator"
    And "svc-orders" has on "/orders" write "^ex\\..*"
    When the client calls "caerbannog_get_access_summary" for "prod-eu" with permissions for the user "svc-orders"
    Then the result has the write pattern "^ex\\..*" for "/orders" labelled as read from the broker

  @m10-08
  Scenario: The access check answers as a prediction
    Given the broker reports the connection user "ops-admin" with the tag "administrator"
    And "svc-orders" has on "/orders" write "^ex\\..*"
    When the client calls "caerbannog_check_access" for "prod-eu" with the user "svc-orders", the action "publish", the virtual host "/orders" and the exchange "ex.orders"
    Then the result is "would match" with the pattern
    And the result says that it is a prediction and the broker decides
    And no message was published

  @negative @m10-08
  Scenario: The access check rejects an unknown action
    When the client calls "caerbannog_check_access" for "prod-eu" with the action "purge"
    Then the result is an error that lists the allowed actions
    And nothing was sent to the broker

  @m10-08
  Scenario: The client list is grouped by user and bounded
    Given the broker has 2300 connections
    When the client calls "caerbannog_list_clients" for "prod-eu"
    Then the result is grouped by user with counts
    And the result holds at most the documented number of rows and says how many were left out

  @m10-08
  Scenario: The client list for one queue or stream shows publishers and consumers
    Given the queue "orders" has the consumer "ctag-1" by "svc-orders" on channel 3
    And the broker reports detailed rates and "svc-producer" publishing to the exchange "ex.orders" bound to "orders"
    When the client calls "caerbannog_list_clients" for "prod-eu" with the queue "orders"
    Then the result lists the consumers with connection, channel and user
    And the publishers are listed as far as the broker tells: stream publishers with the user, queue publishers only as the exchange they publish to and only on a broker with detailed rates

  @security @m10-08
  Scenario Outline: No tool output contains a token, a password or a secret-looking value
    Given a connection whose "connection_name" is a JWT and another whose client property holds "amqps://svc:hunter2@broker.internal"
    When the client calls "<tool>" for "prod-eu"
    Then the output contains no JWT, no part of the profile's password, no URI with credentials and no "hunter2"

    Examples:
      | tool                          |
      | caerbannog_get_access_summary |
      | caerbannog_list_clients       |

  # The check reads no connection record, so the hostile data of the outline above cannot reach it; its one way in is the echo of the agent's own input.
  @security @m10-08
  Scenario: A secret-looking name in the access check is not echoed
    Given the broker reports the connection user "ops-admin" with the tag "administrator"
    And "svc-orders" has on "/orders" write ".*"
    When the client calls "caerbannog_check_access" for "prod-eu" with the user "svc-orders", the action "publish", the virtual host "/orders" and a JWT as the exchange
    Then the output contains no JWT, no part of the profile's password, no URI with credentials and no "hunter2"

  @security @m10-08
  Scenario: A profile without TLS is used as saved and reported as not encrypted
    Given the app holds a profile "prod-plain" for host "prod.internal" vhost "/" with TLS off
    When the client calls "caerbannog_get_access_summary" for "prod-plain"
    Then the request used the plain management port of the profile
    And the result says that the connection is not encrypted

  @security @m10-08
  Scenario: A broker error text is not passed on if it carries a secret
    Given the broker answers with an error body that contains the profile's password
    When the client calls "caerbannog_get_access_summary" for "prod-eu"
    Then the result is a generic error without the body

  # Added by the architect, 2026-12-02 (M10-08 brief): states, the stream and MQTT rows, bounds and input checks.
  @m10-08
  Scenario: The summary of a token user says that the permissions come from the token
    Given the connection user is a token user "svc-orders" with the tag "monitoring"
    When the client calls "caerbannog_get_access_summary" for "prod-eu" with permissions
    Then the result says that the user signs in with a token
    And the permissions are not readable because they come from the token
    And no permission was requested from the broker

  @m10-08
  Scenario: A user without a management tag gets a not readable answer
    Given the broker refuses the connection user's reads for lack of the management tag
    When the client calls "caerbannog_get_access_summary" for "prod-eu"
    Then the result is not readable and says that the management tag is needed
    And the tool did not try another credential

  @m10-08
  Scenario: The access check for a token user says that permissions are not readable
    Given the connection user is a token user "svc-orders" with the tag "monitoring"
    When the client calls "caerbannog_check_access" for "prod-eu" with the action "publish", the virtual host "/orders" and the exchange "ex.orders"
    Then the result is "permissions_not_readable"
    And the result says that it is a prediction and the broker decides

  @m10-08
  Scenario: The access check reports an empty pattern by its flag, not by its words
    Given the broker reports the connection user "ops-admin" with the tag "administrator"
    And "svc-orders" has on "/orders" write "no permission"
    When the client calls "caerbannog_check_access" for "prod-eu" with the user "svc-orders", the action "publish", the virtual host "/orders" and the exchange "no permission"
    Then the result is "would match" with the pattern "no permission" and no "noPermission" flag

  @negative @m10-08
  Scenario: The Access tools say that a RabbitMQ 3.x connection is not offered
    Given the profile "prod-eu" is a RabbitMQ 3.x connection
    When the client calls "caerbannog_get_access_summary" for "prod-eu"
    Then the result says that the Access view is not offered on a 3.x connection
    And nothing was sent to the broker

  @negative @m10-08
  Scenario: A queue and a stream together are rejected
    When the client calls "caerbannog_list_clients" for "prod-eu" with the queue "orders" and the stream "events"
    Then the result is an error that asks for either a queue or a stream
    And nothing was sent to the broker

  @m10-08
  Scenario: The client list for one stream shows publishers and consumers
    Given the stream "events" has the publisher "ingest" by "svc-orders" and the consumer "audit" by "svc-orders"
    When the client calls "caerbannog_list_clients" for "prod-eu" with the stream "events"
    Then the result lists the publisher with connection and user and the consumer with connection, user and offset

  @m10-08
  Scenario: A settling stream row says updating and never zero
    Given the stream "events" has a publisher whose connection is still settling
    When the client calls "caerbannog_list_clients" for "prod-eu" with the stream "events"
    Then the publisher is flagged as settling with the value "updating"
    And no count of that row reads 0

  @m10-08
  Scenario: A broker without the stream management plugin gives a normal not available answer
    Given the broker has no stream management plugin
    When the client calls "caerbannog_list_clients" for "prod-eu" with the stream "events"
    Then the result says that the stream clients are not available and names the plugin
    And the result is not an error

  @m10-08
  Scenario: MQTT clients are listed with the client id from the guarded connection record
    Given the connection user has an MQTT 5 connection with the client id "sensor-7"
    When the client calls "caerbannog_list_clients" for "prod-eu"
    Then the MQTT clients list has "sensor-7" for the user
    And the subscriptions are not part of the result

  @m10-08
  Scenario Outline: The row limit is clamped and reported
    Given the broker has 2300 connections
    When the client calls "caerbannog_list_clients" for "prod-eu" with the limit <asked>
    Then the result used the limit <used>
    And the result holds at most <used> rows and says how many were left out

    Examples:
      | asked | used |
      | 0     | 1    |
      | 9999  | 500  |

  @security @m10-08
  Scenario: A user who sees only its own connections is told so
    Given the connection user has only the tag "management"
    When the client calls "caerbannog_list_clients" for "prod-eu"
    Then the result says that it shows the user's own connections only
