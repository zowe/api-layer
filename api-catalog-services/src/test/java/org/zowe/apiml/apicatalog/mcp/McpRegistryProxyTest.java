/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.GATEWAY_BASE;

class McpRegistryProxyTest {

    private final McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
    private final McpRegistryProxy proxy = new McpRegistryProxy(gateway::webClient, McpTestSupport.gatewayClient());

    @Test
    void givenCallerCredentials_whenFetch_thenForwardsThemToGatewayToolsEndpoint() {
        String body = "{\"serviceId\":\"mcpservice\",\"source\":\"gateway-registry\",\"tools\":[]}";
        gateway.respond(request -> McpTestSupport.json(200, body));
        HttpHeaders incoming = new HttpHeaders();
        incoming.set(HttpHeaders.AUTHORIZATION, "Bearer caller-jwt");
        incoming.set(HttpHeaders.COOKIE, "apimlAuthenticationToken=caller-cookie");
        incoming.set("OIDC-token", "oidc-token");
        incoming.set("X-Not-Forwarded", "value");

        McpRegistryProxy.ProxyResponse response = proxy.fetch("mcpservice", incoming);

        assertEquals(200, response.status());
        assertEquals(body, response.body());
        List<McpTestSupport.RecordedRequest> requests = gateway.requests();
        assertEquals(1, requests.size());
        McpTestSupport.RecordedRequest request = requests.get(0);
        assertEquals(HttpMethod.GET, request.method());
        assertEquals(GATEWAY_BASE + "/gateway/api/v1/mcp/services/mcpservice/tools", request.url());
        assertEquals("Bearer caller-jwt", request.header(HttpHeaders.AUTHORIZATION));
        assertEquals("apimlAuthenticationToken=caller-cookie", request.header(HttpHeaders.COOKIE));
        assertEquals("oidc-token", request.header("OIDC-token"));
        assertNull(request.header("X-Not-Forwarded"));
        assertTrue(request.header(HttpHeaders.ACCEPT).contains("application/json"));
        assertNull(request.header("X-Zowe-Client-Cert"), "The proxy must not present the Catalog's own certificate");
    }

    @Test
    void givenCallerWithoutCredentials_whenFetch_thenGatewayReceivesNoCredentialHeaders() {
        gateway.respond(request -> McpTestSupport.json(404, "{\"messages\":[]}"));

        McpRegistryProxy.ProxyResponse response = proxy.fetch("mcpservice", new HttpHeaders());

        assertEquals(404, response.status());
        McpTestSupport.RecordedRequest request = gateway.requests().get(0);
        assertNull(request.header(HttpHeaders.AUTHORIZATION));
        assertNull(request.header(HttpHeaders.COOKIE));
        assertNull(request.header("OIDC-token"));
    }

    @Test
    void givenGatewayTransportError_whenFetch_thenFailsWithShortReasonWithoutLeakingDetails() {
        gateway.respondMono(request -> reactor.core.publisher.Mono.error(
            new IllegalStateException("socket says: secret-detail")));

        HttpHeaders headers = new HttpHeaders();
        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class,
            () -> proxy.fetch("mcpservice", headers));

        assertEquals("Gateway request failed (IllegalStateException)", exception.getMessage());
    }

}
