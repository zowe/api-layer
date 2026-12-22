/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.util.requests;

import com.jayway.jsonpath.ReadContext;
import io.restassured.RestAssured;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.client.utils.URIBuilder;
import org.zowe.apiml.security.common.config.AuthConfigurationProperties;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.Credentials;
import org.zowe.apiml.util.config.GatewayServiceConfiguration;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.SslContext;

import java.net.URI;
import java.net.URISyntaxException;

import static io.restassured.RestAssured.given;
import static io.restassured.http.ContentType.JSON;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.http.HttpStatus.SC_OK;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.core.Is.is;
import static org.hamcrest.core.IsNot.not;
import static org.zowe.apiml.util.SecurityUtils.*;

@Slf4j
public class GatewayRequests {
    private static final int SHUTDOWN_TIMEOUT_SECONDS = 60;
    private static final GatewayServiceConfiguration gatewayServiceConfiguration = ConfigReader.environmentConfiguration().getGatewayServiceConfiguration();
    private static final Credentials credentials = ConfigReader.environmentConfiguration().getCredentials();
    private static final AuthConfigurationProperties authConfigurationProperties = new AuthConfigurationProperties();

    private final Requests requests = new Requests();
    private final String scheme;
    private final String host;
    private final int port;
    private final String instance;

    public GatewayRequests() {
        this(gatewayServiceConfiguration.getScheme(), gatewayServiceConfiguration.getHost(), gatewayServiceConfiguration.getExternalPort());
    }

    public GatewayRequests(String scheme, String host, int port) {
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());

        this.scheme = scheme;
        this.host = host;
        this.port = port;

        instance = String.format("%s://%s:%s", scheme, host, port);
        log.info("Created gateway requests for: {}", instance);
    }

    public void shutdown() {
        log.info("GatewayRequests#shutdown Instance: {}", instance);

        try {
            if (SslContext.tlsWithoutCert == null) {
                // Not every caller (e.g. GatewayChaoticTest) initializes the SSL contexts itself
                SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
            }

            given()
                .config(SslContext.tlsWithoutCert)
                .contentType(JSON)
                .auth().basic(credentials.getUser(), credentials.getPassword())
            .when()
                .post(getGatewayUriWithPath(Endpoints.SHUTDOWN))
            .then()
                .statusCode(SC_OK);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to shut down gateway " + instance, e);
        }

        await().atMost(SHUTDOWN_TIMEOUT_SECONDS, SECONDS).until(() -> !isUp());
    }

    public boolean isUp() {
        try {
            log.info("GatewayRequests#isUp Instance: {}", instance);

            ReadContext healthResponse = requests.getJson(getGatewayUriWithPath(Endpoints.HEALTH), credentials.getUser(), credentials.getPassword());
            String health = healthResponse.read("$.status");

            return health.equals("UP");
        } catch (Exception | AssertionError e) {
            // The probe intentionally treats "not healthy" as a boolean. During graceful shutdown the health
            // endpoint answers 503, and Requests.getJson's RestAssured status assertion raises an AssertionError
            // (an Error, not an Exception) - catching only Exception let it escape through Awaitility and fail
            // shutdown() with "Expected status code is <200> but was <503>" instead of seeing the gateway as down.
            log.info("GatewayRequests#isUP", e);

            return false;
        }
    }

    public String login() {
        log.info("GatewayRequest#login Default credentials");

        return gatewayToken();
    }

    public String refresh(String token) {
        try {
            log.info("GatewayRequests#refresh Token to be refreshed: {}", token);

            return given()
                .config(SslContext.clientCertValid)
                .cookie(COOKIE_NAME, token)
            .when()
                .post(getGatewayUriWithPath(authConfigurationProperties.getGatewayRefreshEndpoint()))
            .then()
                .statusCode(is(SC_NO_CONTENT))
                .cookie(GATEWAY_TOKEN_COOKIE_NAME, not(is(emptyString())))
                .extract().cookie(GATEWAY_TOKEN_COOKIE_NAME);
        } catch (URISyntaxException e) {
            log.info("GatewayRequests#refresh", e);

            throw new RuntimeException("Incorrect URI");
        }
    }

    public JsonResponse route(String path) {
        try {
            log.info("GatewayRequests#route - {} Instance: {}", path, instance);

            return requests.getJsonResponse(getGatewayUriWithPath(path));
        } catch (URISyntaxException e) {
            log.info("GatewayRequests#route - {}", path, e);

            throw new RuntimeException("Incorrect URI");
        }
    }

    public JsonResponse authenticatedRoute(String path, String jwt, String cookieName) {
        try {
            log.info("GatewayRequests#authenticatedRoute - {} Instance: {}", path, instance);


            log.info("GatewayRequests#authenticatedRoute - {} Token: {}", path, jwt);

            return requests.getJsonResponse(getGatewayUriWithPath(path), jwt, cookieName);
        } catch (URISyntaxException e) {
            log.info("GatewayRequests#route - {}", path, e);

            throw new RuntimeException("Incorrect URI");
        }
    }

    public URI getGatewayUriWithPath(String path) throws URISyntaxException {
        return new URIBuilder()
            .setScheme(scheme)
            .setHost(host)
            .setPort(port)
            .setPath(path)
            .build();
    }
}
