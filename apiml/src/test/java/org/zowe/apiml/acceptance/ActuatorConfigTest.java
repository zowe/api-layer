/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.PlainJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.security.authorization.AuthorityAuthorizationDecision;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.reactive.result.view.freemarker.FreeMarkerConfigurer;
import org.zowe.apiml.ApimlApplication;
import org.zowe.apiml.handler.LocalTokenProvider;
import org.zowe.apiml.security.common.auth.saf.SafAuthorizationManager;
import org.zowe.apiml.security.common.token.QueryResponse;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.apache.hc.core5.http.HttpStatus.SC_FORBIDDEN;
import static org.apache.hc.core5.http.HttpStatus.SC_METHOD_NOT_ALLOWED;
import static org.apache.hc.core5.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.hc.core5.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.hc.core5.http.HttpStatus.SC_OK;
import static org.apache.hc.core5.http.HttpStatus.SC_UNAUTHORIZED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class ActuatorConfigTest {

    private static final String USER = "USER";

    private static final String USER_NO_PERMISSION = "APIMTST";

    private static final String AUTH_COOKIE = "apimlAuthenticationToken";

    private abstract static class ActuatorAcceptanceTest extends AcceptanceTestWithBasePath {

        @MockitoBean
        private LocalTokenProvider tokenProvider;

        @MockitoBean
        SafAuthorizationManager<AuthorizationContext> safAuthorizationManager;

        @BeforeEach
        void mockTokenValidation() {
            when(tokenProvider.validateToken(any())).thenAnswer(invocation -> {
                String jwt = invocation.getArgument(0);
                String userId = JWTParser.parse(jwt).getJWTClaimsSet().getSubject();
                return Mono.just(new QueryResponse(
                    null, userId, new Date(), Date.from(Instant.now().plus(Duration.ofHours(1))),
                    QueryResponse.Source.ZOWE.value, Collections.emptyList(), QueryResponse.Source.ZOWE
                ));
            });
        }

    }

    private String login(String user) {
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder()
            .subject(user)
            .issuer(QueryResponse.Source.ZOWE.value)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofHours(1))))
            .build();
        return new PlainJWT(claims).serialize();
    }

    @Nested
    @TestPropertySource(
        properties = {
            "server.ssl.keyStore=../keystore/service/service.keystore.p12",
            "server.ssl.trustStore=../keystore/service/service.truststore.p12",
            "apiml.security.auth.provider=dummy"
        }
    )
    @ActiveProfiles({"default", "test", "ApimlModulithAcceptanceTest"})
    @DirtiesContext
    @SpringBootTest(
        classes = {
            ApimlApplication.class,
            FreeMarkerConfigurer.class,
            TestConfig.class
        },
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
    )
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class GivenDefaultProfile extends ActuatorAcceptanceTest {

        @Autowired
        private Environment environment;

        @BeforeEach
        void setUp() {
            var property = environment.getProperty("management.endpoints.web.exposure.include");
            assertEquals("health,info", property);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/loggers",
            "/application/gateway",
            "/application/version",
            "/application/health",
            "/application/info",
            "/gateway/version",
            "/gateway/api/v1/version"
        })
        void whenAccessDangerousActuatorWithoutCredentials_thenBlock(String endpoint) {
            given()
            .when()
                .get(basePath + endpoint)
            .then()
                .statusCode(SC_UNAUTHORIZED);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/version",
            "/application/health",
            "/application/info"
        })
        void whenAccessInfoActuatorWithCredentials_thenAllow(String endpoint) {
            given()
                .cookie(AUTH_COOKIE, login(USER))
            .when()
                .get(basePath + endpoint)
            .then()
                .statusCode(SC_OK);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/loggers",
            "/application/gateway"
        })
        void whenAccessDangerousActuatorWithCredentials_thenBlock(String endpoint) {
            given()
                .cookie(AUTH_COOKIE, login(USER))
            .when()
                .get(basePath + endpoint)
            .then()
                .log().ifValidationFails()
                .statusCode(SC_NOT_FOUND);
        }

    }

    @Nested
    @ActiveProfiles({"test", "debug", "ApimlModulithAcceptanceTest"})
    @TestPropertySource(
        properties = {
            "server.ssl.keyStore=../keystore/service/service.keystore.p12",
            "server.ssl.trustStore=../keystore/service/service.truststore.p12",
            "apiml.security.auth.provider=dummy",
            "logging.level.reactor.netty=ERROR",
            "logging.level.org.springframework.http.server.reactive=DEBUG",
            "logging.level.org.springframework.security=DEBUG",
            "logging.level.org.springframework.web.reactive=DEBUG",
            "logging.level.org.springframework.web.reactive.socket=DEBUG"
        }
    )
    @DirtiesContext
    @SpringBootTest(
        classes = {
            ApimlApplication.class,
            FreeMarkerConfigurer.class,
            TestConfig.class
        },
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
    )
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class GivenDebugProfile extends ActuatorAcceptanceTest {

        @Autowired
        private Environment environment;

        @BeforeEach
        void setUp() {
            var exposure = environment.getProperty("management.endpoints.web.exposure.include");
            assertEquals("health,info,gateway,loggers", exposure);
            var gatewayAccess = environment.getProperty("management.endpoint.gateway.access");
            assertEquals("read-only", gatewayAccess);
            var loggersAccess = environment.getProperty("management.endpoint.loggers.access");
            assertEquals("read-only", loggersAccess);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/loggers",
            "/application/gateway"
        })
        void whenAccessDangerousActuatorWithCredentials_thenBlockModify(String endpoint) {
            when(safAuthorizationManager.authorize(any(), any())).thenReturn(Mono.just(new AuthorityAuthorizationDecision(true, List.of())));

            var jwt = login(USER);
            // change the level of the ROOT logger
            given()
                .cookie("apimlAuthenticationToken", jwt)
                .contentType("application/json")
                .body("{\"configuredLevel\":\"DEBUG\"}")
            .when()
                .post(basePath + "/application/loggers/ROOT")
            .then()
                .statusCode(SC_METHOD_NOT_ALLOWED);

            // refresh the gateway's routes
            given()
                .cookie("apimlAuthenticationToken", jwt)
            .when()
                .post(basePath + "/application/gateway/refresh")
            .then()
                .statusCode(SC_NOT_FOUND);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/loggers",
            "/application/gateway"
        })
        void whenAccessDangerousActuatorWithoutCredentials_thenBlock(String endpoint) {
            given()
            .when()
                .get(basePath + endpoint)
            .then()
                .statusCode(SC_UNAUTHORIZED);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/loggers",
            "/application/gateway/routes",
            "/application/info"
        })
        void whenAccessDangerousActuator_thenAllowRead(String endpoint) {
            given()
                .cookie(AUTH_COOKIE, login(USER))
            .when()
                .get(basePath + endpoint)
            .then()
                .statusCode(SC_OK);
        }

    }

    @Nested
    @ActiveProfiles({"test", "debug", "debug-control", "ApimlModulithAcceptanceTest"})
    @TestPropertySource(
        properties = {
            "server.ssl.keyStore=../keystore/service/service.keystore.p12",
            "server.ssl.trustStore=../keystore/service/service.truststore.p12",
            "apiml.security.auth.provider=dummy",
            "logging.level.reactor.netty=ERROR",
            "org.springframework.http.server.reactive=DEBUG",
            "org.springframework.security=DEBUG",
            "org.springframework.web.reactive=DEBUG",
            "org.springframework.web.reactive.socket=DEBUG"
        }
    )
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DirtiesContext
    @SpringBootTest(
        classes = {
            ApimlApplication.class,
            FreeMarkerConfigurer.class,
            TestConfig.class
        },
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
    )
    class GivenDebugControlProfile extends ActuatorAcceptanceTest {

        @Autowired
        private Environment environment;

        @BeforeEach
        void setUp() {
            var exposure = environment.getProperty("management.endpoints.web.exposure.include");
            assertEquals("health,info,gateway,loggers", exposure);
            var gatewayAccess = environment.getProperty("management.endpoint.gateway.access");
            assertEquals("unrestricted", gatewayAccess);
            var loggersAccess = environment.getProperty("management.endpoint.loggers.access");
            assertEquals("unrestricted", loggersAccess);
        }

        @Test
        void whenAccessDangerousActuatorWithCredentialsWithPermission_thenAllowModify() {
            when(safAuthorizationManager.authorize(any(), any())).thenReturn(Mono.just(new AuthorityAuthorizationDecision(true, List.of())));

            var jwt = login(USER);
            // change the level of the ROOT logger
            given()
                .cookie("apimlAuthenticationToken", jwt)
                .contentType("application/json")
                .body("{\"configuredLevel\":\"DEBUG\"}")
            .when()
                .post(basePath + "/application/loggers/ROOT")
            .then()
                .statusCode(SC_NO_CONTENT);

            // refresh the gateway's routes
            given()
                .cookie("apimlAuthenticationToken", jwt)
            .when()
                .post(basePath + "/application/gateway/refresh")
            .then()
                .statusCode(SC_OK);
        }

        @Test
        void whenAccessDangerousActuatorWithCredentialsWithoutPermission_thenBlock() {
            when(safAuthorizationManager.authorize(any(), any())).thenReturn(Mono.just(new AuthorityAuthorizationDecision(false, List.of())));

            var jwt = login(USER_NO_PERMISSION);
            String endpoint = "/application/loggers";
            // update a logger level
            given()
                .cookie("apimlAuthenticationToken", jwt)
            .when()
                .post(basePath + endpoint)
            .then()
                .statusCode(SC_FORBIDDEN);

            endpoint = "/application/gateway";
            // update routes
            given()
                .cookie("apimlAuthenticationToken", jwt)
            .when()
                .post(basePath + endpoint)
            .then()
                .statusCode(SC_FORBIDDEN);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/loggers",
            "/application/gateway"
        })
        void whenAccessDangerousActuatorWithoutCredentials_thenBlock(String endpoint) {
            given()
            .when()
                .get(basePath + endpoint)
            .then()
                .statusCode(SC_UNAUTHORIZED);
        }

        @ParameterizedTest
        @CsvSource({
            "/application/loggers",
            "/application/gateway/routes"
        })
        void whenAccessDangerousActuator_thenAllowRead(String endpoint) {
            var jwt = login(USER_NO_PERMISSION);
            given()
                .cookie(AUTH_COOKIE, jwt)
            .when()
                .get(basePath + endpoint)
            .then()
                .statusCode(SC_OK);
        }

    }

    /**
     * zowe.yaml {@code components.apiml.spring.profiles.active: "debug-control"} reaches the JVM as
     * {@code -Dspring.profiles.active=debug-control} (apiml-package start.sh). The profile group
     * {@code debug-control: debug} activates {@code debug}, so the single profile behaves like
     * {@code debug,debug-control} (#5136).
     */
    @Nested
    @ActiveProfiles({"test", "debug-control", "ApimlModulithAcceptanceTest"})
    @TestPropertySource(
        properties = {
            "server.ssl.keyStore=../keystore/service/service.keystore.p12",
            "server.ssl.trustStore=../keystore/service/service.truststore.p12",
            "apiml.security.auth.provider=dummy",
            "logging.level.reactor.netty=ERROR"
        }
    )
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DirtiesContext
    @SpringBootTest(
        classes = {
            ApimlApplication.class,
            FreeMarkerConfigurer.class,
            TestConfig.class
        },
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
    )
    class GivenOnlyDebugControlProfile extends ActuatorAcceptanceTest {

        // a narrow logger: switching ROOT to DEBUG floods the output for every later test in the JVM
        private static final String TEST_LOGGER = "org.zowe.apiml.acceptance";

        @Autowired
        private Environment environment;

        @Test
        void thenDebugProfileIsActive() {
            assertTrue(environment.matchesProfiles("debug"),
                () -> "Active profiles: " + Arrays.toString(environment.getActiveProfiles()));
        }

        @Test
        void thenLoggersEndpointIsExposedAndWritable() {
            assertEquals("health,info,gateway,loggers", environment.getProperty("management.endpoints.web.exposure.include"));
            assertEquals("unrestricted", environment.getProperty("management.endpoint.loggers.access"));
        }

        @Test
        void whenAccessLoggersWithCredentials_thenAllowRead() {
            given()
                .cookie(AUTH_COOKIE, login(USER))
            .when()
                .get(basePath + "/application/loggers")
            .then()
                .statusCode(SC_OK);
        }

        @Test
        void whenChangeLoggerLevelWithPermission_thenAllow() {
            when(safAuthorizationManager.authorize(any(), any())).thenReturn(Mono.just(new AuthorityAuthorizationDecision(true, List.of())));

            given()
                .cookie(AUTH_COOKIE, login(USER))
                .contentType("application/json")
                .body("{\"configuredLevel\":\"DEBUG\"}")
            .when()
                .post(basePath + "/application/loggers/" + TEST_LOGGER)
            .then()
                .statusCode(SC_NO_CONTENT);
        }

        @Test
        void whenChangeLoggerLevelWithoutPermission_thenBlock() {
            when(safAuthorizationManager.authorize(any(), any())).thenReturn(Mono.just(new AuthorityAuthorizationDecision(false, List.of())));

            given()
                .cookie(AUTH_COOKIE, login(USER_NO_PERMISSION))
                .contentType("application/json")
                .body("{\"configuredLevel\":\"DEBUG\"}")
            .when()
                .post(basePath + "/application/loggers/" + TEST_LOGGER)
            .then()
                .statusCode(SC_FORBIDDEN);
        }

        @Test
        void whenChangeLoggerLevelWithoutCredentials_thenBlock() {
            when(safAuthorizationManager.authorize(any(), any())).thenReturn(Mono.just(new AuthorityAuthorizationDecision(false, List.of())));

            given()
                .contentType("application/json")
                .body("{\"configuredLevel\":\"DEBUG\"}")
            .when()
                .post(basePath + "/application/loggers/" + TEST_LOGGER)
            .then()
                .statusCode(SC_UNAUTHORIZED);
        }

    }

}
