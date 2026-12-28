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

import io.restassured.http.ContentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_FORBIDDEN;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Endpoints that modify data require {@code UPDATE} access to the {@code ZOWE APIML.SERVICES} resource.
 * {@code READ} access alone, which is enough to obtain information about services, must be rejected.
 * <p>
 * No {@code @Nested} classes here: with {@code @DirtiesContext} on {@link AcceptanceTest} a nested class starts a
 * second context on the fixed port while the outer one is still running.
 */
@AcceptanceTest
class ServicesResourceAccessLevelTest extends AcceptanceTestWithMockServices {

    private static final String USER = "USER";
    private static final String PASSWORD = "validPassword";
    private static final String RESOURCE_CLASS = "ZOWE";
    private static final String RESOURCE_NAME = "APIML.SERVICES";

    private static final String REVOKE_FOR_USER = "/gateway/api/v1/auth/access-token/revoke/tokens/user";
    private static final String REVOKE_FOR_SCOPE = "/gateway/api/v1/auth/access-token/revoke/tokens/scope";
    private static final String STATIC_API = "/apicatalog/api/v1/static-api/";

    @MockitoBean(name = "safResourceAccessVerifying")
    private SafResourceAccessVerifying safResourceAccessVerifying;

    @BeforeEach
    void setUp() throws Exception {
        mockZosmfSuccess();
    }

    private void givenAccess(boolean read, boolean update) {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq(RESOURCE_CLASS), eq(RESOURCE_NAME), eq("READ")))
            .thenReturn(read);
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq(RESOURCE_CLASS), eq(RESOURCE_NAME), eq("UPDATE")))
            .thenReturn(update);
    }

    private void verifyUpdateChecked() {
        verify(safResourceAccessVerifying).hasSafResourceAccess(any(), eq(RESOURCE_CLASS), eq(RESOURCE_NAME), eq("UPDATE"));
    }

    private void revoke(String path, String body, int expectedStatus) {
        given()
            .auth().preemptive().basic(USER, PASSWORD)
            .contentType(ContentType.JSON)
            .body(body)
        .when()
            .delete(basePath + path)
        .then()
            .statusCode(expectedStatus);
    }

    @Test
    void givenReadAccessOnly_whenRevokeTokensForUser_thenForbidden() {
        givenAccess(true, false);

        revoke(REVOKE_FOR_USER, "{\"userId\": \"someUser\"}", SC_FORBIDDEN);

        verifyUpdateChecked();
    }

    @Test
    void givenReadAccessOnly_whenRevokeTokensForScope_thenForbidden() {
        givenAccess(true, false);

        revoke(REVOKE_FOR_SCOPE, "{\"serviceId\": \"someService\"}", SC_FORBIDDEN);

        verifyUpdateChecked();
    }

    @Test
    void givenUpdateAccess_whenRevokeTokensForUser_thenNoContent() {
        givenAccess(true, true);

        revoke(REVOKE_FOR_USER, "{\"userId\": \"someUser\"}", SC_NO_CONTENT);
    }

    @Test
    void givenUpdateAccess_whenRevokeTokensForScope_thenNoContent() {
        givenAccess(true, true);

        revoke(REVOKE_FOR_SCOPE, "{\"serviceId\": \"someService\"}", SC_NO_CONTENT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"generate", "override"})
    void givenReadAccessOnly_whenChangeStaticDefinition_thenForbidden(String operation) {
        givenAccess(true, false);

        given()
            .auth().preemptive().basic(USER, PASSWORD)
            .header("Service-Id", "someservice")
            .contentType(ContentType.JSON)
            .body("\"services: []\"")
        .when()
            .post(basePath + STATIC_API + operation)
        .then()
            .statusCode(SC_FORBIDDEN);

        verifyUpdateChecked();
    }

    @Test
    void givenReadAccessOnly_whenDeleteStaticDefinition_thenForbidden() {
        givenAccess(true, false);

        given()
            .auth().preemptive().basic(USER, PASSWORD)
            .header("Service-Id", "someservice")
        .when()
            .delete(basePath + STATIC_API + "delete")
        .then()
            .statusCode(SC_FORBIDDEN);

        verifyUpdateChecked();
    }

}
