package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.FakeAccessGateway

/**
 * M10-08 step 2: shared set-up of the Access tool tests. Fakes only, no network, no clock. The default world: the connection user "svc-orders" with the tag `monitoring`
 * (as the Background of `25_access_mcp.feature`), an internal user, an empty broker.
 */
internal class ToolRig(configure: FakeAccessGateway.() -> Unit = {}) {
    val fake = FakeAccessGateway().apply {
        user = "svc-orders"
        tags = listOf("monitoring")
        internalUser = true
        listedVhosts = listOf("/", "/orders")
        configure()
    }
    val reads = AccessToolReads(fake)

    fun requests(): List<String> = synchronized(fake.requests) { fake.requests.toList() }

    /** Every request that is a page read of the connection list. */
    fun pageReads(): List<String> = requests().filter { it.startsWith("connections:") }
}

/** The value of an [AccessToolResult.Ok], or an assertion failure that says what the tool returned (never a ClassCastException). */
internal fun <T> AccessToolResult<T>.ok(): T = (this as? AccessToolResult.Ok<T>)?.value ?: throw AssertionError("expected AccessToolResult.Ok but the tool returned $this")


/** The matcher's answer of a check, or an assertion failure that says what the outcome was. */
internal fun CheckResult.answered(): AccessAnswer = (outcome as? CheckOutcome.Answered)?.answer ?: throw AssertionError("expected an answered check but the outcome was $outcome")
