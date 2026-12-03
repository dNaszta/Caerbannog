package dev.caerbannog.acceptance.mqttguard

import io.cucumber.junit.platform.engine.Constants.FILTER_TAGS_PROPERTY_NAME
import io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME
import org.junit.platform.suite.api.ConfigurationParameter
import org.junit.platform.suite.api.IncludeEngines
import org.junit.platform.suite.api.SelectClasspathResource
import org.junit.platform.suite.api.Suite

/**
 * M10-07c: runs the eight scenarios of tests/bdd/features/26_mqtt_clients_guard.feature against the fakes (no Docker, no network), virtual time. The app side is the real core code
 * (`ActiveConnection`, `ConnectionSession`, `TopologyViewModel`, `buildBindingGraph`, `MqttClientGuard`) and the real `McpServer`; only the broker is fake. The fake MQTT catalog applies the SAME guard
 * function the real `ManagementMqttCatalog` calls, with the profile's password. The real catalog over HTTP is `ManagementMqttCatalogGuardTest` (data-rabbit).
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("26_mqtt_clients_guard.feature")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "dev.caerbannog.acceptance.mqttguard")
@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "@m10-07c and @fake-broker and not @broker")
class RunMqttClientsGuardAcceptanceTest
