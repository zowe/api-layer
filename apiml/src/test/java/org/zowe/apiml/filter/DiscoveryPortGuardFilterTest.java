/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.core.MessageType;
import org.zowe.apiml.message.template.MessageTemplate;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * The filter guards the internal discovery connector before the security chains see the request: a path the
 * connector does not serve is refused on the port the request arrived on, whatever the chains are ordered
 * like. See {@code DiscoveryPortLockdownTest} for the same policy at the security chain level and over HTTP.
 */
@ExtendWith(MockitoExtension.class)
class DiscoveryPortGuardFilterTest {

    private static final int DISCOVERY_PORT = 10011;

    private static final int GATEWAY_PORT = 10010;

    @Mock
    private MessageService messageService;

    @Mock
    private FilterChain chain;

    private DiscoveryPortGuardFilter filter;

    @BeforeEach
    void setUp() throws IOException, ServletException {
        lenient().when(messageService.createMessage(any(), any(Object[].class))).thenReturn(Message.of(
            "org.zowe.apiml.security.forbidden",
            new MessageTemplate("org.zowe.apiml.security.forbidden", "ZWEAT403", MessageType.ERROR,
                "The user is not authorized to the target resource: %s"),
            new Object[]{"path"}
        ));
        lenient().doNothing().when(chain).doFilter(any(), any());

        filter = new DiscoveryPortGuardFilter(messageService);
        ReflectionTestUtils.setField(filter, "discoveryPort", DISCOVERY_PORT);
    }

    private MockHttpServletRequest request(String method, String path, int localPort) {
        var request = new MockHttpServletRequest(method, path);
        request.setLocalPort(localPort);
        return request;
    }

    @Nested
    class WhenTheRequestArrivesOnTheDiscoveryPort {

        @ParameterizedTest
        @ValueSource(strings = {
            "/gateway/api/v1/auth/distribute/x",
            "/gateway/api/v1/auth/ticket",
            "/gateway/api/v1/auth/login",
            "/gateway/api/v1/registry",
            "/gateway/services",
            "/apicatalog/api/v1/containers",
            "/apicatalog/ui/v1/index.html",
            "/application/loggers",
            "/application/env",
            "/application/beans",
            "/zaas/api/v1/auth/keys/public/all",
            "/cachingservice/api/v1/cache"
        })
        void rejectsPathsTheConnectorDoesNotServe(String path) throws Exception {
            var response = new MockHttpServletResponse();

            filter.doFilter(request("GET", path, DISCOVERY_PORT), response, chain);

            assertEquals(403, response.getStatus());
            assertTrue(response.getContentAsString().contains("ZWEAT403E"),
                "Expected the message of the refusal, got: " + response.getContentAsString());
            verifyNoInteractions(chain);
        }

        @Test
        void rejectsAPostToAWritePathWithoutLeavingItToCsrf() throws Exception {
            var response = new MockHttpServletResponse();

            filter.doFilter(request("POST", "/gateway/api/v1/auth/ticket", DISCOVERY_PORT), response, chain);

            assertEquals(403, response.getStatus());
            assertFalse(response.getContentAsString().contains("Access Denied"));
            verifyNoInteractions(chain);
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "/",
            "/favicon.ico",
            "/eureka",
            "/eureka/apps",
            "/eureka/apps/DISCOVERY/localhost:discovery:10011",
            "/eureka/peerreplication/batch/",
            "/eureka/css/dashboard.css",
            "/discovery/api/v1/staticApi",
            "/application/health",
            "/application/info",
            "/application/version",
            "/application/eurekaversion"
        })
        void servesThePathsOfTheConnector(String path) throws Exception {
            var response = mock(MockHttpServletResponse.class);
            var request = request("GET", path, DISCOVERY_PORT);

            filter.doFilter(request, response, chain);

            verifyNoInteractions(response);
            verify(chain, times(1)).doFilter(request, response);
        }

        @Test
        void servesTheEurekaVersionToAHead() throws Exception {
            var response = mock(MockHttpServletResponse.class);
            var request = request("HEAD", "/application/eurekaversion", DISCOVERY_PORT);

            filter.doFilter(request, response, chain);

            verifyNoInteractions(response);
            verify(chain, times(1)).doFilter(request, response);
        }

        @ParameterizedTest
        @ValueSource(strings = {"POST", "PUT", "DELETE"})
        void rejectsAWriteToTheEurekaVersion(String method) throws Exception {
            var response = new MockHttpServletResponse();

            filter.doFilter(request(method, "/application/eurekaversion", DISCOVERY_PORT), response, chain);

            assertEquals(403, response.getStatus());
            assertTrue(response.getContentAsString().contains("ZWEAT403E"),
                "Expected the message of the refusal, got: " + response.getContentAsString());
            verifyNoInteractions(chain);
        }

        @Test
        void rejectsAnEncodedPathThatResolvesToANonDiscoveryEndpoint() throws Exception {
            var response = new MockHttpServletResponse();

            filter.doFilter(request("GET", "/%67ateway/api/v1/auth/distribute/x", DISCOVERY_PORT), response, chain);

            assertEquals(403, response.getStatus());
            verifyNoInteractions(chain);
        }

        @Test
        void rejectsAMalformedPathBeforeDispatch() throws Exception {
            var response = new MockHttpServletResponse();

            filter.doFilter(request("GET", "/invalid%", DISCOVERY_PORT), response, chain);

            assertEquals(400, response.getStatus());
            verifyNoInteractions(chain);
        }

    }

    @Nested
    class WhenTheRequestArrivesOnAnotherPort {

        @ParameterizedTest
        @ValueSource(strings = {"/gateway/api/v1/auth/ticket", "/gateway/api/v1/auth/distribute/x", "/eureka/apps"})
        void leavesTheDecisionToTheSecurityChains(String path) throws Exception {
            var response = mock(MockHttpServletResponse.class);
            var request = request("GET", path, GATEWAY_PORT);

            filter.doFilter(request, response, chain);

            verifyNoInteractions(response);
            verify(chain, times(1)).doFilter(request, response);
        }

        @Test
        void ignoresTheHostHeaderWhenDecidingTheConnector() throws Exception {
            var response = mock(MockHttpServletResponse.class);
            var request = request("GET", "/gateway/api/v1/auth/ticket", GATEWAY_PORT);
            request.setServerName("localhost");
            request.setServerPort(DISCOVERY_PORT);
            request.addHeader("Host", "localhost:" + DISCOVERY_PORT);

            filter.doFilter(request, response, chain);

            verifyNoInteractions(response);
            verify(chain, times(1)).doFilter(request, response);
        }

    }

}
