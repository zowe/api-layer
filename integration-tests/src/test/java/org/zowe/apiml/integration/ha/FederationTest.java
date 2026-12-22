/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.ha;

import io.restassured.RestAssured;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.util.TestWithStartedInstances;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.GatewayServiceConfiguration;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.http.HttpStatus.SC_OK;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the federation routing between two API ML nodes sharing one Discovery service.
 * <p>
 * Each of the nodes registers itself in Discovery with its own {@code apiml.service.apimlId}
 * ({@code apiml1} for the {@code apiml} node and {@code apiml2} for the {@code apiml-2} node - see the
 * CITestsHaFederation job in .github/workflows/integration-tests.yml). The gateway of one node
 * exposes the routing rules of the other node as a target domain, selectable either by the
 * {@code X-Forward-To} header or by the {@code /<domain>} path prefix.
 * <p>
 * The test covers the gaps left after the multi-service removal: two target domains, routing by the URL
 * prefix, an invalid target and client certificate identity at the destination. The requests are sent
 * to the first node so that the {@code apiml2} domain is served by the peer node. The endpoints on the
 * discoverable client report the connecting gateway address and the forwarded certificate identity.
 */
@Tag("FederationTest")
class FederationTest implements TestWithStartedInstances {

    private static final String HEADER_X_FORWARD_TO = "X-Forward-To";
    private static final String DOMAIN_ONE = "apiml1";
    private static final String DOMAIN_TWO = "apiml2";
    private static final String UNKNOWN_DOMAIN = "unknown-domain";
    private static final String REQUEST_INFO = "/discoverableclient/api/v1/request";
    private static final String X509 = "/discoverableclient/api/v1/x509";

    private static final GatewayServiceConfiguration GATEWAY = ConfigReader.environmentConfiguration().getGatewayServiceConfiguration();
    private static final String[] GATEWAY_HOSTS = GATEWAY.getHost().split(",");
    private static final List<String> DOMAINS = List.of(DOMAIN_ONE, DOMAIN_TWO);

    @BeforeAll
    static void init() throws Exception {
        assertTrue(GATEWAY_HOSTS.length > 1, "Federation requires two gateway hosts");
        RestAssured.useRelaxedHTTPSValidation();
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
    }

    private static String gatewayUrl(String path) {
        String gatewayHost = GATEWAY_HOSTS[0];
        return String.format("%s://%s:%d%s", GATEWAY.getScheme(), gatewayHost, GATEWAY.getPortForHost(gatewayHost), path);
    }

    private static Map<String, String> remoteAddressesByDomain(String pathPrefix) {
        Map<String, String> addresses = new java.util.LinkedHashMap<>();
        for (String domain : DOMAINS) {
            addresses.put(domain, given()
                .header(HEADER_X_FORWARD_TO, domain)
            .when()
                .get(gatewayUrl(pathPrefix + REQUEST_INFO))
            .then()
                .statusCode(SC_OK)
                .extract().path("remoteAddr").toString());
        }
        return addresses;
    }

    @Nested
    class GivenFederatedNodes {

        @Nested
        class WhenSelectingTheDomainByHeader {

            @Test
            void givenEitherDomain_thenRequestIsRoutedThroughThatDomain() {
                Map<String, String> gatewayAddresses = remoteAddressesByDomain("");
                for (String domain : DOMAINS) {
                    given()
                        .header(HEADER_X_FORWARD_TO, domain)
                    .when()
                        .get(gatewayUrl(REQUEST_INFO))
                    .then()
                        .statusCode(SC_OK)
                        .body("remoteAddr", is(gatewayAddresses.get(domain)));
                }
                assertNotEquals(gatewayAddresses.get(DOMAIN_ONE), gatewayAddresses.get(DOMAIN_TWO),
                    "The discoverable client must be able to distinguish the gateways by address");
            }

            @Test
            void givenUnknownDomain_thenNotFound() {
                given()
                    .header(HEADER_X_FORWARD_TO, UNKNOWN_DOMAIN)
                .when()
                    .get(gatewayUrl(REQUEST_INFO))
                .then()
                    .statusCode(SC_NOT_FOUND);
            }
        }

        @Nested
        class WhenSelectingTheDomainByPathPrefix {

            @Test
            void givenEitherDomainPrefix_thenRequestIsRoutedThroughThatDomain() {
                Map<String, String> gatewayAddresses = new java.util.LinkedHashMap<>();
                for (String domain : DOMAINS) {
                    String remoteAddr = given()
                        .header(HEADER_X_FORWARD_TO, domain)
                    .when()
                        .get(gatewayUrl(REQUEST_INFO))
                    .then()
                        .statusCode(SC_OK)
                        .extract().path("remoteAddr").toString();
                    gatewayAddresses.put(domain, remoteAddr);
                    given()
                    .when()
                        .get(gatewayUrl("/" + domain + REQUEST_INFO))
                    .then()
                        .statusCode(SC_OK)
                        .body("remoteAddr", is(remoteAddr));
                }
                assertNotEquals(gatewayAddresses.get(DOMAIN_ONE), gatewayAddresses.get(DOMAIN_TWO),
                    "The discoverable client must be able to distinguish the gateways by address");
            }

            @Test
            void givenUnknownDomainPrefix_thenNotFound() {
                given()
                .when()
                    .get(gatewayUrl("/" + UNKNOWN_DOMAIN + REQUEST_INFO))
                .then()
                    .statusCode(SC_NOT_FOUND);
            }
        }

        @Nested
        class WhenClientCertificateIsPresented {

            @Test
            void givenRequestRoutedToPeerDomain_thenIdentityOfClientIsPreserved() {
                given()
                    .config(SslContext.clientCertValid)
                .when()
                    .get(gatewayUrl("/" + DOMAIN_TWO + X509))
                .then()
                    .statusCode(SC_OK)
                    .body("cn", is("APIMTST"))
                    .body("dn", startsWith("CN=APIMTST"));
            }
        }
    }
}
