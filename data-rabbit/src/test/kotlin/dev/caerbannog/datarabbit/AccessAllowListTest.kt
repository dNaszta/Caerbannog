package dev.caerbannog.datarabbit

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** M8-12c: the executor allow-list gets exactly the access shapes; no delete of a vhost, user or permission; the shovel allow-list still refuses the definitions. */
class AccessAllowListTest {
    @Test
    fun `the four PUT shapes and their GETs are allowed, and the definitions GET`() {
        listOf(
            "PUT" to "/api/vhosts/%2Forders", "GET" to "/api/vhosts/%2Forders",
            "PUT" to "/api/users/svc", "GET" to "/api/users/svc",
            "PUT" to "/api/permissions/%2Forders/svc", "GET" to "/api/permissions/%2Forders/svc",
            "PUT" to "/api/topic-permissions/%2Forders/svc", "GET" to "/api/topic-permissions/%2Forders/svc",
            "GET" to "/api/definitions",
        ).forEach { (m, p) -> assertTrue(ExecutorPathAllowList.isAllowed(m, p), "$m $p should be allowed") }
    }

    @Test
    fun `no delete of a virtual host, user or permission, no list and no other write is allowed`() {
        listOf(
            "DELETE" to "/api/vhosts/%2Forders", "DELETE" to "/api/users/svc", "DELETE" to "/api/permissions/%2Forders/svc", "DELETE" to "/api/topic-permissions/%2Forders/svc",
            "POST" to "/api/users/svc", "PUT" to "/api/users", "GET" to "/api/users", "GET" to "/api/vhosts", "PUT" to "/api/definitions", "POST" to "/api/definitions",
            "PUT" to "/api/users/svc/permissions", "PUT" to "/api/permissions/%2Forders", "PUT" to "/api/users/svc/limits", "DELETE" to "/api/definitions",
        ).forEach { (m, p) -> assertFalse(ExecutorPathAllowList.isAllowed(m, p), "$m $p must be refused") }
    }

    @Test
    fun `the shovel gateway still may not read the definitions`() {
        assertFalse(ShovelPathAllowList.isAllowed("GET", "/api/definitions"))
        assertFalse(ShovelPathAllowList.isAllowed("PUT", "/api/users/svc"))
    }

    // M10-05: the node list is read by the ACCESS gateway through `ManagementRequests` (a GET, pinned by ManagementAccessGatewayNodesTest). It must not be added to the
    // migration executor's allow-list (a migration never reads nodes, and the allow-list is the safety net for what a migration may send) nor to the shovel one.
    @Test
    fun `the node list is not on the executor or the shovel allow-list, whatever the method`() {
        for (method in listOf("GET", "PUT", "POST", "DELETE")) {
            assertFalse(ExecutorPathAllowList.isAllowed(method, "/api/nodes"), "$method /api/nodes must stay refused for the executor")
            assertFalse(ExecutorPathAllowList.isAllowed(method, "/api/nodes/rabbit%40a"), "$method /api/nodes/{name} must stay refused for the executor")
            assertFalse(ShovelPathAllowList.isAllowed(method, "/api/nodes"), "$method /api/nodes must stay refused for the shovel gateway")
        }
    }

    // M10-06 (test developer): the Clients tab reads connections, channels and consumers through the ACCESS gateway only. A migration never lists clients, and the executor and shovel
    // allow-lists are the safety net for what a migration or a shovel may send, so none of the client lists, no consumer endpoint and no queue message path may ever be added to them.
    // (GET of one queue or one exchange is on the lists for other reasons and is not asserted here.)
    @Test
    fun `the client lists, the consumer list and every queue message path are on neither the executor nor the shovel allow-list, whatever the method`() {
        val paths = listOf(
            "/api/connections", "/api/connections/192.168.1.1%3A5672%20-%3E%20192.168.1.2%3A5672", "/api/connections/x/channels", "/api/channels", "/api/channels/x%20(1)", "/api/consumers",
            "/api/consumers/%2F", "/api/queues/%2F/q/get", "/api/queues/%2F/q/bindings", "/api/stream/connections", "/api/stream/consumers", "/api/stream/publishers", "/api/vhosts/%2F/connections",
        )
        for (method in listOf("GET", "PUT", "POST", "DELETE")) {
            for (path in paths) {
                assertFalse(ExecutorPathAllowList.isAllowed(method, path), "$method $path must stay refused for the executor")
                assertFalse(ShovelPathAllowList.isAllowed(method, path), "$method $path must stay refused for the shovel gateway")
            }
        }
    }

    // M10-07 (test developer): the per-stream publisher and consumer paths are read by the ACCESS gateway (through ManagementStreamCatalog), exactly like the lists above. They must not be added
    // to the migration executor's or the shovel's allow-list, whatever the method.
    @Test
    fun `the per-stream publisher and consumer paths are on neither the executor nor the shovel allow-list, whatever the method`() {
        val paths = listOf("/api/stream/publishers/%2F/events", "/api/stream/consumers/%2F", "/api/stream/consumers/%2F/events", "/api/stream/publishers/%2F")
        for (method in listOf("GET", "PUT", "POST", "DELETE")) {
            for (path in paths) {
                assertFalse(ExecutorPathAllowList.isAllowed(method, path), "$method $path must stay refused for the executor")
                assertFalse(ShovelPathAllowList.isAllowed(method, path), "$method $path must stay refused for the shovel gateway")
            }
        }
    }
}
