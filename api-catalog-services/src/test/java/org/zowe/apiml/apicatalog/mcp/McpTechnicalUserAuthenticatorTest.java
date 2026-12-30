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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.GATEWAY_BASE;
import static org.zowe.apiml.apicatalog.mcp.McpTestSupport.USER_ID;

class McpTechnicalUserAuthenticatorTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");

    private final ObjectMapper objectMapper = new ObjectMapper();

    private McpTechnicalUserAuthenticator authenticator(
        McpTestSupport.Recorder gateway,
        Clock clock
    ) {
        return new McpTechnicalUserAuthenticator(
            gateway::webClient,
            McpTestSupport.gatewayClient(),
            objectMapper,
            McpTestSupport.COOKIE_NAME,
            clock
        );
    }

    @Test
    void givenValidClientCertificate_whenTokenRequested_thenLoginIsPostedAndJwtKeptInMemory() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        String jwt = McpTestSupport.jwt(USER_ID, NOW.plus(Duration.ofHours(1)));
        gateway.respond(request -> McpTestSupport.loginResponse(jwt));
        MutableClock clock = new MutableClock(NOW);

        McpTechnicalUserAuthenticator authenticator = authenticator(gateway, clock);
        McpTechnicalUserAuthenticator.Token token = authenticator.token();

        assertEquals(jwt, token.jwt());
        assertEquals(USER_ID, token.userId());
        assertEquals(NOW.plus(Duration.ofHours(1)), token.expiresAt());
        assertEquals(USER_ID, authenticator.currentUserId());
        assertEquals(1, gateway.requests().size());

        McpTestSupport.RecordedRequest login = gateway.requests().get(0);
        assertEquals(HttpMethod.POST, login.method());
        assertEquals(GATEWAY_BASE + McpTechnicalUserAuthenticator.LOGIN_PATH, login.url());
        assertTrue(login.header(HttpHeaders.ACCEPT).contains("application/json"), login.header(HttpHeaders.ACCEPT));
        assertEquals("", login.body());

        McpTechnicalUserAuthenticator.Token reused = authenticator.token();
        assertEquals(jwt, reused.jwt());
        assertEquals(1, gateway.requests().size(), "A valid in-memory JWT must be reused without another login");
    }

    @Test
    void givenSeveralSetCookies_whenLoginSucceeds_thenAuthenticationCookieIsSelected() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        String jwt = McpTestSupport.jwt(USER_ID, NOW.plus(Duration.ofHours(1)));
        gateway.respond(request -> ClientResponse
            .create(HttpStatusCode.valueOf(204))
            .header(HttpHeaders.SET_COOKIE, "other=value; Path=/")
            .header(HttpHeaders.SET_COOKIE, McpTestSupport.COOKIE_NAME + "=" + jwt + "; Path=/; HttpOnly; Secure")
            .build());

        McpTechnicalUserAuthenticator.Token token = authenticator(gateway, new MutableClock(NOW)).token();

        assertEquals(jwt, token.jwt());
        assertEquals(USER_ID, token.userId());
    }

    @Test
    void givenLoginRejected_whenTokenRequested_thenShortReasonIsReportedAndNothingIsCached() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        gateway.respond(request -> McpTestSupport.json(401, "{\"message\":\"unauthorized\"}"));
        MutableClock clock = new MutableClock(NOW);

        McpTechnicalUserAuthenticator authenticator = authenticator(gateway, clock);
        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class, authenticator::token);

        assertEquals("technical user login failed: HTTP 401 Unauthorized", exception.getMessage());
        assertNull(authenticator.currentUserId());

        assertThrows(McpDiscoveryException.class, authenticator::token);
        assertEquals(2, gateway.requests().size(), "A failed login must not be cached");
    }

    @Test
    void givenLoginWithoutAuthenticationCookie_whenTokenRequested_thenFails() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        gateway.respond(request -> ClientResponse
            .create(HttpStatusCode.valueOf(204))
            .header(HttpHeaders.SET_COOKIE, "other=value; Path=/")
            .build());

        McpTechnicalUserAuthenticator authenticator = authenticator(gateway, new MutableClock(NOW));
        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class, authenticator::token);

        assertEquals("technical user login failed: no authentication cookie returned", exception.getMessage());
    }

    @Test
    void givenLoginWithMalformedJwt_whenTokenRequested_thenFailsWithoutLeakingToken() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        gateway.respond(request -> McpTestSupport.loginResponse("not-a-jwt"));

        McpTechnicalUserAuthenticator authenticator = authenticator(gateway, new MutableClock(NOW));
        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class, authenticator::token);

        assertEquals("technical user login failed: invalid JWT", exception.getMessage());
    }

    @Test
    void givenLoginWithJwtWithoutSubject_whenTokenRequested_thenFails() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        gateway.respond(request -> McpTestSupport.loginResponse(McpTestSupport.jwt("", NOW.plus(Duration.ofHours(1)))));

        McpTechnicalUserAuthenticator authenticator = authenticator(gateway, new MutableClock(NOW));
        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class, authenticator::token);

        assertEquals("technical user login failed: JWT has no subject", exception.getMessage());
    }

    @Test
    void givenExpiredJwt_whenTokenRequested_thenLogsInAgain() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        AtomicInteger logins = new AtomicInteger();
        gateway.respond(request -> {
            int login = logins.incrementAndGet();
            return McpTestSupport.loginResponse(
                McpTestSupport.jwt(USER_ID + login, NOW.plus(Duration.ofSeconds(60 * login))));
        });
        MutableClock clock = new MutableClock(NOW);
        McpTechnicalUserAuthenticator authenticator = authenticator(gateway, clock);

        McpTechnicalUserAuthenticator.Token first = authenticator.token();
        assertEquals(USER_ID + "1", first.userId());

        clock.set(NOW.plus(Duration.ofSeconds(55)));
        McpTechnicalUserAuthenticator.Token second = authenticator.token();
        assertEquals(USER_ID + "2", second.userId());
        assertEquals(2, gateway.requests().size());
    }

    @Test
    void givenGatewayNotAvailable_whenTokenRequested_thenFailsWithoutLoginRequest() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        McpTechnicalUserAuthenticator authenticator = new McpTechnicalUserAuthenticator(
            gateway::webClient, new org.zowe.apiml.product.gateway.GatewayClient(null),
            objectMapper, McpTestSupport.COOKIE_NAME, new MutableClock(NOW));

        McpDiscoveryException exception = assertThrows(McpDiscoveryException.class, authenticator::token);

        assertEquals("Gateway is not available", exception.getMessage());
        assertTrue(gateway.requests().isEmpty());
    }

    @Test
    void givenConcurrentRejectionOfAlreadyReplacedToken_whenReauthenticate_thenNewTokenIsReused() {
        McpTestSupport.Recorder gateway = new McpTestSupport.Recorder();
        AtomicInteger logins = new AtomicInteger();
        gateway.respond(request -> {
            int login = logins.incrementAndGet();
            return McpTestSupport.loginResponse(McpTestSupport.jwt(USER_ID + login, NOW.plus(Duration.ofHours(1))));
        });
        McpTechnicalUserAuthenticator authenticator = authenticator(gateway, new MutableClock(NOW));

        McpTechnicalUserAuthenticator.Token first = authenticator.token();
        McpTechnicalUserAuthenticator.Token second = authenticator.reauthenticate(first);
        McpTechnicalUserAuthenticator.Token reused = authenticator.reauthenticate(first);

        assertEquals(USER_ID + "2", second.userId());
        assertNotNull(reused);
        assertEquals(second.jwt(), reused.jwt());
        assertEquals(2, gateway.requests().size());
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }

    }

}
