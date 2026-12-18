/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.filters.McpAuthFailureFilterFactory;
import org.zowe.apiml.gateway.filters.McpCredentialFilterFactory;
import org.zowe.apiml.gateway.filters.RequestCredentials;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.zowe.apiml.gateway.mcp.McpDelegationProperties;
import org.zowe.apiml.gateway.mcp.McpDelegationRoute;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.passticket.PassTicketException;
import org.zowe.apiml.passticket.PassTicketService;
import org.zowe.apiml.security.common.token.NoMainframeIdentityException;
import org.zowe.apiml.ticket.TicketResponse;
import org.zowe.apiml.zaas.ZaasTokenResponse;
import org.zowe.apiml.zaas.security.service.TokenCreationService;
import org.zowe.apiml.zaas.security.service.schema.source.AgentIdentity;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSource;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSourceService;
import org.zowe.apiml.zaas.security.service.schema.source.OIDCAuthSource;
import org.zowe.apiml.zaas.security.service.schema.source.OidcAgentIdentity;
import org.zowe.apiml.zaas.security.service.schema.source.ParsedTokenAuthSource;
import org.zowe.apiml.zaas.security.service.zosmf.ZosmfService;
import reactor.test.StepVerifier;

import javax.management.ServiceNotFoundException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.zowe.apiml.constants.ApimlConstants.AUTH_FAIL_HEADER;
import static org.zowe.apiml.zaas.security.service.schema.source.AuthSource.Origin.ZOWE;

class ZaasSchemeTransformApiTest {

    private AuthSourceService authSourceService;
    private PassTicketService passTicketService;
    private ZaasSchemeTransformApi transformApi;
    TokenCreationService tokenCreationService;
    ZosmfService zosmfService;
    RequestCredentials credentials;
    AuthSource authSource;
    private static MessageService messageService;

    @BeforeAll
    static void messageService() {
        messageService = YamlMessageServiceInstance.getInstance();
        messageService.loadMessages("/zaas-log-messages.yml");
    }

    private final String MISSING_AUTH_MSG = "ZWEAG160E No authentication provided in the request";
    private final String INVALID_AUTH_MSG = "ZWEAO402E The request has not been applied because it lacks valid authentication credentials.";

    @BeforeEach
    void setUp() {
        authSourceService = mock(AuthSourceService.class);
        when(authSourceService.isValid(any())).thenReturn(true);
        tokenCreationService = mock(TokenCreationService.class);
        zosmfService = mock(ZosmfService.class);
        passTicketService = mock(PassTicketService.class);
        credentials = mockCredentials();
        authSource = mock(AuthSource.class);
        transformApi = new ZaasSchemeTransformApi(
            authSourceService,
            passTicketService,
            zosmfService,
            tokenCreationService,
            messageService,
            new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(false))),
            McpDelegationProperties.defaults()
        );
    }


    @Test
    void allManagedSchemesDistinguishMissingMappingFromInvalidTokens() {
        String resource = "https://gateway.example/tools/api/v1/mcp";
        var source = new OIDCAuthSource("token");
        when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(source));
        when(authSourceService.isValid(source)).thenAnswer(invocation -> resource.equals(source.getMcpResource()));
        when(authSourceService.parse(source)).thenThrow(new NoMainframeIdentityException("unmapped", "token", true));

        for (String scheme : List.of("zoweJwt", "safIdt", "httpBasicPassTicket", "zosmf")) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/tools/api/v1/mcp").build());
            exchange.getAttributes().put(McpCredentialFilterFactory.RESOURCE_ATTRIBUTE, resource);
            var result = switch (scheme) {
                case "zoweJwt" -> transformApi.zoweJwt(credentials, exchange);
                case "safIdt" -> transformApi.safIdt(credentials, exchange);
                case "httpBasicPassTicket" -> transformApi.passticket(credentials, exchange);
                default -> transformApi.zosmf(credentials, exchange);
            };
            assertNull(result.block().getBody());
            assertEquals(Boolean.TRUE, exchange.getAttribute(McpAuthFailureFilterFactory.MISSING_MAPPING));
        }
        verifyNoInteractions(passTicketService, tokenCreationService, zosmfService);
    }

    @Nested
    class GivenPassticketScheme {
        @Nested
        class GivenValidAuth {

            @BeforeEach
            void setup() {

                var parsed = mock(AuthSource.Parsed.class);
                when(parsed.getUserId()).thenReturn("USER1");
                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(authSource));
                when(authSourceService.parse(authSource)).thenReturn(parsed);

            }

            @Test
            void thenReturnsExpectedTicket() throws PassTicketException {

                when(passTicketService.generate("USER1", "app1")).thenReturn("ticket123");

                StepVerifier.create(transformApi.passticket(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertNotNull(result);
                    TicketResponse response = result.getBody();
                    assertNotNull(response);
                    assertEquals("USER1", response.getUserId());
                    assertEquals("ticket123", response.getTicket());
                    assertEquals("app1", response.getApplicationName());
                }).verifyComplete();
            }

            @Test
            void whenTicketGenerationFails_writeErrorHeader() throws PassTicketException {

                when(passTicketService.generate("USER1", "app1")).thenThrow(new RuntimeException("boom"));

                StepVerifier.create(transformApi.passticket(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals(INVALID_AUTH_MSG, result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                }).verifyComplete();
            }
        }

        @Nested
        class GivenInvalidRequest {

            @Test
            void whenAuthSourceMissing_returnsMissingAuthError() {
                RequestCredentials credentials = mockCredentials();
                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.empty());

                StepVerifier.create(transformApi.passticket(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertNotNull(result);
                    assertNull(result.getBody());
                    assertTrue(result.getHeaders().header("x-zowe-error").isEmpty());
                }).verifyComplete();

            }


            @Test
            void whenAuthSourceInvalid_writeErrorHeader() throws PassTicketException {

                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(authSource));
                when(authSourceService.isValid(authSource)).thenReturn(false);

                StepVerifier.create(transformApi.passticket(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals(MISSING_AUTH_MSG, result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                    assertNull(result.getBody());
                }).verifyComplete();
            }

            @Test
            void whenApplicationNameIsMissing_inPassticket_thenReturnsError() {
                when(credentials.getApplId()).thenReturn(null);
                StepVerifier.create(transformApi.passticket(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals("ApplicationName not provided.", result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                    assertNull(result.getBody());
                }).verifyComplete();
            }

        }

    }

    @Nested
    class GivenSafIdtScheme {


        @Test
        void whenMissingAppId_returnsError() {
            when(credentials.getApplId()).thenReturn(null);

            StepVerifier.create(transformApi.safIdt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                assertEquals("ApplicationName not provided.", result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                assertNull(result.getBody());
            }).verifyComplete();
        }

        @Nested
        class GivenValidAuth {

            @BeforeEach
            void setup() {
                var parsed = mock(AuthSource.Parsed.class);
                when(parsed.getUserId()).thenReturn("USER1");
                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(authSource));
                when(authSourceService.parse(authSource)).thenReturn(parsed);

            }

            @Test
            void whenValidUser_returnsToken() throws PassTicketException {
                when(tokenCreationService.createSafIdTokenWithoutCredentials("USER1", "app1"))
                    .thenReturn("saf-idt");

                StepVerifier.create(transformApi.safIdt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertNotNull(result);
                    assertEquals("saf-idt", result.getBody().getToken());
                }).verifyComplete();
            }

            @Test
            void whenOidc_returnsDistributedId() throws PassTicketException {
                var parsed = mock(AuthSource.Parsed.class);
                when(parsed.getUserId()).thenReturn("USER1");
                var oidcAuthSource = mock(OIDCAuthSource.class);
                when(oidcAuthSource.getDistributedId()).thenReturn(Arrays.asList("USERD1", "USERD2"));
                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(oidcAuthSource));
                when(authSourceService.parse(oidcAuthSource)).thenReturn(parsed);

                when(tokenCreationService.createSafIdTokenWithoutCredentials("USER1", "app1"))
                    .thenReturn("saf-idt");

                StepVerifier.create(transformApi.safIdt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertNotNull(result);
                    assertEquals("saf-idt", result.getBody().getToken());
                    assertNotNull(result.getBody().getDistributedIds());
                    assertEquals(2, result.getBody().getDistributedIds().size());
                    assertEquals("USERD1", result.getBody().getDistributedIds().get(0));
                    assertEquals("USERD2", result.getBody().getDistributedIds().get(1));
                }).verifyComplete();
            }

            @Test
            void whenSafIdTokenCreationFails_returnsError() {
                when(tokenCreationService.createSafIdTokenWithoutCredentials("USER1", "app1"))
                    .thenThrow(new RuntimeException("Simulated SAF IDT failure"));

                StepVerifier.create(transformApi.safIdt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals("Simulated SAF IDT failure", result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                    assertNull(result.getBody());
                }).verifyComplete();
            }

        }

        @Nested
        class GivenInvalidRequest {

            @Test
            void whenAuthSourceInvalid_returnsError() {

                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(authSource));
                when(authSourceService.isValid(authSource)).thenReturn(false);

                StepVerifier.create(transformApi.safIdt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals(MISSING_AUTH_MSG, result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                    assertNull(result.getBody());
                }).verifyComplete();
            }

            @Test
            void whenApplicationNameIsMissing_inSafIdt_thenReturnsError() {
                RequestCredentials credentials = mockCredentialsWithAppId(" "); // blank

                StepVerifier.create(transformApi.safIdt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals("ApplicationName not provided.", result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                    assertNull(result.getBody());
                }).verifyComplete();

            }

        }
    }

    @Nested
    class GivenZoweJwtScheme {

        @Nested
        class GivenValidAuth {

            @BeforeEach
            void setup() {

                var parsed = mock(AuthSource.Parsed.class);
                when(parsed.getUserId()).thenReturn("USER1");
                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(authSource));
                when(authSourceService.parse(authSource)).thenReturn(parsed);

            }


            @Test
            void thenReturnsJwt() {

                when(authSourceService.getJWT(authSource)).thenReturn("jwt-token");

                StepVerifier.create(transformApi.zoweJwt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertNotNull(result);
                    ZaasTokenResponse response = result.getBody();
                    assertNotNull(response);
                    assertEquals("jwt-token", response.getToken());
                }).verifyComplete();
            }

            @Test
            void whenJwtRetrievalFails_returnsErrorResponse() {
                when(authSourceService.getJWT(authSource)).thenThrow(new RuntimeException("boom"));

                StepVerifier.create(transformApi.zoweJwt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals(INVALID_AUTH_MSG, result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                    assertNull(result.getBody());
                }).verifyComplete();
            }
        }

        @Test
        void whenMissingAuthSource_returnsError() {

            when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.empty());

            StepVerifier.create(transformApi.zoweJwt(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                assertEquals(MISSING_AUTH_MSG, result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                assertNull(result.getBody());
            }).verifyComplete();
        }


    }


    @Nested
    class GivenZosmfScheme {

        @Nested
        class GivenValidAuth {

            AuthSource.Parsed parsed;
            ZosmfService zosmfService;

            @BeforeEach
            public void setup() {

                parsed = mock(AuthSource.Parsed.class);
                zosmfService = mock(ZosmfService.class);

                when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(authSource));
                when(authSourceService.parse(authSource)).thenReturn(parsed);
                when(authSource.getRawSource()).thenReturn("raw".toCharArray());
                transformApi = new ZaasSchemeTransformApi(
                    authSourceService,
                    passTicketService,
                    zosmfService,
                    mock(TokenCreationService.class),
                    messageService,
                    new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(false))),
                    McpDelegationProperties.defaults()
                );

            }

            @Test
            void whenValidAuthSource_returnsTokenResponse() throws ServiceNotFoundException {

                ZaasTokenResponse mockResponse = ZaasTokenResponse.builder().token("zosmf-token").build();

                when(zosmfService.exchangeAuthenticationForZosmfToken(anyString(), eq(parsed)))
                    .thenReturn(mockResponse);

                StepVerifier.create(transformApi.zosmf(credentials, mock(ServerWebExchange.class))).assertNext(result -> {

                    assertNotNull(result);
                    assertEquals("zosmf-token", result.getBody().getToken());
                }).verifyComplete();
            }

            @Test
            void testZosmf_serviceThrowsException_returnsError() throws ServiceNotFoundException {

                when(zosmfService.exchangeAuthenticationForZosmfToken(any(), any()))
                    .thenThrow(new RuntimeException("Error returned from zosmf"));
                StepVerifier.create(transformApi.zosmf(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                    assertEquals("Error returned from zosmf", result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                    assertNull(result.getBody());
                }).verifyComplete();
            }
        }

        @Test
        void whenAuthSourceMissing_returnsMissingAuthError() {

            when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.empty());
            StepVerifier.create(transformApi.zosmf(credentials, mock(ServerWebExchange.class))).assertNext(result -> {
                assertEquals(MISSING_AUTH_MSG, result.getHeaders().header(AUTH_FAIL_HEADER).get(0));
                assertNull(result.getBody());
            }).verifyComplete();

        }


    }

    @Nested
    class Oidc {

        private static final String USER_ID = "myUserId";
        private static final String AGENT_ID = "mcp-agent-client";
        private static final List<String> DISTRIBUTED_IDS = Arrays.asList("userA", "userB");

        private AuthSourceService authSourceService = mock(AuthSourceService.class);
        private PassTicketService passTicketService = mock(PassTicketService.class);
        private ZosmfService zosmfService = mock(ZosmfService.class);
        private TokenCreationService tokenCreationService = mock(TokenCreationService.class);
        private MessageService messageService = mock(MessageService.class);

        private ZaasSchemeTransformApi transformApi = new ZaasSchemeTransformApi(
            authSourceService, passTicketService, zosmfService, tokenCreationService, messageService,
            new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true))),
            McpDelegationProperties.defaults()
        );

        @BeforeEach
        void setup() {
            var oidcAuthSource = mock(OIDCAuthSource.class);
            doReturn(DISTRIBUTED_IDS).when(oidcAuthSource).getDistributedId();
            doReturn("rawData").when(oidcAuthSource).getRawSource();
            doReturn(Optional.of(oidcAuthSource)).when(authSourceService).getAuthSourceFromRequest(any());
            var parsedAuthSource = new ParsedTokenAuthSource(USER_ID, new Date(), new Date(), ZOWE);
            doReturn(parsedAuthSource).when(authSourceService).parse(oidcAuthSource);
            doReturn(true).when(authSourceService).isValid(any());
        }

        @Test
        void giveOidcToken_whenPassticket_thenReturnUserIds() {
            var requestCredentials = RequestCredentials.builder().applId("APPLID").build();

            StepVerifier.create(transformApi.passticket(requestCredentials, mock(ServerWebExchange.class)))
                .assertNext(response -> {
                    assertSame(DISTRIBUTED_IDS, response.getBody().getDistributedIds());
                    assertSame(USER_ID, response.getBody().getUserId());
                }).verifyComplete();
        }

        @Test
        void giveOidcToken_whenSafIdt_thenReturnUserIds() {
            var requestCredentials = RequestCredentials.builder().applId("APPLID").build();

            StepVerifier.create(transformApi.safIdt(requestCredentials, mock(ServerWebExchange.class)))
                .assertNext(response -> {
                    assertSame(DISTRIBUTED_IDS, response.getBody().getDistributedIds());
                    assertSame(USER_ID, response.getBody().getUserId());
                }).verifyComplete();
        }

        @Test
        void giveOidcToken_whenZosmf_thenReturnUserIds() throws ServiceNotFoundException {
            var requestCredentials = RequestCredentials.builder().build();
            doReturn(ZaasTokenResponse.builder().distributedIds(DISTRIBUTED_IDS).userId(USER_ID).build()).when(zosmfService).exchangeAuthenticationForZosmfToken(any(), any());

            StepVerifier.create(transformApi.zosmf(requestCredentials, mock(ServerWebExchange.class)))
                .assertNext(response -> {
                    assertSame(DISTRIBUTED_IDS, response.getBody().getDistributedIds());
                    assertSame(USER_ID, response.getBody().getUserId());
                }).verifyComplete();
        }

        @Test
        void giveOidcToken_whenZoweJwt_thenReturnUserIds() {
            var requestCredentials = RequestCredentials.builder().build();

            StepVerifier.create(transformApi.zoweJwt(requestCredentials, mock(ServerWebExchange.class)))
                .assertNext(response -> {
                    assertSame(DISTRIBUTED_IDS, response.getBody().getDistributedIds());
                    assertSame(USER_ID, response.getBody().getUserId());
                }).verifyComplete();
        }

        @Test
        void giveOidcTokenWithClientId_whenZoweJwt_thenReturnAgentId() {
            var oidcAuthSource = oidcAuthSourceWithToken(oidcToken(Map.of("client_id", AGENT_ID)));

            StepVerifier.create(transformApi.zoweJwt(RequestCredentials.builder().build(), mock(ServerWebExchange.class)))
                .assertNext(response -> assertEquals(AGENT_ID, response.getBody().getAgentId()))
                .verifyComplete();
        }

        @Test
        void giveOidcTokenWithOnlyAzp_whenSafIdt_thenReturnAzpAsAgentId() {
            oidcAuthSourceWithToken(oidcToken(Map.of("azp", AGENT_ID)));
            doReturn("saf-idt").when(tokenCreationService).createSafIdTokenWithoutCredentials(any(), any());

            StepVerifier.create(transformApi.safIdt(RequestCredentials.builder().applId("APPLID").build(), mock(ServerWebExchange.class)))
                .assertNext(response -> assertEquals(AGENT_ID, response.getBody().getAgentId()))
                .verifyComplete();
        }

        @Test
        void giveOidcTokenWithoutClientClaims_whenPassticket_thenNoAgentId() {
            oidcAuthSourceWithToken(oidcToken(Map.of("scope", "openid")));

            StepVerifier.create(transformApi.passticket(RequestCredentials.builder().applId("APPLID").build(), mock(ServerWebExchange.class)))
                .assertNext(response -> assertNull(response.getBody().getAgentId()))
                .verifyComplete();
        }

        @Test
        void giveNonOidcCredential_whenZoweJwt_thenNoAgentId() {
            var nonOidcAuthSource = mock(AuthSource.class);
            doReturn(Optional.of(nonOidcAuthSource)).when(authSourceService).getAuthSourceFromRequest(any());
            doReturn(new ParsedTokenAuthSource(USER_ID, new Date(), new Date(), ZOWE)).when(authSourceService).parse(nonOidcAuthSource);
            doReturn(true).when(authSourceService).isValid(any());

            StepVerifier.create(transformApi.zoweJwt(RequestCredentials.builder().build(), mock(ServerWebExchange.class)))
                .assertNext(response -> assertNull(response.getBody().getAgentId()))
                .verifyComplete();
        }

        private OIDCAuthSource oidcAuthSourceWithToken(String token) {
            var oidcAuthSource = mock(OIDCAuthSource.class);
            doReturn(DISTRIBUTED_IDS).when(oidcAuthSource).getDistributedId();
            doReturn(token).when(oidcAuthSource).getRawSource();
            doReturn(Optional.of(oidcAuthSource)).when(authSourceService).getAuthSourceFromRequest(any());
            doReturn(new ParsedTokenAuthSource(USER_ID, new Date(), new Date(), ZOWE)).when(authSourceService).parse(oidcAuthSource);
            doReturn(true).when(authSourceService).isValid(any());
            return oidcAuthSource;
        }

        private String oidcToken(Map<String, Object> claims) {
            var encoder = Base64.getUrlEncoder().withoutPadding();
            String header = encoder.encodeToString("{\"typ\":\"JWT\",\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8));
            var payload = new StringBuilder("{\"sub\":\"user\",\"exp\":").append(Instant.now().plusSeconds(600).getEpochSecond());
            claims.forEach((name, value) -> payload.append(",\"").append(name).append("\":\"").append(value).append("\""));
            payload.append('}');
            return header + "." + encoder.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8)) + ".c2ln";
        }

    }

    private RequestCredentials mockCredentialsWithAppId(String appId) {
        RequestCredentials credentials = mock(RequestCredentials.class);
        when(credentials.getApplId()).thenReturn(appId);
        when(credentials.getRequestURI()).thenReturn("/dummy");
        when(credentials.getCookies()).thenReturn(Map.of());
        when(credentials.getHeaders()).thenReturn(Map.of());
        return credentials;
    }

    private RequestCredentials mockCredentials() {
        RequestCredentials credentials = mock(RequestCredentials.class);
        when(credentials.getApplId()).thenReturn("app1");
        when(credentials.getRequestURI()).thenReturn("/dummy");
        when(credentials.getCookies()).thenReturn(Map.of("JSESSIONID", "xyz"));
        when(credentials.getHeaders()).thenReturn(Map.of("authorization", new String[]{"Basic abc"}));
        return credentials;
    }


    @Nested
    class GivenMcpDelegation {

        private static final String AGENT_ID = "mcp-agent-client";

        private OIDCAuthSource oidcAuthSourceWithAgent() {
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            long now = System.currentTimeMillis() / 1000;
            String payload = "{\"sub\":\"testuser\",\"client_id\":\"" + AGENT_ID + "\",\"iss\":\"APIML\",\"iat\":"
                + now + ",\"exp\":" + (now + 600) + "}";
            String token = encoder.encodeToString("{\"typ\":\"JWT\",\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8))
                + "." + encoder.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".c2lnbmF0dXJl";
            return new OIDCAuthSource(token);
        }

        private ServerWebExchange mcpExchange(boolean marked) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/mcpservice/api/v1/mcp").build());
            if (marked) {
                McpDelegationRoute.mark(exchange);
            }
            return exchange;
        }

        private void stubParse(OIDCAuthSource authSource) {
            var parsed = mock(AuthSource.Parsed.class);
            when(parsed.getUserId()).thenReturn("USER1");
            when(authSourceService.getAuthSourceFromRequest(any())).thenReturn(Optional.of(authSource));
            when(authSourceService.parse(authSource)).thenReturn(parsed);
        }

        @Test
        void givenSwitchOnMcpRouteAndOidcAgent_whenZoweJwt_thenTokenIsRequestedWithTheActor() {
            transformApi = new ZaasSchemeTransformApi(authSourceService, passTicketService, zosmfService,
                tokenCreationService, messageService, new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true))), new McpDelegationProperties(true));
            var oidcAuthSource = oidcAuthSourceWithAgent();
            stubParse(oidcAuthSource);
            when(authSourceService.getJWT(oidcAuthSource, AGENT_ID)).thenReturn("delegated-token");

            StepVerifier.create(transformApi.zoweJwt(
                    RequestCredentials.builder().serviceId("mcpservice").mcpRoute(true).build(),
                    mcpExchange(true)))
                .assertNext(result -> {
                    assertEquals("delegated-token", result.getBody().getToken());
                    assertEquals(AGENT_ID, result.getBody().getAgentId());
                    verify(authSourceService).getJWT(oidcAuthSource, AGENT_ID);
                    verify(authSourceService, never()).getJWT(oidcAuthSource);
                })
                .verifyComplete();
        }

        @Test
        void givenSwitchOffMcpRoute_whenZoweJwt_thenTokenIsRequestedWithoutActor() {
            transformApi = new ZaasSchemeTransformApi(authSourceService, passTicketService, zosmfService,
                tokenCreationService, messageService, new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true))), McpDelegationProperties.defaults());
            var oidcAuthSource = oidcAuthSourceWithAgent();
            stubParse(oidcAuthSource);
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn("plain-token");

            StepVerifier.create(transformApi.zoweJwt(
                    RequestCredentials.builder().serviceId("mcpservice").mcpRoute(true).build(),
                    mcpExchange(true)))
                .assertNext(result -> {
                    assertEquals("plain-token", result.getBody().getToken());
                    verify(authSourceService, never()).getJWT(any(), any());
                })
                .verifyComplete();
        }

        @Test
        void givenSwitchOnNonMcpRoute_whenZoweJwt_thenTokenIsRequestedWithoutActor() {
            transformApi = new ZaasSchemeTransformApi(authSourceService, passTicketService, zosmfService,
                tokenCreationService, messageService, new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true))), new McpDelegationProperties(true));
            var oidcAuthSource = oidcAuthSourceWithAgent();
            stubParse(oidcAuthSource);
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn("plain-token");

            StepVerifier.create(transformApi.zoweJwt(
                    RequestCredentials.builder().serviceId("mcpservice").build(),
                    mcpExchange(false)))
                .assertNext(result -> {
                    assertEquals("plain-token", result.getBody().getToken());
                    verify(authSourceService, never()).getJWT(any(), any());
                })
                .verifyComplete();
        }

    }

}
