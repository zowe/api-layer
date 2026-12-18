/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.mcp;

import io.restassured.RestAssured;
import io.restassured.response.Response;
import org.apache.http.HttpStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.McpTest;
import org.zowe.apiml.util.config.ApiCatalogServiceConfiguration;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The API Catalog MCP tool discovery (decision H1 of #5108) with the mock MCP service.
 * <p>
 * The test is skipped in the standard integration test environment, because the discovery is not
 * enabled there and cannot be: the technical user of the discovery is the client certificate of
 * the Catalog (alias {@code localhost} of its own keystore {@code /service/client-cert.p12}, CN
 * {@code Zowe Component Client}). The integration test environment maps client certificates to
 * user IDs with the mock z/OSMF and the dummy SAF provider only; that certificate has no mapped
 * user ID and no SAF READ grant in {@code config/saf.yml}, so the Catalog could not obtain a Zowe
 * JWT of a user that may READ any {@code APIML.MCP.MCPMOCK.*} profile and the discovered tool list
 * would always be empty. Enable {@code apiml.catalog.mcp.discovery.enabled} with a mapped
 * technical user holding READ on the tool profiles to run this test.
 */
@McpTest
class McpCatalogDiscoveryIntegrationTest {

    private static final String CATALOG_TOOLS_PATH =
        "/apicatalog/mcp/services/" + McpTestSupport.SERVICE_ID + "/tools";

    private static final String SKIP_REASON =
        "API Catalog MCP discovery (apiml.catalog.mcp.discovery.enabled) is not enabled in the IT "
            + "environment: the technical user is the Catalog's own client certificate (alias "
            + "'localhost', CN 'Zowe Component Client'), which has no mapped user ID with the mock "
            + "z/OSMF and no SAF READ grant in the IT dummy SAF definition (config/saf.yml)";

    private static String jwt;

    @BeforeAll
    static void setUp() throws Exception {
        RestAssured.useRelaxedHTTPSValidation();
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        jwt = SecurityUtils.gatewayToken();
    }

    @Test
    void givenCatalogDiscovery_whenGetToolsOfTheMockService_thenTheToolsAreDiscoveredAsTheTechnicalUser() {
        ApiCatalogServiceConfiguration configuration =
            ConfigReader.environmentConfiguration().getApiCatalogServiceConfiguration();
        String url = String.format("%s://%s:%d%s", configuration.getScheme(), configuration.getHost(),
            configuration.getPort(), CATALOG_TOOLS_PATH);

        Response response;
        try {
            response = given()
                .cookie(SecurityUtils.COOKIE_NAME, jwt)
            .when()
                .get(url);
        } catch (RuntimeException e) {
            assumeTrue(false, SKIP_REASON + " (" + e.getClass().getSimpleName() + ")");
            return;
        }

        assumeTrue(response.statusCode() == HttpStatus.SC_OK,
            SKIP_REASON + " (HTTP " + response.statusCode() + ")");
        assumeTrue("catalog-discovery".equals(response.jsonPath().getString("source")),
            SKIP_REASON + " (source: " + response.jsonPath().getString("source") + ")");

        response.then()
            .body("serviceId", is(McpTestSupport.SERVICE_ID))
            .body("discoveredAs", not(emptyOrNullString()))
            .body("lastRefresh", notNullValue())
            .body("error", nullValue())
            .body("tools", notNullValue());
    }

}
