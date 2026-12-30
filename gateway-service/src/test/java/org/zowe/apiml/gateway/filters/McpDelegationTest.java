/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.filters.AbstractAuthSchemeFactory.AuthorizationResponse;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.mcp.McpDelegation;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.SecurityUtils;
import org.zowe.apiml.zaas.ZaasTokenResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Delegation token of MCP calls (decision G4 of #5108): the scheme of an MCP route asks for the
 * actor claim only with the switch on, and the Gateway tells ZAAS that the call is an MCP call
 * only in that case. A non-MCP route and the switch off leave the call to ZAAS unchanged.
 */
class McpDelegationTest {

    private static final String REQUEST_PATH = "/mcpservice/api/v1/mcp";
    private static final String SERVICE_ID = "mcpservice";
    private static final String EXTERNAL_URL = "https://gateway.example.com:7554";

    private HttpServer zaas;
    private final List<Map<String, String>> zaasRequests = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void startZaas() throws IOException {
        zaas = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        zaas.createContext("/", exchange -> {
            Map<String, String> headers = new LinkedHashMap<>();
            exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(), values.get(0)));
            headers.put(":path", exchange.getRequestURI().getPath());
            zaasRequests.add(headers);
            // ZAAS acknowledges the protected resource of the call, as ExtractAuthSourceFilter does
            String resource = exchange.getRequestHeaders().getFirst(ApimlConstants.HEADER_MCP_RESOURCE);
            if (resource != null) {
                exchange.getResponseHeaders().add(ApimlConstants.HEADER_MCP_RESOURCE, resource);
            }
            String body = exchange.getRequestURI().getPath().endsWith("/ticket")
                ? "{\"ticket\":\"PASSTICKET\",\"userId\":\"USER\",\"applicationName\":\"APPLID\"}"
                : "{\"cookieName\":\"apimlAuthenticationToken\",\"token\":\"minted-token\"}";
            exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
            exchange.sendResponseHeaders(200, body.getBytes(StandardCharsets.UTF_8).length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body.getBytes(StandardCharsets.UTF_8));
            }
        });
        zaas.start();
    }

    @AfterEach
    void stopZaas() {
        zaas.stop(0);
    }

    private ZaasSchemeTransformRest schemeTransform() {
        ReactiveDiscoveryClient discoveryClient = mock(ReactiveDiscoveryClient.class);
        ServiceInstance instance = mock(ServiceInstance.class);
        when(instance.getScheme()).thenReturn("http");
        when(instance.getHost()).thenReturn("localhost");
        when(instance.getPort()).thenReturn(zaas.getAddress().getPort());
        when(instance.getServiceId()).thenReturn("zaas");
        when(instance.getInstanceId()).thenReturn("zaas-1");
        when(discoveryClient.getInstances("zaas")).thenReturn(Flux.just(instance));
        return new ZaasSchemeTransformRest(discoveryClient, WebClient.builder().build());
    }

    private static MockServerWebExchange clientRequest() {
        return MockServerWebExchange.from(MockServerHttpRequest.get(REQUEST_PATH)
            .header(HttpHeaders.AUTHORIZATION, "Bearer client-oidc-token")
            .build());
    }

    private static GatewayFilter mcpCredentialFilter() {
        return new McpCredentialFilterFactory(new McpProperties("https://idp.example.com", EXTERNAL_URL))
            .apply(new McpCredentialFilterFactory.Config());
    }

    private static GatewayFilter zoweFilter(boolean actorClaim, ZaasSchemeTransform transform) {
        ZoweFilterFactory.Config config = new ZoweFilterFactory.Config();
        config.setServiceId(SERVICE_ID);
        return new ZoweFilterFactory(transform, null, new YamlMessageService("/gateway-log-messages.yml"),
            new McpDelegationProperties(actorClaim)).apply(config);
    }

    private static ServerWebExchange runThrough(List<GatewayFilter> filters, ServerWebExchange exchange) {
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>(exchange);
        run(filters, 0, exchange, forwarded).block();
        return forwarded.get();
    }

    private static Mono<Void> run(List<GatewayFilter> filters, int index, ServerWebExchange exchange,
                                  AtomicReference<ServerWebExchange> forwarded) {
        if (index >= filters.size()) {
            forwarded.set(exchange);
            return Mono.empty();
        }
        return filters.get(index).filter(exchange, next -> run(filters, index + 1, next, forwarded));
    }

    private static ServerWebExchange mcpRouteExchange(boolean actorClaim, ZaasSchemeTransform transform) {
        return runThrough(List.of(mcpCredentialFilter(), zoweFilter(actorClaim, transform)), clientRequest());
    }

    private static Mono<AuthorizationResponse<ZaasTokenResponse>> zoweTokenResponse() {
        return Mono.just(new AuthorizationResponse<>(null, ZaasTokenResponse.builder()
            .cookieName(SecurityUtils.COOKIE_AUTH_NAME).token("minted-token").build()));
    }

    private static ArgumentCaptor<RequestCredentials> capturingCredentials(ZaasSchemeTransform transform) {
        ArgumentCaptor<RequestCredentials> captor = ArgumentCaptor.forClass(RequestCredentials.class);
        when(transform.zoweJwt(captor.capture(), any())).thenAnswer(invocation -> zoweTokenResponse());
        return captor;
    }

    @Test
    void givenSwitchOnAndMcpRoute_whenZoweSchemeRuns_thenCredentialsAskForTheActorClaim() {
        ZaasSchemeTransform transform = mock(ZaasSchemeTransform.class);
        ArgumentCaptor<RequestCredentials> captor = capturingCredentials(transform);

        mcpRouteExchange(true, transform);

        assertTrue(captor.getValue().isMcpRoute());
    }

    @Test
    void givenSwitchOnAndNonMcpRoute_whenZoweSchemeRuns_thenCredentialsDoNotAskForTheActorClaim() {
        ZaasSchemeTransform transform = mock(ZaasSchemeTransform.class);
        ArgumentCaptor<RequestCredentials> captor = capturingCredentials(transform);

        runThrough(List.of(zoweFilter(true, transform)), clientRequest());

        assertFalse(captor.getValue().isMcpRoute());
    }

    @Test
    void givenSwitchOffAndMcpRoute_whenZoweSchemeRuns_thenCredentialsDoNotAskForTheActorClaim() {
        ZaasSchemeTransform transform = mock(ZaasSchemeTransform.class);
        ArgumentCaptor<RequestCredentials> captor = capturingCredentials(transform);

        mcpRouteExchange(false, transform);

        assertFalse(captor.getValue().isMcpRoute());
    }

    @Test
    void givenMcpRoute_whenZoweJwtSchemeCallsZaas_thenTheRequestCarriesTheMcpMarker() {
        ServerWebExchange exchange = mcpRouteExchange(true, schemeTransform());

        assertEquals("Bearer minted-token", exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        assertEquals(1, zaasRequests.size());
        assertEquals("/zaas/scheme/zoweJwt", zaasRequests.get(0).get(":path"));
        assertEquals(McpDelegation.ROUTE_HEADER_VALUE, zaasRequests.get(0).get(McpDelegation.ROUTE_HEADER.toLowerCase()));
    }

    @Test
    void givenNonMcpRoute_whenZoweJwtSchemeCallsZaas_thenTheRequestHasNoMcpMarker() {
        ZaasSchemeTransformRest transform = schemeTransform();
        RequestCredentials credentials = RequestCredentials.builder().serviceId(SERVICE_ID)
            .addHeader(HttpHeaders.AUTHORIZATION, new String[]{"Bearer client-oidc-token"}).build();

        transform.zoweJwt(credentials, clientRequest()).block();

        assertEquals(1, zaasRequests.size());
        assertEquals("/zaas/scheme/zoweJwt", zaasRequests.get(0).get(":path"));
        assertNull(zaasRequests.get(0).get(McpDelegation.ROUTE_HEADER.toLowerCase()));
    }

    @Test
    void givenSwitchOffAndMcpRoute_whenZoweJwtSchemeCallsZaas_thenTheRequestHasNoMcpMarker() {
        mcpRouteExchange(false, schemeTransform());

        assertEquals(1, zaasRequests.size());
        assertNull(zaasRequests.get(0).get(McpDelegation.ROUTE_HEADER.toLowerCase()));
    }

    @Test
    void givenMcpRoute_whenPassticketSchemeCallsZaas_thenTheRequestHasNoMcpMarker() {
        RequestCredentials credentials = RequestCredentials.builder().serviceId(SERVICE_ID).applId("APPLID")
            .mcpRoute(true).build();

        schemeTransform().passticket(credentials, clientRequest()).block();

        assertEquals(1, zaasRequests.size());
        assertEquals("/zaas/scheme/ticket", zaasRequests.get(0).get(":path"));
        assertNull(zaasRequests.get(0).get(McpDelegation.ROUTE_HEADER.toLowerCase()),
            "only the zoweJwt scheme of an MCP route carries the MCP delegation marker");
    }

}
