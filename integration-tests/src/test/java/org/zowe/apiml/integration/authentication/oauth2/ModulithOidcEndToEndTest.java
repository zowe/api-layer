/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.authentication.oauth2;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.apache.http.HttpHeaders;
import org.apache.http.HttpStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.TestWithStartedInstances;
import org.zowe.apiml.util.http.HttpRequestUtils;
import org.zowe.apiml.util.requests.Endpoints;

import java.net.URI;

import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.hasKey;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.zowe.apiml.util.SecurityUtils.GATEWAY_TOKEN_COOKIE_NAME;

/**
 * End-to-end OIDC test against the API Mediation Layer modulith.
 * <p>
 * In the modulith the gateway and the ZAAS endpoints run in a single application, so an API ML token issued
 * for a mapped OIDC user has to be accepted by the gateway's own {@code /gateway/api/v1/auth/query} endpoint.
 * The rest of the OIDC coverage already lives in the same job and is deliberately not repeated here:
 * {@code OidcOauth2Test} validates valid and invalid tokens on the validation endpoint, rejects invalid
 * tokens on the routed schemes, checks the ZSS error paths and issues the API ML token for a mapped user,
 * while {@code ZaasClientIntegrationTest.WhenOidcQuery} exercises {@code validateOidc} through the ZAAS
 * client for both valid and invalid tokens.
 * <p>
 * The contract for a valid OIDC token of a user that has no mainframe identity mapping is an open
 * decision (see the review of zowe/api-layer#5106). Therefore this class intentionally does not assert
 * what happens for the unmapped token - neither the status code of the validate endpoint nor the
 * headers/cookies issued by the gateway - until the contract is signed off.
 */
@Tag("OidcOauth2Test")
class ModulithOidcEndToEndTest implements TestWithStartedInstances {

    private static final URI ZOWE_JWT_ENDPOINT = HttpRequestUtils.getUriFromGateway(Endpoints.ZOWE_JWT_REQUEST);
    private static final URI QUERY_ENDPOINT = HttpRequestUtils.getUriFromGateway(Endpoints.ROUTED_QUERY);

    /**
     * Valid OIDC access token of a user with a defined mainframe identity mapping. The OIDC provider
     * and the user credentials are passed to the test run as system properties (see the
     * CITestsZaasModulith job in .github/workflows/integration-tests.yml).
     */
    private static final String VALID_TOKEN = SecurityUtils.validOidcAccessToken(true);

    @BeforeAll
    static void init() {
        RestAssured.useRelaxedHTTPSValidation();
    }

    @Test
    void whenMappedUserCallsService_thenIssuedApimlTokenIsAcceptedByAuthQuery() {
        Response response = given()
            .contentType(ContentType.JSON)
            .header(HttpHeaders.AUTHORIZATION, ApimlConstants.BEARER_AUTHENTICATION_PREFIX + " " + VALID_TOKEN)
        .when()
            .get(ZOWE_JWT_ENDPOINT)
        .then()
            .statusCode(HttpStatus.SC_OK)
            .body("headers", not(hasKey("x-zowe-auth-failure")))
            .body("cookies", hasKey(GATEWAY_TOKEN_COOKIE_NAME))
            .body("cookies." + GATEWAY_TOKEN_COOKIE_NAME, not(is(VALID_TOKEN)))
            .extract().response();

        String apimlToken = response.jsonPath().getString("cookies." + GATEWAY_TOKEN_COOKIE_NAME);
        assertNotNull(apimlToken, "The gateway must issue an API ML token for the mapped OIDC user");

        given()
            .cookie(GATEWAY_TOKEN_COOKIE_NAME, apimlToken)
        .when()
            .get(QUERY_ENDPOINT)
        .then()
            .statusCode(HttpStatus.SC_OK)
            .body("userId", not(emptyOrNullString()));
    }
}
