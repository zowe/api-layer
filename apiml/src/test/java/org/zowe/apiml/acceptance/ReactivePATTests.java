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

import java.net.URI;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@AcceptanceTest
public class ReactivePATTests extends AcceptanceTestWithMockServices {

    private static final String GENERATE_PAT_ENDPOINT = "/gateway/api/v1/auth/access-token/generate";

    @BeforeEach
    void setUp() throws Exception {
        mockZosmfSuccess();
    }

    @Test
    void generatePAT_Success() {
        var token = given()
            .auth().preemptive().basic("USER", "validPassword")
            .body("""
            {
                "scopes": ["gateway"],
                "validity": 90
            }
            """)
            .contentType(ContentType.JSON)
        .when()
            .post(URI.create(basePath + GENERATE_PAT_ENDPOINT))
        .then()
            .statusCode(200)
        .extract()
            .body()
            .asString();

        assertNotNull(token);
        assertFalse(token.isEmpty());
    }

    @Test
    void givenOneDayValidity_whenGeneratingPAT_thenSuccess() {
        var token = given()
            .auth().preemptive().basic("USER", "validPassword")
            .body("""
            {
                "scopes": ["gateway"],
                "validity": 1
            }
            """)
            .contentType(ContentType.JSON)
        .when()
            .post(URI.create(basePath + GENERATE_PAT_ENDPOINT))
        .then()
            .statusCode(200)
        .extract()
            .body()
            .asString();

        assertNotNull(token);
        assertFalse(token.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -5})
    void givenNonPositiveValidity_whenGeneratingPAT_thenBadRequest(int validity) {
        given()
            .auth().preemptive().basic("USER", "validPassword")
            .body("""
            {
                "scopes": ["gateway"],
                "validity": %d
            }
            """.formatted(validity))
            .contentType(ContentType.JSON)
        .when()
            .post(URI.create(basePath + GENERATE_PAT_ENDPOINT))
        .then()
            .statusCode(400)
            .body("messages[0].messageNumber", is("ZWEAT613E"),
                "messages[0].messageContent", containsString(String.valueOf(validity)));
    }

    @Test
    void givenOmittedValidity_whenGeneratingPAT_thenBadRequest() {
        given()
            .auth().preemptive().basic("USER", "validPassword")
            .body("""
            {
                "scopes": ["gateway"]
            }
            """)
            .contentType(ContentType.JSON)
        .when()
            .post(URI.create(basePath + GENERATE_PAT_ENDPOINT))
        .then()
            .log().ifValidationFails()
            .statusCode(400)
            .body("messages[0].messageNumber", is("ZWEAT613E"),
                "messages[0].messageContent", containsString("0"));
    }

    /**
     * Jackson rejects an explicit null for the primitive `validity` field before the controller runs,
     * so the response is the generic deserialization error rather than ZWEAT613E. It is still a 400.
     */
    @Test
    void givenNullValidity_whenGeneratingPAT_thenBadRequest() {
        given()
            .auth().preemptive().basic("USER", "validPassword")
            .body("{\"scopes\":[\"gateway\"],\"validity\":null}")
            .contentType(ContentType.JSON)
        .when()
            .post(URI.create(basePath + GENERATE_PAT_ENDPOINT))
        .then()
            .log().ifValidationFails()
            .statusCode(400)
            .body("error", is("Failed to deserialize the request body"));
    }

}
