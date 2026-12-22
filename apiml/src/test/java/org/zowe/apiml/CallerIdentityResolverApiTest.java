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

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpCookie;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSource;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSourceService;
import org.zowe.apiml.zaas.security.service.schema.source.PATAuthSource;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CallerIdentityResolverApiTest {

    private static final String SERVICE_ID = "discoverableclient";

    private AuthSourceService authSourceService;
    private CallerIdentityResolverApi resolver;

    @BeforeEach
    void setUp() {
        authSourceService = mock(AuthSourceService.class);
        when(authSourceService.resolveUserId(any())).thenCallRealMethod();
        resolver = new CallerIdentityResolverApi(authSourceService);
    }

    private ServerWebExchange exchange(MockServerHttpRequest request) {
        return MockServerWebExchange.from(request);
    }

    private AuthSource validAuthSource(String userId) {
        AuthSource authSource = mock(AuthSource.class);
        AuthSource.Parsed parsed = mock(AuthSource.Parsed.class);
        when(parsed.getUserId()).thenReturn(userId);
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class))).thenReturn(Optional.of(authSource));
        when(authSourceService.isValid(authSource)).thenReturn(true);
        when(authSourceService.parse(authSource)).thenReturn(parsed);
        return authSource;
    }

    @Test
    void givenValidatedCredentials_whenResolve_thenUserIdIsReturned() {
        validAuthSource("user");

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api/v1/greeting")
                .header("Authorization", "Bearer some-token").build()), SERVICE_ID))
            .expectNext("user")
            .verifyComplete();
    }

    @Test
    void givenRequest_whenResolve_thenCredentialHeadersAndCookiesArePassedToTheAuthenticationService() {
        validAuthSource("user");

        resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api/v1/greeting")
            .header("Authorization", "Bearer some-token")
            .header("PRIVATE-TOKEN", "some-pat")
            .cookie(new HttpCookie("apimlAuthenticationToken", "some-jwt"))
            .build()), SERVICE_ID).block();

        ArgumentCaptor<HttpServletRequest> requestCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
        verify(authSourceService).getAuthSourceFromRequest(requestCaptor.capture());
        HttpServletRequest request = requestCaptor.getValue();

        assertEquals("Bearer some-token", request.getHeader("Authorization"));
        assertEquals("some-pat", request.getHeader("PRIVATE-TOKEN"));
        assertEquals("/discoverableclient/api/v1/greeting", request.getRequestURI());
        Cookie[] cookies = request.getCookies();
        assertNotNull(cookies);
        assertTrue(Arrays.stream(cookies).anyMatch(cookie ->
            "apimlAuthenticationToken".equals(cookie.getName()) && "some-jwt".equals(cookie.getValue())));
    }

    @Test
    void givenNoCredentialInRequest_whenResolve_thenIdentityIsEmpty() {
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class))).thenReturn(Optional.empty());

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api").build()), SERVICE_ID))
            .verifyComplete();

        verify(authSourceService, never()).isValid(any());
        verify(authSourceService, never()).parse(any());
    }

    @Test
    void givenInvalidCredentials_whenResolve_thenIdentityIsEmpty() {
        AuthSource authSource = mock(AuthSource.class);
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class))).thenReturn(Optional.of(authSource));
        when(authSourceService.isValid(authSource)).thenReturn(false);

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api")
                .cookie(new HttpCookie("apimlAuthenticationToken", "invalid-jwt")).build()), SERVICE_ID))
            .verifyComplete();

        verify(authSourceService, never()).parse(any());
    }

    @Test
    void givenAuthenticationServiceFailure_whenResolve_thenIdentityIsEmpty() {
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class)))
            .thenThrow(new IllegalStateException("Authentication service failure"));

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api")
                .cookie(new HttpCookie("apimlAuthenticationToken", "some-jwt")).build()), SERVICE_ID))
            .verifyComplete();
    }

    @Test
    void givenValidatedCredentialsWithoutUserId_whenResolve_thenIdentityIsEmpty() {
        validAuthSource(null);

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api")
                .cookie(new HttpCookie("apimlAuthenticationToken", "some-jwt")).build()), SERVICE_ID))
            .verifyComplete();
    }

    @Test
    void givenPersonalAccessTokenWithoutService_whenResolve_thenTheRoutedServiceIsUsedForValidation() {
        PATAuthSource patAuthSource = mock(PATAuthSource.class);
        when(patAuthSource.getDefaultServiceId()).thenReturn(null);
        AuthSource.Parsed parsed = mock(AuthSource.Parsed.class);
        when(parsed.getUserId()).thenReturn("patuser");
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class))).thenReturn(Optional.of(patAuthSource));
        when(authSourceService.isValid(patAuthSource)).thenReturn(true);
        when(authSourceService.parse(patAuthSource)).thenReturn(parsed);

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api")
                .header("PRIVATE-TOKEN", "pat-token").build()), SERVICE_ID))
            .expectNext("patuser")
            .verifyComplete();

        verify(patAuthSource).setDefaultServiceId(SERVICE_ID);
        verify(authSourceService).isValid(patAuthSource);
    }

    @Test
    void givenPersonalAccessTokenWithService_whenResolve_thenItsServiceIsKept() {
        PATAuthSource patAuthSource = mock(PATAuthSource.class);
        when(patAuthSource.getDefaultServiceId()).thenReturn("anotherservice");
        AuthSource.Parsed parsed = mock(AuthSource.Parsed.class);
        when(parsed.getUserId()).thenReturn("patuser");
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class))).thenReturn(Optional.of(patAuthSource));
        when(authSourceService.isValid(patAuthSource)).thenReturn(true);
        when(authSourceService.parse(patAuthSource)).thenReturn(parsed);

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api")
                .header("PRIVATE-TOKEN", "pat-token").build()), SERVICE_ID))
            .expectNext("patuser")
            .verifyComplete();

        verify(patAuthSource, never()).setDefaultServiceId(any());
    }

    @Test
    void givenValidationFails_whenResolve_thenIdentityIsEmpty() {
        AuthSource authSource = mock(AuthSource.class);
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class))).thenReturn(Optional.of(authSource));
        when(authSourceService.isValid(authSource)).thenThrow(new IllegalStateException("z/OSMF is not available"));

        StepVerifier.create(resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api")
                .cookie(new HttpCookie("apimlAuthenticationToken", "some-jwt")).build()), SERVICE_ID))
            .verifyComplete();

        verify(authSourceService, never()).parse(any());
    }

    @Test
    void givenValidationBlocks_whenResolve_thenItRunsOffTheEventLoop() {
        AtomicReference<String> threadName = new AtomicReference<>();
        when(authSourceService.getAuthSourceFromRequest(any(HttpServletRequest.class))).thenAnswer(invocation -> {
            threadName.set(Thread.currentThread().getName());
            return Optional.empty();
        });

        Mono<String> resolution = resolver.resolve(exchange(MockServerHttpRequest.get("/discoverableclient/api").build()), SERVICE_ID);
        resolution.block();

        assertNotNull(threadName.get());
        assertTrue(threadName.get().contains("boundedElastic"), "Validation must not block the caller thread: " + threadName.get());
    }

}
