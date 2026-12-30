/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.zaas;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Mock;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.passticket.*;
import org.zowe.apiml.security.common.token.NoMainframeIdentityException;
import org.zowe.apiml.security.common.token.TokenExpireException;
import org.zowe.apiml.security.common.token.TokenNotValidException;
import org.zowe.apiml.zaas.ZaasTokenResponse;
import org.zowe.apiml.zaas.security.service.TokenCreationService;
import org.zowe.apiml.zaas.security.service.saf.SafIdtException;
import org.zowe.apiml.zaas.security.service.schema.source.*;
import org.zowe.apiml.zaas.security.service.zosmf.ZosmfService;
import org.zowe.apiml.mcp.McpDelegation;

import javax.management.ServiceNotFoundException;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Date;
import java.util.Map;

import static org.apache.http.HttpStatus.*;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.zowe.apiml.zaas.zaas.ExtractAuthSourceFilter.AUTH_SOURCE_ATTR;
import static org.zowe.apiml.zaas.zaas.ExtractAuthSourceFilter.AUTH_SOURCE_PARSED_ATTR;

@ExtendWith(MockitoExtension.class)
class SchemeControllerTest {

    @Mock
    private AuthSourceService authSourceService;

    @Mock
    private PassTicketService passTicketService;

    @Mock
    private ZosmfService zosmfService;

    @Mock
    private TokenCreationService tokenCreationService;

    private MockMvc mockMvc;
    private JSONObject ticketBody;
    private AuthSource authSource;
    private AuthSource.Parsed authParsedSource;

    private static final String PASSTICKET_URL = "/zaas/scheme/ticket";
    private static final String ZOSMF_TOKEN_URL = "/zaas/scheme/zosmf";
    private static final String ZOWE_TOKEN_URL = "/zaas/scheme/zoweJwt";
    private static final String SAFIDT_URL = "/zaas/scheme/safIdt";

    private static final String USER = "test_user";
    private static final String PASSTICKET = "test_passticket";
    private static final String APPLID = "test_applid";
    private static final String JWT_TOKEN = "jwt_test_token";
    private static final String SAFIDT = "saf_id_token";

    @BeforeEach
    void setUp() throws JSONException {
        SchemeController zaasController = new SchemeController(authSourceService, passTicketService, zosmfService, tokenCreationService,
            new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true))), McpDelegationProperties.defaults());
        MessageService messageService = new YamlMessageService("/zaas-messages.yml");
        mockMvc = MockMvcBuilders.standaloneSetup(zaasController).setControllerAdvice(new ZaasExceptionHandler(messageService)).build();
        ticketBody = new JSONObject()
            .put("applicationName", APPLID);
    }

    @Nested
    class GivenAuthenticated {

        @BeforeEach
        void setUp() {
            authSource = new JwtAuthSource(JWT_TOKEN);
            authParsedSource = new ParsedTokenAuthSource(USER, new Date(111), new Date(222), AuthSource.Origin.ZOSMF);
        }

        @Test
        void whenRequestZosmfToken_thenResponseOK() throws Exception {
            when(zosmfService.exchangeAuthenticationForZosmfToken(JWT_TOKEN, authParsedSource))
                .thenReturn(ZaasTokenResponse.builder().cookieName(ZosmfService.TokenType.JWT.getCookieName()).token(JWT_TOKEN).build());

            mockMvc.perform(post(ZOSMF_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, authSource)
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.cookieName", is(ZosmfService.TokenType.JWT.getCookieName())))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)));
        }

        @Test
        void whenRequestZoweJwtToken_thenResponseOK() throws Exception {
            when(authSourceService.getJWT(authSource)).thenReturn(JWT_TOKEN);

            mockMvc.perform(post(ZOWE_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, authSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)));
        }

        @Test
        void whenRequestZoweJwtTokenWithMappedUser_thenUserIdIsReturned() throws Exception {
            when(authSourceService.getJWT(authSource)).thenReturn(JWT_TOKEN);

            mockMvc.perform(post(ZOWE_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, authSource)
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)))
                .andExpect(jsonPath("$.userId", is(USER)));
        }

        @Test
        void whenRequestPassticketAndApplNameProvided_thenPassTicketInResponse() throws Exception {
            when(passTicketService.generate(USER, APPLID)).thenReturn(PASSTICKET);

            mockMvc.perform(post(PASSTICKET_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.ticket", is(PASSTICKET)))
                .andExpect(jsonPath("$.userId", is(USER)))
                .andExpect(jsonPath("$.applicationName", is(APPLID)));
        }

        @Test
        void whenRequestPassticketAndNoApplNameProvided_thenBadRequest() throws Exception {
            ticketBody.put("applicationName", "");
            when(passTicketService.generate(authParsedSource.getUserId(), "")).thenThrow(new ApplicationNameNotProvidedException());

            mockMvc.perform(post(PASSTICKET_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_BAD_REQUEST))
                .andExpect(jsonPath("$.messages", hasSize(1)))
                .andExpect(jsonPath("$.messages[0].messageType").value("ERROR"))
                .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAG140E"))
                .andExpect(jsonPath("$.messages[0].messageContent", is("The 'applicationName' parameter name is missing.")));
        }

        @Test
        void givenIncorrectMethod_whenRequestPassticket_thenBadRequest() throws Exception {
            ticketBody.put("applicationName", "");

            mockMvc.perform(get(PASSTICKET_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_METHOD_NOT_ALLOWED))
                .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAO405E"))
                .andExpect(jsonPath("$.messages[0].messageContent", is("The request method has been disabled and cannot be used for the requested resource.")));
        }

        @Test
        void givenIncorrectMediaType_whenRequestPassticket_thenUnsupportedMedia() throws Exception {
            ticketBody.put("applicationName", "DUMMY");

            mockMvc.perform(post(PASSTICKET_URL)
                    .contentType(MediaType.TEXT_XML)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_UNSUPPORTED_MEDIA_TYPE))
                .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAO415E"))
                .andExpect(jsonPath("$.messages[0].messageContent", is("The media format of the requested data is not supported by the service, so the service has rejected the request.")));
        }

        @Test
        void givenInvalidPath_whenRequestPassticket_thenNotFound() throws Exception {
            ticketBody.put("applicationName", "");

            mockMvc.perform(post("/unknown/url")
                    .contentType(MediaType.TEXT_XML)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_NOT_FOUND))
                .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAO404E"))
                .andExpect(jsonPath("$.messages[0].messageContent", is("The service can not find the requested resource.")));
        }

        @Test
        void givenMissingRequestAttribute_whenRequestPassticket_thenInternalError() throws Exception {
            ticketBody.put("applicationName", "");

            mockMvc.perform(post(PASSTICKET_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString().getBytes()))
                .andExpect(status().is(SC_INTERNAL_SERVER_ERROR))
                .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAO500E"))
                .andExpect(jsonPath("$.messages[0].messageContent", is("The service has encountered a situation it doesn't know how to handle. Please contact support for further assistance. More details are available in the log under the provided message instance ID")));

        }

        @Test
        void whenRequestPassticketAndNoUsername_thenInternalServerError() throws Exception {
            ticketBody.put("applicationName", APPLID);
            when(passTicketService.generate(null, APPLID)).thenThrow(new UsernameNotProvidedException());

            mockMvc.perform(post(PASSTICKET_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource)
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, new ParsedTokenAuthSource(null, new Date(111), new Date(222), AuthSource.Origin.ZOSMF)))
                .andExpect(status().is(SC_INTERNAL_SERVER_ERROR))
                .andExpect(jsonPath("$.messages", hasSize(1)))
                .andExpect(jsonPath("$.messages[0].messageType").value("ERROR"))
                .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAG141E"))
                .andExpect(jsonPath("$.messages[0].messageContent", is("The generation of the PassTicket failed. Reason: Username not provided")));
        }

        @Test
        void whenRequestSafIdtAndApplNameProvided_thenResponseOk() throws Exception {
            when(tokenCreationService.createSafIdTokenWithoutCredentials(USER, APPLID)).thenReturn(SAFIDT);
            mockMvc.perform(post(SAFIDT_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(SAFIDT)))
                .andExpect(jsonPath("$.userId", is(USER)));
        }

        @Test
        void whenRequestSafIdtAndNoApplNameProvided_thenBadRequest() throws Exception {
            when(tokenCreationService.createSafIdTokenWithoutCredentials(USER, "")).thenThrow(new ApplicationNameNotProvidedException());
            ticketBody.put("applicationName", "");

            mockMvc.perform(post(SAFIDT_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_BAD_REQUEST))
                .andExpect(jsonPath("$.messages", hasSize(1)))
                .andExpect(jsonPath("$.messages[0].messageType").value("ERROR"))
                .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAG140E"))
                .andExpect(jsonPath("$.messages[0].messageContent", is("The 'applicationName' parameter name is missing.")));
        }

        @Nested
        class WhenExceptionOccurs {

            @Test
            void whenRequestingPassticket_thenInternalServerError() throws Exception {
                when(passTicketService.generate(USER, APPLID)).thenThrow(new IRRPassTicketGenerationException(8, 8, 8));

                mockMvc.perform(post(PASSTICKET_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ticketBody.toString())
                        .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                    .andExpect(status().is(SC_INTERNAL_SERVER_ERROR))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageType").value("ERROR"))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAG141E"))
                    .andExpect(jsonPath("$.messages[0].messageContent", is("The generation of the PassTicket failed. Reason: An internal error was encountered.")));
            }

            @Test
            void whenRequestingZosmfTokens_thenServiceUnavailable() throws Exception {
                String expectedMessage = "Unable to obtain a token from z/OSMF service.";
                when(zosmfService.exchangeAuthenticationForZosmfToken(JWT_TOKEN, authParsedSource))
                    .thenThrow(new ServiceNotFoundException(expectedMessage));

                mockMvc.perform(post(ZOSMF_TOKEN_URL)
                        .requestAttr(AUTH_SOURCE_ATTR, authSource)
                        .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                    .andExpect(status().is(SC_SERVICE_UNAVAILABLE))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAZ601W"))
                    .andExpect(jsonPath("$.messages[0].messageContent", containsString(expectedMessage)));
            }

            @Test
            void whenRequestingZoweTokensAndTokenNotValidException_thenUnauthorized() throws Exception {
                when(authSourceService.getJWT(authSource))
                    .thenThrow(new TokenNotValidException("token_not_valid"));

                mockMvc.perform(post(ZOWE_TOKEN_URL)
                        .requestAttr(AUTH_SOURCE_ATTR, authSource))
                    .andExpect(status().is(SC_UNAUTHORIZED))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAO402E"))
                    .andExpect(jsonPath("$.messages[0].messageContent", is("The request has not been applied because it lacks valid authentication credentials.")));
            }

            @Test
            void whenRequestingZoweTokensAndTokenExpireException_thenUnauthorized() throws Exception {
                when(authSourceService.getJWT(authSource))
                    .thenThrow(new TokenExpireException("token_expired"));

                mockMvc.perform(post(ZOWE_TOKEN_URL)
                        .requestAttr(AUTH_SOURCE_ATTR, authSource))
                    .andExpect(status().is(SC_UNAUTHORIZED))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAG103E"))
                    .andExpect(jsonPath("$.messages[0].messageContent", is("The token has expired")));
            }

            @Test
            void whenRequestingZoweTokensAndUserMissingMapping_thenOkWithTokenInHeader() throws Exception {
                authSource = new OIDCAuthSource(JWT_TOKEN);
                when(authSourceService.getJWT(authSource))
                    .thenThrow(new NoMainframeIdentityException("No user mapping", null, true));

                mockMvc.perform(post(ZOWE_TOKEN_URL)
                        .requestAttr(AUTH_SOURCE_ATTR, authSource))
                    .andExpect(status().is(SC_OK))
                    .andExpect(jsonPath("$.token", is(JWT_TOKEN)))
                    .andExpect(jsonPath("$.headerName", is(ApimlConstants.HEADER_OIDC_TOKEN)));

            }

            @Test
            void whenRequestingZoweTokensAndUserMissingMappingAndTokenIsInvalid_thenUnauthorized() throws Exception {
                authSource = new OIDCAuthSource(JWT_TOKEN);
                when(authSourceService.getJWT(authSource))
                    .thenThrow(new NoMainframeIdentityException("No user mapping", null, false));

                mockMvc.perform(post(ZOWE_TOKEN_URL)
                        .requestAttr(AUTH_SOURCE_ATTR, authSource))
                    .andExpect(status().is(SC_UNAUTHORIZED));
            }

            @Test
            void whenRequestingZoweTokensAndAuthSchemeException_thenUnauthorized() throws Exception {
                when(authSourceService.getJWT(authSource))
                    .thenThrow(new AuthSchemeException("No mainframe identity found."));

                mockMvc.perform(post(ZOWE_TOKEN_URL)
                        .requestAttr(AUTH_SOURCE_ATTR, authSource))
                    .andExpect(status().is(SC_UNAUTHORIZED))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAO402E"))
                    .andExpect(jsonPath("$.messages[0].messageContent", is("The request has not been applied because it lacks valid authentication credentials.")));
            }

            @Test
            void whenRequestingZoweTokensAndIllegalStateException_thenInternalServerError() throws Exception {
                String expectedMessage = "The z/OSMF is not configured.";
                when(authSourceService.getJWT(authSource))
                    .thenThrow(new IllegalStateException(expectedMessage));

                mockMvc.perform(post(ZOWE_TOKEN_URL)
                        .requestAttr(AUTH_SOURCE_ATTR, authSource))
                    .andExpect(status().is(SC_INTERNAL_SERVER_ERROR))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAZ600W"))
                    .andExpect(jsonPath("$.messages[0].messageContent", containsString(expectedMessage)));
            }

            @Test
            void whenRequestingSafIdtAndPassticketException_thenInternalServerError() throws Exception {
                when(tokenCreationService.createSafIdTokenWithoutCredentials(USER, APPLID)).thenThrow(new IRRPassTicketGenerationException(8, 8, 8));

                mockMvc.perform(post(SAFIDT_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ticketBody.toString())
                        .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                    .andExpect(status().is(SC_INTERNAL_SERVER_ERROR))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageType").value("ERROR"))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAG141E"))
                    .andExpect(jsonPath("$.messages[0].messageContent", is("The generation of the PassTicket failed. Reason: An internal error was encountered.")));
            }

            @Test
            void whenRequestingSafIdtAndSafIdtException_thenInternalServerError() throws Exception {
                when(tokenCreationService.createSafIdTokenWithoutCredentials(USER, APPLID)).thenThrow(new SafIdtException("Test exception message."));

                mockMvc.perform(post(SAFIDT_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ticketBody.toString())
                        .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                    .andExpect(status().is(SC_INTERNAL_SERVER_ERROR))
                    .andExpect(jsonPath("$.messages", hasSize(1)))
                    .andExpect(jsonPath("$.messages[0].messageType").value("ERROR"))
                    .andExpect(jsonPath("$.messages[0].messageNumber").value("ZWEAG150E"))
                    .andExpect(jsonPath("$.messages[0].messageContent", is("SAF IDT generation failed. Reason: Test exception message.")));
            }
        }
    }

    @Nested
    class GivenOidcAccessToken {

        private static final String AGENT_ID = "mcp-agent-client";

        @Test
        void disabledMcpOmitsAgentIdAndStillIssuesJwt() throws Exception {
            var controller = new SchemeController(authSourceService, passTicketService, zosmfService, tokenCreationService,
                new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(false))), McpDelegationProperties.defaults());
            var source = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("client_id", AGENT_ID)));
            when(authSourceService.getJWT(source)).thenReturn(JWT_TOKEN);

            MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post(ZOWE_TOKEN_URL).requestAttr(AUTH_SOURCE_ATTR, source))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)))
                .andExpect(jsonPath("$.agentId").doesNotExist());
        }

        @Test
        void givenClientId_whenRequestZoweJwt_thenAgentIdIsReturned() throws Exception {
            var oidcAuthSource = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("client_id", AGENT_ID, "azp", "other-party")));
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn(JWT_TOKEN);

            mockMvc.perform(post(ZOWE_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));
        }

        @Test
        void givenOnlyAzp_whenRequestZoweJwt_thenAzpIsReturnedAsAgentId() throws Exception {
            var oidcAuthSource = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("azp", AGENT_ID)));
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn(JWT_TOKEN);

            mockMvc.perform(post(ZOWE_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));
        }

        @Test
        void givenOidcTokenWithoutClientClaims_whenRequestZoweJwt_thenNoAgentIdIsReturned() throws Exception {
            var oidcAuthSource = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("scope", "openid")));
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn(JWT_TOKEN);

            mockMvc.perform(post(ZOWE_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.agentId").doesNotExist());
        }

        @Test
        void givenNonOidcCredential_whenRequestZoweJwt_thenNoAgentIdIsReturned() throws Exception {
            authSource = new JwtAuthSource(JWT_TOKEN);
            when(authSourceService.getJWT(authSource)).thenReturn(JWT_TOKEN);

            mockMvc.perform(post(ZOWE_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, authSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.agentId").doesNotExist());
        }

        @Test
        void whenRequestZosmfToken_thenAgentIdIsReturned() throws Exception {
            var oidcAuthSource = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("client_id", AGENT_ID)));
            authParsedSource = new ParsedTokenAuthSource(USER, new Date(111), new Date(222), AuthSource.Origin.OIDC);
            when(zosmfService.exchangeAuthenticationForZosmfToken(oidcAuthSource.getRawSource().toString(), authParsedSource))
                .thenReturn(ZaasTokenResponse.builder().cookieName("jwtToken").token(JWT_TOKEN).build());

            mockMvc.perform(post(ZOSMF_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource)
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));
        }

        @Test
        void whenRequestPassticket_thenAgentIdIsReturned() throws Exception {
            var oidcAuthSource = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("client_id", AGENT_ID)));
            authParsedSource = new ParsedTokenAuthSource(USER, new Date(111), new Date(222), AuthSource.Origin.OIDC);
            when(passTicketService.generate(USER, APPLID)).thenReturn(PASSTICKET);

            mockMvc.perform(post(PASSTICKET_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource)
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));
        }

        @Test
        void whenRequestSafIdt_thenAgentIdIsReturned() throws Exception {
            var oidcAuthSource = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("client_id", AGENT_ID)));
            authParsedSource = new ParsedTokenAuthSource(USER, new Date(111), new Date(222), AuthSource.Origin.OIDC);
            when(tokenCreationService.createSafIdTokenWithoutCredentials(USER, APPLID)).thenReturn(SAFIDT);

            mockMvc.perform(post(SAFIDT_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ticketBody.toString())
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource)
                    .requestAttr(AUTH_SOURCE_PARSED_ATTR, authParsedSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));
        }

    }


    @Nested
    class GivenMcpDelegation {

        private static final String AGENT_ID = "mcp-agent-client";
        private static final String TOKEN_WITH_ACTOR = "jwt-with-actor";
        private static final String CLIENT_CERTIFICATE_ATTRIBUTE = "jakarta.servlet.request.X509Certificate";

        private MockMvc mockMvcWithDelegation(boolean actorClaim) {
            SchemeController zaasController = new SchemeController(authSourceService, passTicketService, zosmfService,
                tokenCreationService, new AgentIdentity(new OidcAgentIdentity(new McpFeatureProperties(true))),
                new McpDelegationProperties(actorClaim));
            MessageService messageService = new YamlMessageService("/zaas-messages.yml");
            return MockMvcBuilders.standaloneSetup(zaasController)
                .setControllerAdvice(new ZaasExceptionHandler(messageService))
                .build();
        }

        private OIDCAuthSource oidcAuthSourceWithAgent() {
            return new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("client_id", AGENT_ID, "sub", "testuser")));
        }

        @Test
        void givenSwitchOnMarkedOverCertificateAndOidcAgent_whenRequestZoweJwt_thenTokenIsRequestedWithTheActor() throws Exception {
            OIDCAuthSource oidcAuthSource = oidcAuthSourceWithAgent();
            when(authSourceService.getJWT(oidcAuthSource, AGENT_ID)).thenReturn(TOKEN_WITH_ACTOR);

            mockMvcWithDelegation(true).perform(post(ZOWE_TOKEN_URL)
                    .header(McpDelegation.ROUTE_HEADER, McpDelegation.ROUTE_HEADER_VALUE)
                    .requestAttr(CLIENT_CERTIFICATE_ATTRIBUTE, new X509Certificate[]{mock(X509Certificate.class)})
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(TOKEN_WITH_ACTOR)))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));

            verify(authSourceService).getJWT(oidcAuthSource, AGENT_ID);
            verify(authSourceService, never()).getJWT(oidcAuthSource);
        }

        @Test
        void givenSwitchOnMarkerWithoutClientCertificate_whenRequestZoweJwt_thenTheSpoofedMarkerIsIgnored() throws Exception {
            OIDCAuthSource oidcAuthSource = oidcAuthSourceWithAgent();
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn(JWT_TOKEN);

            mockMvcWithDelegation(true).perform(post(ZOWE_TOKEN_URL)
                    .header(McpDelegation.ROUTE_HEADER, McpDelegation.ROUTE_HEADER_VALUE)
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)));

            verify(authSourceService).getJWT(oidcAuthSource);
            verify(authSourceService, never()).getJWT(any(), any());
        }

        @Test
        void givenSwitchOnMarkerWithoutValue_whenRequestZoweJwtOverCertificate_thenTokenIsUnchanged() throws Exception {
            OIDCAuthSource oidcAuthSource = oidcAuthSourceWithAgent();
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn(JWT_TOKEN);

            mockMvcWithDelegation(true).perform(post(ZOWE_TOKEN_URL)
                    .header(McpDelegation.ROUTE_HEADER, "false")
                    .requestAttr(CLIENT_CERTIFICATE_ATTRIBUTE, new X509Certificate[]{mock(X509Certificate.class)})
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)));

            verify(authSourceService, never()).getJWT(any(), any());
        }

        @Test
        void givenSwitchOffMarkedOverCertificate_whenRequestZoweJwt_thenTokenIsUnchanged() throws Exception {
            OIDCAuthSource oidcAuthSource = oidcAuthSourceWithAgent();
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn(JWT_TOKEN);

            mockMvcWithDelegation(false).perform(post(ZOWE_TOKEN_URL)
                    .header(McpDelegation.ROUTE_HEADER, McpDelegation.ROUTE_HEADER_VALUE)
                    .requestAttr(CLIENT_CERTIFICATE_ATTRIBUTE, new X509Certificate[]{mock(X509Certificate.class)})
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)));

            verify(authSourceService, never()).getJWT(any(), any());
        }

        @Test
        void givenSwitchOnMarkedOverCertificateAndOidcWithoutAgent_whenRequestZoweJwt_thenTokenIsUnchanged() throws Exception {
            OIDCAuthSource oidcAuthSource = new OIDCAuthSource(OidcTokenTestUtils.token(Map.of("scope", "openid")));
            when(authSourceService.getJWT(oidcAuthSource)).thenReturn(JWT_TOKEN);

            mockMvcWithDelegation(true).perform(post(ZOWE_TOKEN_URL)
                    .header(McpDelegation.ROUTE_HEADER, McpDelegation.ROUTE_HEADER_VALUE)
                    .requestAttr(CLIENT_CERTIFICATE_ATTRIBUTE, new X509Certificate[]{mock(X509Certificate.class)})
                    .requestAttr(AUTH_SOURCE_ATTR, oidcAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)))
                .andExpect(jsonPath("$.agentId").doesNotExist());

            verify(authSourceService, never()).getJWT(any(), any());
        }

        private String delegationZoweJwt(String actor) {
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            long now = System.currentTimeMillis() / 1000;
            String payload = "{\"sub\":\"testuser\",\"iss\":\"APIML\",\"iat\":" + now + ",\"exp\":" + (now + 600)
                + ",\"act\":{\"sub\":\"" + actor + "\"}}";
            return encoder.encodeToString("{\"typ\":\"JWT\",\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8))
                + "." + encoder.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".c2lnbmF0dXJl";
        }

        @Test
        void givenSwitchOnMarkedOverCertificateAndZoweJwtWithActor_whenRequestZoweJwt_thenTokenWithItsActorIsKept() throws Exception {
            String delegationToken = delegationZoweJwt(AGENT_ID);
            JwtAuthSource jwtAuthSource = new JwtAuthSource(delegationToken);
            when(authSourceService.getJWT(jwtAuthSource, AGENT_ID)).thenReturn(delegationToken);

            mockMvcWithDelegation(true).perform(post(ZOWE_TOKEN_URL)
                    .header(McpDelegation.ROUTE_HEADER, McpDelegation.ROUTE_HEADER_VALUE)
                    .requestAttr(CLIENT_CERTIFICATE_ATTRIBUTE, new X509Certificate[]{mock(X509Certificate.class)})
                    .requestAttr(AUTH_SOURCE_ATTR, jwtAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(delegationToken)))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));

            verify(authSourceService).getJWT(jwtAuthSource, AGENT_ID);
        }

        @Test
        void givenSwitchOffAndZoweJwtWithActor_whenRequestZoweJwt_thenActorIsStillTheAgentIdentity() throws Exception {
            String delegationToken = delegationZoweJwt(AGENT_ID);
            JwtAuthSource jwtAuthSource = new JwtAuthSource(delegationToken);
            when(authSourceService.getJWT(jwtAuthSource)).thenReturn(delegationToken);

            mockMvcWithDelegation(false).perform(post(ZOWE_TOKEN_URL)
                    .requestAttr(AUTH_SOURCE_ATTR, jwtAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(delegationToken)))
                .andExpect(jsonPath("$.agentId").value(AGENT_ID));

            verify(authSourceService).getJWT(jwtAuthSource);
            verify(authSourceService, never()).getJWT(any(), any());
        }

        @Test
        void givenSwitchOnMarkedOverCertificateAndPlainZoweJwt_whenRequestZoweJwt_thenTokenIsUnchanged() throws Exception {
            JwtAuthSource jwtAuthSource = new JwtAuthSource(JWT_TOKEN);
            when(authSourceService.getJWT(jwtAuthSource)).thenReturn(JWT_TOKEN);

            mockMvcWithDelegation(true).perform(post(ZOWE_TOKEN_URL)
                    .header(McpDelegation.ROUTE_HEADER, McpDelegation.ROUTE_HEADER_VALUE)
                    .requestAttr(CLIENT_CERTIFICATE_ATTRIBUTE, new X509Certificate[]{mock(X509Certificate.class)})
                    .requestAttr(AUTH_SOURCE_ATTR, jwtAuthSource))
                .andExpect(status().is(SC_OK))
                .andExpect(jsonPath("$.token", is(JWT_TOKEN)))
                .andExpect(jsonPath("$.agentId").doesNotExist());

            verify(authSourceService, never()).getJWT(any(), any());
        }
    }

}
