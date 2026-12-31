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
import com.nimbusds.jwt.PlainJWT;
import io.restassured.RestAssured;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.handler.LocalTokenProvider;
import org.zowe.apiml.security.common.token.QueryResponse;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Date;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * With {@code management.endpoint.health.showDetails=when-authorized} (the jar default) an authenticated
 * caller keeps seeing the health details the startup check and operators rely on, while anonymous callers
 * are refused by the protected health endpoint.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.auth.provider=dummy",
    "management.endpoint.health.showDetails=when-authorized"
})
class HealthEndpointDetailsTest extends AcceptanceTestWithBasePath {

    private static final String AUTH_COOKIE = "apimlAuthenticationToken";

    @MockitoBean
    private LocalTokenProvider tokenProvider;

    private String userToken;

    @BeforeEach
    void setUp() {
        RestAssured.useRelaxedHTTPSValidation();
        when(tokenProvider.validateToken(any())).thenAnswer(invocation -> Mono.just(new QueryResponse(
            null, "USER", new Date(), Date.from(Instant.now().plus(Duration.ofHours(1))),
            QueryResponse.Source.ZOWE.value, Collections.emptyList(), QueryResponse.Source.ZOWE
        )));
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder()
            .subject("USER")
            .issuer(QueryResponse.Source.ZOWE.value)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofHours(1))))
            .build();
        userToken = new PlainJWT(claims).serialize();
    }

    @Test
    void authenticatedCallerSeesHealthDetails() {
        given()
            .cookie(AUTH_COOKIE, userToken)
        .when()
            .get(basePath + "/application/health")
        .then()
            .statusCode(200)
            .body("status", equalTo("UP"))
            .body("components", notNullValue());
    }

    @Test
    void anonymousCallerIsRejected() {
        given()
        .when()
            .get(basePath + "/application/health")
        .then()
            .statusCode(401);
    }

}
