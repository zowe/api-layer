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

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.gateway.MockService;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_OK;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

/**
 * A direct (untrusted) client sends forged X-Forwarded-* and Forwarded headers. The gateway must not
 * forward any of the forged values to the service; the headers sent to the service must be derived
 * from the real connection only.
 */
@AcceptanceTest
@TestPropertySource(properties = {
    "apiml.service.corsEnabled=false",
    "apiml.security.forwardHeader.trustedProxies="
})
class ForwardedProxyHeadersTest extends AcceptanceTestWithMockServices {

    private static final String SERVICE_ID = "serviceid1";

    @BeforeAll
    void setUp() {
        mockService(SERVICE_ID).scope(MockService.Scope.CLASS)
            .addEndpoint("/serviceid1/test")
                .responseProvider(he -> MockService.Endpoint.Response.builder()
                    .responseCode(SC_OK)
                    .contentType("application/json")
                    .body("""
                        {"xForwardedFor": %s, "xForwardedPrefix": %s, "xForwardedHost": %s,
                         "xForwardedProto": %s, "xForwardedPort": %s, "forwarded": %s}
                        """.formatted(
                        jsonValue(he.getRequestHeaders().getFirst("X-Forwarded-For")),
                        jsonValue(he.getRequestHeaders().getFirst("X-Forwarded-Prefix")),
                        jsonValue(he.getRequestHeaders().getFirst("X-Forwarded-Host")),
                        jsonValue(he.getRequestHeaders().getFirst("X-Forwarded-Proto")),
                        jsonValue(he.getRequestHeaders().getFirst("X-Forwarded-Port")),
                        jsonValue(he.getRequestHeaders().getFirst("Forwarded"))
                    ))
                    .build())
            .and()
            .start();
    }

    private static String jsonValue(String value) {
        return value == null ? "null" : "\"" + value.replace("\"", "\\\"") + "\"";
    }

    @Test
    void whenUntrustedClientSendsForgedForwardingHeaders_thenOnlyConnectionDerivedValuesReachService() {
        given()
            .log().all()
            .header("X-Forwarded-For", "10.0.0.1")
            .header("X-Forwarded-Prefix", "/test3")
            .header("X-Forwarded-Host", "forged.example.com")
            .header("X-Forwarded-Proto", "http")
            .header("X-Forwarded-Port", "666")
            .header("Forwarded", "for=10.0.0.1;prefix=/test3")
        .when()
            .get(basePath + "/serviceid1/api/v1/test")
        .then()
            .log().all()
            .statusCode(is(SC_OK))
            .body("xForwardedFor", nullValue())
            .body("xForwardedPrefix", nullValue())
            .body("forwarded", nullValue())
            .body("xForwardedHost", equalTo("localhost:" + port))
            .body("xForwardedProto", equalTo("https"))
            .body("xForwardedPort", equalTo(String.valueOf(port)));
    }

}
