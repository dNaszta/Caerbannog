package dev.caerbannog.acceptance.accessview

import io.cucumber.junit.platform.engine.Constants.FILTER_TAGS_PROPERTY_NAME
import io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME
import org.junit.platform.suite.api.ConfigurationParameter
import org.junit.platform.suite.api.IncludeEngines
import org.junit.platform.suite.api.SelectClasspathResource
import org.junit.platform.suite.api.Suite

/**
 * M10-06: runs the `@m10-06` scenarios of tests/bdd/features/24_access_clients.feature against the fakes (no Docker, no network), virtual time. The app side is the real core code
 * (`ActiveConnection`, `ConnectionSession`, `ClientsViewModel`); only the broker is fake. The `@m10-07` scenarios (streams, MQTT) belong to the next slice and the `@m10-09` gate is `@broker`;
 * neither is selected. Same glue package as the other Access runners because the steps share the fake world in `AccessViewSteps`. The last scenario of `@m10-06` ("No control closes a
 * connection or reads a queue message") is checked here at view model level only; the drawn screen is finished in part B.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("24_access_clients.feature")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "dev.caerbannog.acceptance.accessview")
@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "@m10-06 and @fake-broker and not @broker")
class RunAccessClientsAcceptanceTest
