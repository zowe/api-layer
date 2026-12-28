/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.i18n.FixedLocaleContextResolver;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.PlatformReturned;
import org.zowe.apiml.security.common.error.AccessTokenInvalidBodyException;
import org.zowe.apiml.security.common.error.AccessTokenInvalidExpirationException;
import org.zowe.apiml.security.common.error.AccessTokenTooManyScopesException;
import org.zowe.apiml.security.common.error.ZosAuthenticationException;
import org.zowe.apiml.zaas.cache.CachingServiceClientException;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ApimlExceptionHandlerTest {

    private ApimlExceptionHandler exceptionHandler;

    @BeforeEach
    void setUp() {
        exceptionHandler = spy(new ApimlExceptionHandler(null, null, null) {
            @Override
            public Mono<Void> setBodyResponse(ServerWebExchange exchange, int responseCode, String messageCode, Object... args) {
                return Mono.empty();
            }
        });
    }

    @Nested
    class GivenApimlExceptionHandler {

        @Nested
        class WhenZosAuthenticationException {

            @Test
            void thenProvideDetails() {
                var request = MockServerHttpRequest.get("https://localhost/some/url").build();
                var exchange = MockServerWebExchange.from(request);
                var ex = new ZosAuthenticationException(PlatformReturned.builder()
                    .errno(139)
                    .errnoMsg("ABC")
                    .build());

                exceptionHandler.handleZosAuthenticationException(exchange, ex);

                verify(exceptionHandler).setBodyResponse(eq(exchange), eq(500), eq("org.zowe.apiml.security.platform.errno.ERROR"), anyString());
            }

        }

        @Nested
        class WhenAccessTokenTooManyScopesException {

            @Test
            void thenAnswerBadRequestNamingTheLimit() {
                var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("https://localhost/generate").build());

                exceptionHandler.handleAccessTokenTooManyScopesException(exchange,
                    new AccessTokenTooManyScopesException("too many", 64));

                verify(exceptionHandler).setBodyResponse(eq(exchange), eq(400),
                    eq("org.zowe.apiml.security.token.accessTokenTooManyScopes"), eq(64));
            }
        }

        @Nested
        class WhenCachingServiceClientException {

            @Test
            void thenAnswerServiceUnavailable() {
                var exchange = MockServerWebExchange.from(MockServerHttpRequest.delete("https://localhost/revoke").build());

                exceptionHandler.handleCachingServiceClientException(exchange,
                    new CachingServiceClientException("cannot reach the caching service"));

                verify(exceptionHandler).setBodyResponse(eq(exchange), eq(503),
                    eq("org.zowe.apiml.zaas.pat.cachingServiceUnavailable"), anyString());
            }
        }

        @Nested
        class WhenAccessTokenInvalidExpirationException {

            @Test
            void thenAnswerBadRequest() throws Exception {
                var messageService = new YamlMessageService("/security-common-log-messages.yml");
                var handler = new ApimlExceptionHandler(new ObjectMapper(), messageService, new FixedLocaleContextResolver());
                var exchange = MockServerWebExchange.from(MockServerHttpRequest
                    .post("https://localhost/gateway/api/v1/auth/access-token/generate").build());

                handler.handleAccessTokenInvalidExpirationException(exchange,
                    new AccessTokenInvalidExpirationException("The expiration time must be greater than zero. Supplied value was -1", -1)).block();

                var response = exchange.getResponse();
                assertEquals(400, response.getStatusCode().value());
                var messages = new ObjectMapper().readTree(response.getBodyAsString().block()).get("messages");
                assertEquals("ZWEAT613E", messages.get(0).get("messageNumber").asText());
                assertTrue(messages.get(0).get("messageContent").asText().contains("-1"), messages.toString());
            }
        }

        @Nested
        class WhenAccessTokenInvalidBodyException {

            @Test
            void thenAnswerBadRequest() throws Exception {
                var messageService = new YamlMessageService("/security-common-log-messages.yml");
                var handler = new ApimlExceptionHandler(new ObjectMapper(), messageService, new FixedLocaleContextResolver());
                var exchange = MockServerWebExchange.from(MockServerHttpRequest
                    .post("https://localhost/gateway/api/v1/auth/access-token/generate").build());

                handler.handleAccessTokenBodyNotValidException(exchange,
                    new AccessTokenInvalidBodyException("Format of the request body is invalid.")).block();

                var response = exchange.getResponse();
                assertEquals(400, response.getStatusCode().value());
                var messages = new ObjectMapper().readTree(response.getBodyAsString().block()).get("messages");
                assertEquals("ZWEAT605E", messages.get(0).get("messageNumber").asText());
            }
        }

    }

}
