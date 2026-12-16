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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.integration.authentication.pat.ValidateRequestModel;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.TestWithStartedInstances;
import org.zowe.apiml.util.config.ConfigReaderZaasClient;
import org.zowe.apiml.util.http.HttpRequestUtils;
import org.zowe.apiml.util.requests.Endpoints;
import org.zowe.apiml.zaasclient.exception.ZaasClientException;
import org.zowe.apiml.zaasclient.exception.ZaasConfigurationException;
import org.zowe.apiml.zaasclient.oidc.ZaasOidcValidationResult;
import org.zowe.apiml.zaasclient.service.ZaasClient;
import org.zowe.apiml.zaasclient.service.internal.ZaasClientImpl;

import java.net.URI;

import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.hasKey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.util.SecurityUtils.GATEWAY_TOKEN_COOKIE_NAME;

/**
 * End-to-end OIDC test against the API Mediation Layer modulith.
 * <p>
 * In the modulith the gateway and the ZAAS endpoints run in a single application, so both the REST
 * endpoint {@code /gateway/api/v1/auth/oidc-token/validate} and the ZAAS client (used by the Java
 * enablers) hit the same running instance. The tests verify that:
 * <ul>
 *     <li>a valid OIDC access token is accepted by the validation endpoint with HTTP 204,</li>
 *     <li>the ZAAS client {@code validateOidc} reports the same verdict for valid and invalid tokens,</li>
 *     <li>a mapped OIDC user is authenticated through the gateway and receives an API ML token that
 *     the gateway itself accepts.</li>
 * </ul>
 * <p>
 * The contract for a valid OIDC token of a user that has no mainframe identity mapping is an open
 * decision (see the review of zowe/api-layer#5106). Therefore this class intentionally does not
 * assert what happens for the unmapped token - neither the status code of the validate endpoint nor
 * the headers/cookies issued by the gateway - until the contract is signed off.
 */
@Tag("OidcOauth2Test")
class ModulithOidcEndToEndTest implements TestWithStartedInstances {

    private static final URI VALIDATE_ENDPOINT = HttpRequestUtils.getUriFromGateway(Endpoints.VALIDATE_OIDC_TOKEN);
    private static final URI ZOWE_JWT_ENDPOINT = HttpRequestUtils.getUriFromGateway(Endpoints.ZOWE_JWT_REQUEST);
    private static final URI QUERY_ENDPOINT = HttpRequestUtils.getUriFromGateway(Endpoints.ROUTED_QUERY);

    /**
     * Valid OIDC access token of a user with a defined mainframe identity mapping. The OIDC provider
     * and the user credentials are passed to the test run as system properties (see the
     * CITestsZaasModulith job in .github/workflows/integration-tests.yml).
     */
    private static final String VALID_TOKEN = SecurityUtils.validOidcAccessToken(true);

    private static final String INVALID_TOKEN = "invalid_oidc_token";

    @BeforeAll
    static void init() {
        RestAssured.useRelaxedHTTPSValidation();
    }

    private static ValidateRequestModel validateRequest(String token) {
        ValidateRequestModel request = new ValidateRequestModel();
        request.setToken(token);
        return request;
    }

    private static ZaasClient zaasClient() throws ZaasConfigurationException {
        return new ZaasClientImpl(ConfigReaderZaasClient.getConfigProperties());
    }

    @Nested
    class GivenValidOidcToken {

        @Test
        void whenValidatedOnGateway_thenNoContentIsReturned() {
            Response response = given()
                .contentType(ContentType.JSON)
                .body(validateRequest(VALID_TOKEN))
            .when()
                .post(VALIDATE_ENDPOINT);

            assertEquals(HttpStatus.SC_NO_CONTENT, response.statusCode());
            assertTrue(response.asString().isEmpty(), "The validation endpoint must not return a body for a valid token");
        }

        @Test
        void whenValidatedByZaasClient_thenTokenIsReportedAsValid() throws ZaasClientException, ZaasConfigurationException {
            ZaasOidcValidationResult result = zaasClient().validateOidc(VALID_TOKEN);

            assertNotNull(result, "The ZAAS client must return a validation result");
            assertTrue(result.isValid(), "The ZAAS client must accept a valid OIDC token validated by the modulith");
        }

        @Test
        void whenMappedUserCallsService_thenApimlTokenIsIssuedAndAccepted() {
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

    @Nested
    class GivenInvalidOidcToken {

        @Test
        void whenValidatedOnGateway_thenUnauthorizedIsReturned() {
            given()
                .contentType(ContentType.JSON)
                .body(validateRequest(INVALID_TOKEN))
            .when()
                .post(VALIDATE_ENDPOINT)
            .then()
                .statusCode(HttpStatus.SC_UNAUTHORIZED);
        }

        @Test
        void whenValidatedByZaasClient_thenTokenIsReportedAsInvalid() throws ZaasClientException, ZaasConfigurationException {
            ZaasOidcValidationResult result = zaasClient().validateOidc(INVALID_TOKEN);

            assertNotNull(result, "The ZAAS client must return a validation result");
            assertFalse(result.isValid(), "The ZAAS client must reject an invalid OIDC token");
        }
    }
}
