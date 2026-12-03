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

import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.i18n.FixedLocaleContextResolver;
import org.springframework.web.server.i18n.LocaleContextResolver;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * This test requires port 10011 available for DS port test
 */
@AcceptanceTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ActiveProfiles({ "test", "ApimlModulithAcceptanceTest", "AvailabilityTest" })
@TestPropertySource(
    properties = {
        "apiml.health.protected=false",
    }
)
class AvailabilityTest extends AcceptanceTestWithBasePath {

    @ParameterizedTest(name = "{0} is available at port {1} with status {2}")
    @CsvSource({
        "Gateway, 0, 200",
        "Discovery, 10011, 200"
    })
    void serviceIsAvailable(String serviceName, int servicePort, int expectedStatus) {
        int actualPort = servicePort == 0 ? port : servicePort;
        await().atMost(60, TimeUnit.SECONDS)
            .pollInterval(1, TimeUnit.SECONDS)
            .ignoreExceptions()
            .untilAsserted(() ->
                given()
                .when()
                    .get("https://localhost:" + actualPort + "/application/info")
                .then()
                    .statusCode(expectedStatus)
                    .header("Strict-Transport-Security", notNullValue())
            );
    }

    @ParameterizedTest
    @ValueSource(ints = {0, DISCOVERY_PORT})
    void rejectsTls12ByDefault(int servicePort) throws IOException {
        var sockets = httpConfig.secureSslContext().getSocketFactory();
        try (var socket = (SSLSocket) sockets.createSocket("localhost", servicePort == 0 ? port : servicePort)) {
            socket.setSoTimeout(5000);
            socket.setEnabledProtocols(new String[] {"TLSv1.2"});
            assertThrows(SSLHandshakeException.class, socket::startHandshake);
        }
    }

    @Profile("AvailabilityTest")
    @TestConfiguration
    public static class TestConfig {

        @Bean
        LocaleContextResolver localeContextResolver() {
            return new FixedLocaleContextResolver();
        }

    }

}
