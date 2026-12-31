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

import io.restassured.RestAssured;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.zaas.controllers.AuthController;
import org.zowe.apiml.zaas.controllers.AuthProviderController;
import org.zowe.apiml.zaas.controllers.SafResourceAccessController;
import org.zowe.apiml.zaas.error.controllers.ZaasErrorController;
import org.zowe.apiml.zaas.zaas.SchemeController;

import java.util.List;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ZAAS was a separate servlet service. Its controllers are still on the classpath of the modulith,
 * and a component scan would turn them into WebFlux handlers under {@code /zaas/**} - a surface
 * without a security policy, protected only by servlet/reactive incompatibilities. The modulith
 * must neither register those controllers nor serve their paths nor publish their OpenAPI group.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.security.auth.provider=dummy"
})
class LegacyZaasServletEndpointsTest extends AcceptanceTestWithBasePath {

    @Autowired
    private ApplicationContext applicationContext;

    @BeforeEach
    void setUp() {
        RestAssured.useRelaxedHTTPSValidation();
    }

    @Test
    void legacyZaasServletControllersAreNotRegistered() {
        assertNoBean(AuthController.class);
        assertNoBean(AuthProviderController.class);
        assertNoBean(SafResourceAccessController.class);
        assertNoBean(SchemeController.class);
        assertNoBean(ZaasErrorController.class);
    }

    private void assertNoBean(Class<?> type) {
        assertTrue(applicationContext.getBeansOfType(type).isEmpty(),
            type.getName() + " is registered in the modulith: " + applicationContext.getBeansOfType(type).keySet());
    }

    @ParameterizedTest(name = "{0} {1} is denied")
    @CsvSource(delimiter = '|', value = {
        "GET|/zaas/api/v1/auth/keys/public/all",
        "GET|/zaas/api/v1/auth/keys/public/current",
        "DELETE|/zaas/api/v1/auth/access-token/revoke/tokens/user",
        "POST|/zaas/scheme/ticket",
        "POST|/zaas/auth/check",
        "POST|/zaas/authentication"
    })
    void everyLegacyZaasPathIsDenied(String method, String path) {
        given()
            .redirects().follow(false)
        .when()
            .request(method, basePath + path)
        .then()
            .statusCode(403);
    }

    @Test
    void theZaasSpringDocGroupIsNotPublished() {
        Response swaggerConfig = given()
        .when()
            .get(basePath + "/v3/api-docs/swagger-config");

        assertEquals(200, swaggerConfig.statusCode());
        List<String> groups = swaggerConfig.jsonPath().getList("urls.name");
        assertFalse(groups.contains("zaas"), "The springdoc groups still list zaas: " + groups);

        Response zaasDocument = given()
        .when()
            .get(basePath + "/v3/api-docs/zaas");

        assertTrue(zaasDocument.statusCode() != 200,
            "The zaas OpenAPI document is still served with " + zaasDocument.statusCode());
        assertFalse(zaasDocument.asString().contains("\"openapi\""),
            "The zaas OpenAPI document is still served: " + zaasDocument.asString());
    }

}
