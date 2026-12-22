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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.token.X509AuthenticationToken;
import org.zowe.apiml.security.common.util.JWTTestUtils;
import reactor.core.publisher.Mono;

import javax.security.auth.x500.X500Principal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Acceptance matrix of the caller-identity rate limiting, driving the real {@link KeyResolver},
 * {@link InMemoryRateLimiter} and {@link InMemoryRateLimiterFilterFactory} the way the gateway
 * wires them.
 * <p>
 * Every service is configured with the limit of five requests per refill interval the story asks
 * for. The credentials a request carries are resolved to an identity the way the modulith does
 * it: the {@link CallerIdentityResolver} of the deployment validates them (in the modulith
 * {@code CallerIdentityResolverApi} with the ZAAS authentication sources, covered by its own test)
 * and returns the user ID. Here the resolver returns the user ID the request was prepared with,
 * for the credential types it supports - JWT cookie, personal access token and a client
 * certificate mapped to a user. HTTP Basic is not supported by the resolver and no Basic principal
 * exists on a routed request, so a Basic request is limited as a request without an identity.
 */
class RateLimiterCallerIdentityAcceptanceTest {

    private static final int CAPACITY = 5;
    private static final String SERVICE = "discoverableclient";
    private static final String OTHER_SERVICE = "staticclient2";
    private static final String COOKIE_NAME = "apimlAuthenticationToken";
    private static final String CLIENT_A = "198.51.100.9";
    private static final String CLIENT_B = "203.0.113.7";

    private static final String USER = "USER";
    private static final String ANOTHER_USER = "IBMUSER";

    private static final String VALIDATED_USER_ATTRIBUTE = "test.validatedUserId";

    private final ManualTimeMeter timeMeter = new ManualTimeMeter();
    private final KeyResolver keyResolver = new KeyResolver(
        (exchange, serviceId) -> Mono.justOrEmpty(exchange.<String>getAttribute(VALIDATED_USER_ATTRIBUTE))
    );
    private final ObjectMapper objectMapper = new ObjectMapper();
    private InMemoryRateLimiter rateLimiter;
    private InMemoryRateLimiterFilterFactory filterFactory;

    @BeforeEach
    void setUp() {
        rateLimiter = new InMemoryRateLimiter();
        rateLimiter.capacity = CAPACITY;
        rateLimiter.tokens = CAPACITY;
        rateLimiter.refillDuration = 1;
        rateLimiter.anonymousCapacity = 100;
        rateLimiter.anonymousTokens = 100;
        rateLimiter.anonymousRefillDuration = 1;
        rateLimiter.timeMeter = timeMeter;

        YamlMessageService messageService = new YamlMessageService("/gateway-log-messages.yml");
        filterFactory = new InMemoryRateLimiterFilterFactory(rateLimiter, keyResolver, objectMapper, messageService);
        ReflectionTestUtils.setField(filterFactory, "apimlLog", ApimlLogger.of(InMemoryRateLimiterFilterFactory.class, messageService));
    }

    // --- supported credential types -----------------------------------------

    /**
     * What a request presents to the gateway.
     *
     * @param validatedUserId     user ID the deployment resolver validates the credentials to, {@code null} when it resolves none
     * @param cookie              value of the authentication cookie, if any
     * @param authorizationHeader value of the {@code Authorization} header, if any
     * @param authentication      authentication a Spring Security filter put on the exchange, if any
     */
    private record Caller(String validatedUserId, String cookie, String authorizationHeader, Authentication authentication) {
    }

    private Caller cookieAuthentication(String userId, String token) {
        return new Caller(userId, token, null, null);
    }

    private Caller basicAuthentication(String userId) {
        String credentials = Base64.getEncoder().encodeToString((userId + ":secret").getBytes(StandardCharsets.UTF_8));
        return new Caller(null, null, "Basic " + credentials, null);
    }

    private Caller patAuthentication(String userId, String token) {
        return new Caller(userId, null, "Bearer " + token, null);
    }

    private Caller certificateAuthentication(String mappedUserId) {
        return new Caller(mappedUserId, null, null, certificate("CN=" + mappedUserId + ", OU=Security, O=Zowe, C=US"));
    }

    /**
     * A certificate the TLS handshake trusted but the deployment did not map to any user.
     */
    private Caller unmappedCertificateAuthentication(String commonName) {
        return new Caller(null, null, null, certificate("CN=" + commonName + ", OU=Unmapped, O=Zowe, C=US"));
    }

    private static Authentication certificate(String subject) {
        X509Certificate certificate = mock(X509Certificate.class);
        when(certificate.getSubjectX500Principal()).thenReturn(new X500Principal(subject));
        try {
            when(certificate.getEncoded()).thenReturn(subject.getBytes(StandardCharsets.UTF_8));
        } catch (CertificateEncodingException e) {
            throw new IllegalStateException(e);
        }
        X509AuthenticationToken authentication = new X509AuthenticationToken(
            AuthorityUtils.createAuthorityList("TRUSTED_CERTIFICATE"),
            new X509Certificate[]{certificate}
        );
        authentication.setAuthenticated(true);
        return authentication;
    }

    // --- request driver ------------------------------------------------------

    private record Result(HttpStatus status, String body) {
    }

    private Result request(String serviceId, String path, String clientIp, Caller caller, String cookieValue) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get(path)
            .remoteAddress(new InetSocketAddress(clientIp, 45678));
        if (cookieValue != null) {
            LinkedMultiValueMap<String, HttpCookie> cookies = new LinkedMultiValueMap<>();
            cookies.put(COOKIE_NAME, List.of(new HttpCookie(COOKIE_NAME, cookieValue)));
            request.cookies(cookies);
        }
        if ((caller != null) && (caller.authorizationHeader() != null)) {
            request.header(HttpHeaders.AUTHORIZATION, caller.authorizationHeader());
        }
        MockServerWebExchange exchange = MockServerWebExchange.from(request.build());
        if ((caller != null) && (caller.validatedUserId() != null)) {
            exchange.getAttributes().put(VALIDATED_USER_ATTRIBUTE, caller.validatedUserId());
        }
        Authentication authentication = (caller == null) ? null : caller.authentication();

        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());

        InMemoryRateLimiterFilterFactory.Config config = new InMemoryRateLimiterFilterFactory.Config();
        config.setServiceId(serviceId);
        config.setCapacity(CAPACITY);
        config.setTokens(CAPACITY);
        config.setRefillDuration(1);
        GatewayFilter filter = filterFactory.apply(config);

        Mono<Void> execution = filter.filter(exchange, chain);
        if (authentication != null) {
            execution = execution.contextWrite(ReactiveSecurityContextHolder.withSecurityContext(Mono.just(new SecurityContextImpl(authentication))));
        }
        execution.block();

        HttpStatus status = (HttpStatus) exchange.getResponse().getStatusCode();
        if (status == null) {
            status = HttpStatus.OK;
        }
        String body = (status == HttpStatus.TOO_MANY_REQUESTS)
            ? exchange.getResponse().getBodyAsString().block()
            : null;
        return new Result(status, body);
    }

    private Result request(String serviceId, String clientIp, Caller caller) {
        return request(serviceId, "/" + serviceId + "/api/v1/greeting", clientIp, caller, (caller == null) ? null : caller.cookie());
    }

    private Result request(String clientIp) {
        return request(SERVICE, clientIp, null);
    }

    private void assertAllowedOnce(Caller caller) {
        assertEquals(HttpStatus.OK, request(SERVICE, CLIENT_A, caller).status(),
            "The identity should still have its allowance");
    }

    private void assertLimitOfFiveThenRejected(Caller caller) {
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(SERVICE, CLIENT_A, caller).status(),
                "Request " + request + " of the identity should be allowed");
        }
        Result rejected = request(SERVICE, CLIENT_A, caller);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.status());
        assertRejectionBody(rejected.body());
    }

    private void assertRejectionBody(String body) {
        try {
            JsonNode message = objectMapper.readTree(body).path("messages").path(0);
            assertEquals("ZWESG429I", message.path("messageNumber").asText(), body);
            assertTrue(message.path("messageContent").asText().contains("Request rate limit exceeded"), body);
        } catch (Exception e) {
            throw new AssertionError("Unexpected rejection body: " + body, e);
        }
    }

    // --- AC 2: every supported authentication method is limited ---------------

    @Test
    void givenFiveRequestLimit_whenCookieAuthenticationIsUsed_thenFiveAreAdmittedAndTheSixthIsRejected() {
        assertLimitOfFiveThenRejected(cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER)));
    }

    @Test
    void givenBasicAuthenticationOnARoutedService_whenNoIdentityIsResolved_thenItIsLimitedByTheClientIp() {
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(SERVICE, CLIENT_A, basicAuthentication(USER)).status(),
                "Request " + request + " should be allowed by the allowance of the client IP");
        }
        Result rejected = request(SERVICE, CLIENT_A, basicAuthentication(ANOTHER_USER));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.status(), "Basic credentials do not select a bucket, the client IP does");
        assertRejectionBody(rejected.body());

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(CLIENT_A).status(), "Basic and anonymous requests of one IP share its allowance");
        assertAllowedOnce(cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER)));
    }

    @Test
    void givenFiveRequestLimit_whenPatAuthenticationIsUsed_thenFiveAreAdmittedAndTheSixthIsRejected() {
        String pat = JWTTestUtils.createDummyAPIMLToken(USER);
        assertLimitOfFiveThenRejected(patAuthentication(USER, pat));
    }

    @Test
    void givenFiveRequestLimit_whenClientCertificateIsUsed_thenFiveAreAdmittedAndTheSixthIsRejected() {
        assertLimitOfFiveThenRejected(certificateAuthentication(USER));
    }

    @Test
    void givenUnmappedClientCertificate_whenItsCommonNameIsAUser_thenItCannotConsumeTheAllowanceOfThatUser() {
        assertLimitOfFiveThenRejected(unmappedCertificateAuthentication(USER));

        assertLimitOfFiveThenRejected(cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER)));
    }

    // --- AC 3: methods share the allowance of one identity ----------------------

    @Test
    void givenOneIdentity_whenAMixtureOfMethodsIsUsed_thenTheAllowanceIsShared() {
        assertAllowedOnce(cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER)));
        assertAllowedOnce(patAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER)));
        assertAllowedOnce(certificateAuthentication(USER));
        assertAllowedOnce(cookieAuthentication("user", JWTTestUtils.createDummyAPIMLToken("user")));
        assertAllowedOnce(patAuthentication("USER ", JWTTestUtils.createDummyAPIMLToken("USER")));

        Result rejected = request(SERVICE, CLIENT_A, certificateAuthentication(USER));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.status(), "All methods of the identity share one allowance");
        assertRejectionBody(rejected.body());
    }

    // --- AC 4: token renewal and cookie changes do not reset the allowance ------

    @Test
    void givenAnExhaustedIdentity_whenANewTokenIsIssued_thenTheAllowanceIsNotReset() {
        Caller oldToken = cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER));
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(SERVICE, CLIENT_A, oldToken).status());
        }

        Caller renewedToken = cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(SERVICE, CLIENT_A, renewedToken).status());
    }

    @Test
    void givenAnExhaustedIdentity_whenTheAuthenticationCookieChanges_thenTheAllowanceIsNotReset() {
        String token = JWTTestUtils.createDummyAPIMLToken(USER);
        for (int request = 1; request <= CAPACITY; request++) {
            String cookieValue = (request == 1) ? token : "changed-cookie-" + request;
            Result result = request(SERVICE, "/" + SERVICE + "/api/v1/greeting", CLIENT_A, cookieAuthentication(USER, token), cookieValue);
            assertEquals(HttpStatus.OK, result.status(), "Request " + request + " should be allowed");
        }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(SERVICE, "/" + SERVICE + "/api/v1/greeting", CLIENT_A,
            cookieAuthentication(USER, token), "changed-cookie-final").status());
    }

    // --- AC 5: distinct identities and normalization ----------------------------

    @Test
    void givenTwoIdentities_whenOneExhaustsItsAllowance_thenTheOtherKeepsItsFiveRequests() {
        assertLimitOfFiveThenRejected(cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER)));

        assertLimitOfFiveThenRejected(cookieAuthentication(ANOTHER_USER, JWTTestUtils.createDummyAPIMLToken(ANOTHER_USER)));
    }

    @Test
    void givenEquivalentRepresentationsOfOneIdentity_whenTheyRequest_thenTheyShareTheAllowance() {
        assertLimitOfFiveThenRejected(cookieAuthentication("user ", JWTTestUtils.createDummyAPIMLToken("user")));

        Result rejected = request(SERVICE, CLIENT_A, patAuthentication("USER", JWTTestUtils.createDummyAPIMLToken("USER")));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.status());
    }

    // --- AC 6: per-service isolation is preserved ---------------------------------

    @Test
    void givenTwoServices_whenAnIdentityExhaustsOne_thenTheOtherServiceKeepsItsAllowance() {
        Caller authentication = cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER));
        assertLimitOfFiveThenRejected(authentication);

        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(OTHER_SERVICE, CLIENT_A, authentication).status());
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(OTHER_SERVICE, CLIENT_A, authentication).status());
    }

    // --- AC 7: unauthenticated per-IP and aggregate policy ------------------------

    @Test
    void givenNoValidatedIdentity_whenARequestArrives_thenFiveAreAdmittedPerIpAndTheSixthIsRejected() {
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(CLIENT_A).status(), "Request " + request + " from the IP should be allowed");
        }
        Result rejected = request(CLIENT_A);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.status());
        assertRejectionBody(rejected.body());
    }

    @Test
    void givenNoValidatedIdentity_whenTheCookieChanges_thenTheClientIpAllowanceIsNotReset() {
        for (int request = 1; request <= CAPACITY; request++) {
            String cookie = "cookie-" + request;
            assertEquals(HttpStatus.OK, request(SERVICE, "/" + SERVICE + "/api/v1/greeting", CLIENT_A, null, cookie).status());
        }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(SERVICE, "/" + SERVICE + "/api/v1/greeting", CLIENT_A, null, "fresh-cookie").status());
    }

    @Test
    void givenNoValidatedIdentity_whenTheClientComesFromAnotherIp_thenItHasItsOwnPerIpAllowance() {
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(CLIENT_A).status());
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(CLIENT_A).status());

        assertEquals(HttpStatus.OK, request(CLIENT_B).status(), "Another client IP keeps its own allowance");
    }

    @Test
    void givenUnauthenticatedTraffic_whenTheAggregateAllowanceIsExhausted_thenAnotherIpIsRejectedToo() {
        rateLimiter.anonymousCapacity = CAPACITY;
        rateLimiter.anonymousTokens = CAPACITY;
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(CLIENT_A).status());
        }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(CLIENT_B).status(),
            "The aggregate unauthenticated allowance covers every client IP");
    }

    @Test
    void givenUnauthenticatedTraffic_whenTheAggregateOfOneServiceIsExhausted_thenAnotherServiceKeepsItsAnonymousAllowance() {
        rateLimiter.anonymousCapacity = CAPACITY;
        rateLimiter.anonymousTokens = CAPACITY;
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(CLIENT_A).status());
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, request(CLIENT_A).status());

        assertEquals(HttpStatus.OK, request(OTHER_SERVICE, CLIENT_B, null).status(),
            "Each service has its own aggregate unauthenticated allowance");
    }

    @Test
    void givenAnAuthenticatedRequest_whenTheClientIpAllowanceIsExhausted_thenTheAuthenticatedIdentityIsStillAllowed() {
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(CLIENT_A).status());
        }
        Result anonymousRejected = request(CLIENT_A);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, anonymousRejected.status());

        assertAllowedOnce(cookieAuthentication(USER, JWTTestUtils.createDummyAPIMLToken(USER)));
    }

    @Test
    void givenAnAuthenticatedRequest_whenItsIdentityIsExhausted_thenItIsJudgedByItsIdentityAndNotItsIp() {
        Caller otherIdentity = cookieAuthentication(ANOTHER_USER, JWTTestUtils.createDummyAPIMLToken(ANOTHER_USER));
        assertLimitOfFiveThenRejected(otherIdentity);

        // traffic without an identity from the same IP has not consumed the identity's allowance
        for (int request = 1; request <= CAPACITY; request++) {
            assertEquals(HttpStatus.OK, request(CLIENT_A).status());
        }
    }

    // --- AC 10: diagnostics carry no credential content ---------------------------

    @Test
    void givenARejectedRequest_whenDiagnosticsAreLogged_thenNoCredentialValueIsExposed() {
        String token = JWTTestUtils.createDummyAPIMLToken(USER);
        for (int request = 1; request <= CAPACITY; request++) {
            request(SERVICE, "/" + SERVICE + "/api/v1/greeting", CLIENT_A, cookieAuthentication(USER, token), token);
        }

        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        ch.qos.logback.classic.Logger logger = context.getLogger(InMemoryRateLimiterFilterFactory.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.setContext(context);
        appender.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(appender);
        try {
            request(SERVICE, "/" + SERVICE + "/api/v1/greeting", CLIENT_A, cookieAuthentication(USER, token), token);
            // unauthenticated rejection as well
            for (int request = 1; request <= CAPACITY; request++) {
                request(CLIENT_B);
            }
            request(CLIENT_B);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        List<String> messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertFalse(messages.isEmpty(), "The rejection must be observable in the log");
        assertTrue(messages.stream().anyMatch(message -> message.startsWith("ZWESG429I")), messages.toString());
        assertTrue(messages.stream().noneMatch(message -> message.contains(token)), "The token must never be logged: " + messages);
        assertTrue(messages.stream().noneMatch(message -> message.contains(COOKIE_NAME + "=")), messages.toString());
        assertTrue(messages.stream().noneMatch(message -> message.contains(CLIENT_A) || message.contains(CLIENT_B)),
            "The diagnostic uses a credential-free fingerprint, not the client address: " + messages);
    }

    private static final class ManualTimeMeter implements TimeMeter {

        @Override
        public long currentTimeNanos() {
            // time never moves, so no bucket refills while a test runs
            return 0L;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }

    }

}
