package dev.caerbannog.acceptance.accessview

import io.cucumber.junit.platform.engine.Constants.FILTER_TAGS_PROPERTY_NAME
import io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME
import org.junit.platform.suite.api.ConfigurationParameter
import org.junit.platform.suite.api.IncludeEngines
import org.junit.platform.suite.api.SelectClasspathResource
import org.junit.platform.suite.api.Suite

/**
 * M10-05: runs the `@m10-05` scenarios of tests/bdd/features/23_access_sign_in_method.feature against the fakes (no Docker, no network), virtual time. The app side is the
 * real core code (`ActiveConnection`, `ConnectionSession`, `SignInViewModel`, `PermissionsViewModel`); only the broker is fake. The scenarios tagged `@m10-10` (token refused,
 * token expired) belong to the chip task and the `@m10-09` gate is `@broker`; neither is selected. Same glue package as `RunAccessViewAcceptanceTest` because the steps
 * share the fake world in `AccessViewSteps`; that runner stays on feature `22`.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("23_access_sign_in_method.feature")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "dev.caerbannog.acceptance.accessview")
@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "@m10-05 and @fake-broker and not @broker")
class RunAccessSignInAcceptanceTest
