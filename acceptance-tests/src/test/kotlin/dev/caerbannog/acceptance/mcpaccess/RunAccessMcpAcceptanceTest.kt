package dev.caerbannog.acceptance.mcpaccess

import io.cucumber.junit.platform.engine.Constants.FILTER_TAGS_PROPERTY_NAME
import io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME
import org.junit.platform.suite.api.ConfigurationParameter
import org.junit.platform.suite.api.IncludeEngines
import org.junit.platform.suite.api.SelectClasspathResource
import org.junit.platform.suite.api.Suite

/**
 * M10-08: runs the `@m10-08` scenarios of tests/bdd/features/25_access_mcp.feature through the real `McpServer` over `FakeAccessGateway` (no Docker, no network). The glue package is its own
 * (`mcpaccess`): the steps of feature 14 live in `acceptance.mcp` with a server of their own, and two step classes of one glue package would clash on the shared Background texts.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("25_access_mcp.feature")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "dev.caerbannog.acceptance.mcpaccess")
@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "@m10-08 and @fake-broker and not @broker")
class RunAccessMcpAcceptanceTest
