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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.SslInfo;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.SecurityUtils;
import org.zowe.apiml.ticket.TicketResponse;
import org.zowe.apiml.zaas.ZaasTokenResponse;
import reactor.core.publisher.Mono;

import javax.security.auth.x500.X500Principal;
import java.security.cert.X509Certificate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves the D5 guarantee of MCP-enabled services: whatever the authentication scheme of the
 * service is, the request forwarded downstream carries neither the {@code Authorization} header
 * of the caller nor the authentication cookies of the caller. Only the credentials established
 * by the Gateway for the service (or no credential at all) reach the service.
 */
class McpNoTokenPassthroughTest {

    private static final String REQUEST_PATH = "/mcpservice/api/v1/tools";
    private static final String SERVICE_ID = "mcpservice";

    private static final String CLIENT_TOKEN = "client-oidc-token";
    private static final String CLIENT_ZOWE_JWT = "client-zowe-jwt";
    private static final String CLIENT_LTPA = "client-ltpa";
    private static final String CLIENT_PAT = "client-pat";
    private static final String NON_CREDENTIAL_COOKIE = "session-hint=keep";

    private static final String GATEWAY_TOKEN = "gateway-issued-token";

    private final MessageService messageService = new YamlMessageService("/gateway-log-messages.yml");

    private ZaasSchemeTransform zaasSchemeTransform;
    private GatewayFilterChain chain;

    @BeforeEach
    void setUp() {
        zaasSchemeTransform = mock(ZaasSchemeTransform.class);
        chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    private MockServerWebExchange clientRequest(SslInfo sslInfo) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get(REQUEST_PATH)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + CLIENT_TOKEN)
            .header(ApimlConstants.PAT_HEADER_NAME, CLIENT_PAT)
            .header(HttpHeaders.COOKIE, String.join("; ",
                SecurityUtils.COOKIE_AUTH_NAME + "=" + CLIENT_ZOWE_JWT,
                "jwtToken=" + CLIENT_ZOWE_JWT,
                "LtpaToken2=" + CLIENT_LTPA,
                ApimlConstants.PAT_COOKIE_AUTH_NAME + "=" + CLIENT_PAT,
                NON_CREDENTIAL_COOKIE
            ));
        if (sslInfo != null) {
            builder.sslInfo(sslInfo);
        }
        return MockServerWebExchange.from(builder.build());
    }

    private ServerHttpRequest runFilter(GatewayFilter filter, MockServerWebExchange exchange) {
        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());
        return captor.getValue().getRequest();
    }

    private static void assertNoClientCredentials(ServerHttpRequest request) {
        HttpHeaders headers = request.getHeaders();

        List<String> authorization = headers.getOrEmpty(HttpHeaders.AUTHORIZATION);
        assertTrue(authorization.stream().noneMatch(value -> value.contains(CLIENT_TOKEN)),
            "The client Authorization header was forwarded: " + authorization);
        assertTrue(headers.getOrEmpty(ApimlConstants.PAT_HEADER_NAME).isEmpty(),
            "The client personal access token was forwarded: " + headers.getOrEmpty(ApimlConstants.PAT_HEADER_NAME));

        List<String> cookies = headers.getOrEmpty(HttpHeaders.COOKIE);
        assertTrue(cookies.stream().noneMatch(value -> value.contains(CLIENT_ZOWE_JWT)),
            "The client authentication cookie was forwarded: " + cookies);
        assertTrue(cookies.stream().noneMatch(value -> value.contains(CLIENT_LTPA)),
            "The client LTPA cookie was forwarded: " + cookies);
        assertTrue(cookies.stream().noneMatch(value -> value.contains(CLIENT_PAT)),
            "The client personal access token cookie was forwarded: " + cookies);
        assertTrue(cookies.stream().anyMatch(value -> value.contains(NON_CREDENTIAL_COOKIE)),
            "A non-credential cookie must be kept: " + cookies);
    }

    private static AbstractAuthSchemeFactory.AuthorizationResponse<ZaasTokenResponse> tokenResponse(ZaasTokenResponse response) {
        return new AbstractAuthSchemeFactory.AuthorizationResponse<>(null, response);
    }

    @Nested
    class ZoweJwt {

        @Test
        void givenAuthSuccess_whenRequestIsForwarded_thenOnlyTheGatewayCredentialsReachTheService() {
            when(zaasSchemeTransform.zoweJwt(any(), any())).thenReturn(Mono.just(tokenResponse(
                ZaasTokenResponse.builder().cookieName(SecurityUtils.COOKIE_AUTH_NAME).token(GATEWAY_TOKEN).build()
            )));
            ZoweFilterFactory.Config config = new ZoweFilterFactory.Config();
            config.setServiceId(SERVICE_ID);

            ServerHttpRequest forwarded = runFilter(
                new ZoweFilterFactory(zaasSchemeTransform, null, messageService, McpDelegationProperties.defaults()).apply(config),
                clientRequest(null)
            );

            assertNoClientCredentials(forwarded);
            assertEquals("Bearer " + GATEWAY_TOKEN, forwarded.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            assertTrue(forwarded.getHeaders().getOrEmpty(HttpHeaders.COOKIE).stream()
                .anyMatch(value -> value.contains(SecurityUtils.COOKIE_AUTH_NAME + "=" + GATEWAY_TOKEN)));
        }

    }

    @Nested
    class SafIdt {

        @Test
        void givenAuthSuccess_whenRequestIsForwarded_thenNoClientCredentialReachesTheService() {
            when(zaasSchemeTransform.safIdt(any(), any())).thenReturn(Mono.just(tokenResponse(
                ZaasTokenResponse.builder().headerName(ApimlConstants.SAF_TOKEN_HEADER).token(GATEWAY_TOKEN).build()
            )));
            SafIdtFilterFactory.Config config = new SafIdtFilterFactory.Config();
            config.setServiceId(SERVICE_ID);
            config.setApplicationName("APPLID");

            ServerHttpRequest forwarded = runFilter(
                new SafIdtFilterFactory(zaasSchemeTransform, null, messageService).apply(config),
                clientRequest(null)
            );

            assertNoClientCredentials(forwarded);
            assertNull(forwarded.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            assertEquals(GATEWAY_TOKEN, forwarded.getHeaders().getFirst(ApimlConstants.SAF_TOKEN_HEADER));
        }

    }

    @Nested
    class Zosmf {

        @Test
        void givenAuthSuccess_whenRequestIsForwarded_thenOnlyTheGatewayCredentialsReachTheService() {
            when(zaasSchemeTransform.zosmf(any(), any())).thenReturn(Mono.just(tokenResponse(
                ZaasTokenResponse.builder().cookieName("jwtToken").token(GATEWAY_TOKEN).build()
            )));
            AbstractTokenFilterFactory.Config config = new AbstractTokenFilterFactory.Config();
            config.setServiceId(SERVICE_ID);

            ServerHttpRequest forwarded = runFilter(
                new ZosmfFilterFactory(zaasSchemeTransform, null, messageService).apply(config),
                clientRequest(null)
            );

            assertNoClientCredentials(forwarded);
            assertEquals("Bearer " + GATEWAY_TOKEN, forwarded.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            assertTrue(forwarded.getHeaders().getOrEmpty(HttpHeaders.COOKIE).stream()
                .anyMatch(value -> value.contains("jwtToken=" + GATEWAY_TOKEN)));
        }

    }

    @Nested
    class HttpBasicPassticket {

        @Test
        void givenAuthSuccess_whenRequestIsForwarded_thenOnlyThePassTicketReachesTheService() {
            when(zaasSchemeTransform.passticket(any(), any())).thenReturn(Mono.just(
                new AbstractAuthSchemeFactory.AuthorizationResponse<>(
                    null, TicketResponse.builder().userId("USER").ticket("PASSTICKET").build()
                )
            ));
            PassticketFilterFactory.Config config = new PassticketFilterFactory.Config();
            config.setServiceId(SERVICE_ID);
            config.setApplicationName("APPLID");

            ServerHttpRequest forwarded = runFilter(
                new PassticketFilterFactory(zaasSchemeTransform, null, messageService).apply(config),
                clientRequest(null)
            );

            assertNoClientCredentials(forwarded);
            String authorization = forwarded.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            assertNotNull(authorization);
            assertTrue(authorization.startsWith("Basic "), authorization);
            assertFalse(authorization.contains(CLIENT_TOKEN), authorization);
        }

    }

    @Nested
    class X509 {

        @Test
        void givenAuthSuccess_whenRequestIsForwarded_thenNoClientCredentialReachesTheService() throws Exception {
            X509Certificate certificate = mock(X509Certificate.class);
            when(certificate.getEncoded()).thenReturn(new byte[]{1, 2, 3});
            when(certificate.getSubjectX500Principal()).thenReturn(new X500Principal("CN=user, O=Zowe"));
            SslInfo sslInfo = mock(SslInfo.class);
            when(sslInfo.getPeerCertificates()).thenReturn(new X509Certificate[]{certificate});

            X509FilterFactory.Config config = new X509FilterFactory.Config();
            config.setHeaders(X509FilterFactory.COMMON_NAME);
            config.setStripClientCredentials(true);

            ServerHttpRequest forwarded = runFilter(
                new X509FilterFactory(messageService).apply(config),
                clientRequest(sslInfo)
            );

            assertNoClientCredentials(forwarded);
            assertNull(forwarded.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            assertEquals("user", forwarded.getHeaders().getFirst(X509FilterFactory.COMMON_NAME));
        }

        @Test
        void givenServiceWithoutMcp_whenAuthSuccess_thenClientCredentialsAreKept() throws Exception {
            X509Certificate certificate = mock(X509Certificate.class);
            when(certificate.getEncoded()).thenReturn(new byte[]{1, 2, 3});
            when(certificate.getSubjectX500Principal()).thenReturn(new X500Principal("CN=user, O=Zowe"));
            SslInfo sslInfo = mock(SslInfo.class);
            when(sslInfo.getPeerCertificates()).thenReturn(new X509Certificate[]{certificate});

            X509FilterFactory.Config config = new X509FilterFactory.Config();
            config.setHeaders(X509FilterFactory.COMMON_NAME);

            ServerHttpRequest forwarded = runFilter(
                new X509FilterFactory(messageService).apply(config),
                clientRequest(sslInfo)
            );

            assertEquals("Bearer " + CLIENT_TOKEN, forwarded.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            assertTrue(forwarded.getHeaders().getOrEmpty(HttpHeaders.COOKIE).stream()
                .anyMatch(value -> value.contains(CLIENT_ZOWE_JWT)));
            assertEquals("user", forwarded.getHeaders().getFirst(X509FilterFactory.COMMON_NAME));
        }

    }

}
