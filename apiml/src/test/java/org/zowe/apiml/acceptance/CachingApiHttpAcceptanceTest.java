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
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.util.config.SslContext;
import org.zowe.apiml.util.config.SslContextConfigurer;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_CONFLICT;
import static org.apache.http.HttpStatus.SC_CREATED;
import static org.apache.http.HttpStatus.SC_FORBIDDEN;
import static org.apache.http.HttpStatus.SC_NO_CONTENT;
import static org.apache.http.HttpStatus.SC_NOT_FOUND;
import static org.apache.http.HttpStatus.SC_OK;
import static org.apache.http.HttpStatus.SC_BAD_REQUEST;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

/**
 * Exercises the caching REST API over HTTP through the single modulith application, backed by the
 * embedded Infinispan storage. It replaces the deleted InMemoryFunctionalTest: the API surface, the
 * client certificate boundary and the map/query endpoints are asserted end to end.
 */
@AcceptanceTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "caching.storage.maxQueryKeys=2")
class CachingApiHttpAcceptanceTest extends AcceptanceTestWithBasePath {

    private static final String CLIENT_CERT_KEYSTORE = "../keystore/client/client-certs.p12";
    private static final String CACHE_PATH = "/cachingservice/api/v1";
    private static final String SERVICE_ID_HEADER = "X-CS-Service-ID";

    @Value("${server.ssl.keyPassword}")
    char[] keystorePassword;

    @Value("${server.ssl.keyStore}")
    String keystore;

    @BeforeAll
    void initSsl() throws Exception {
        if (SslContext.isInitialized()) {
            SslContext.reset();
        }
        SslContext.prepareSslAuthentication(new SslContextConfigurer(keystorePassword, CLIENT_CERT_KEYSTORE, keystore));
    }

    private String url(String endpoint) {
        return basePath + CACHE_PATH + endpoint;
    }

    private RequestSpecification authenticated(String serviceId) {
        return given()
            .config(SslContext.clientCertApiml)
            .header(SERVICE_ID_HEADER, serviceId);
    }

    private void clearService(String serviceId) {
        authenticated(serviceId)
            .when()
            .delete(url("/cache"))
            .then()
            .statusCode(SC_OK);
    }

    @AfterAll
    void resetSsl() {
        SslContext.reset();
    }

    @Test
    void givenAuthenticatedClient_whenCrudLifecycle_thenEntriesAreManaged() {
        String serviceId = "crud";
        clearService(serviceId);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"key\":\"key1\",\"value\":\"value1\"}")
        .when()
            .post(url("/cache"))
        .then()
            .statusCode(SC_CREATED);

        authenticated(serviceId)
        .when()
            .get(url("/cache"))
        .then()
            .statusCode(SC_OK)
            .body("key1.key", is("key1"))
            .body("key1.value", is("value1"));

        authenticated(serviceId)
        .when()
            .get(url("/cache/key1"))
        .then()
            .statusCode(SC_OK)
            .body("key", is("key1"))
            .body("value", is("value1"));

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"key\":\"key1\",\"value\":\"value2\"}")
        .when()
            .put(url("/cache"))
        .then()
            .statusCode(SC_NO_CONTENT);

        authenticated(serviceId)
        .when()
            .get(url("/cache/key1"))
        .then()
            .statusCode(SC_OK)
            .body("value", is("value2"));

        authenticated(serviceId)
        .when()
            .delete(url("/cache/key1"))
        .then()
            .statusCode(SC_NO_CONTENT);

        authenticated(serviceId)
        .when()
            .get(url("/cache/key1"))
        .then()
            .statusCode(SC_NOT_FOUND)
            .body("messages[0].messageNumber", is("ZWECS131E"));
    }

    @Test
    void givenExistingKey_whenCreatingSameKey_thenConflictAndOtherServiceIsIsolated() {
        String serviceId = "collision";
        String otherServiceId = "collision-other";
        clearService(serviceId);
        clearService(otherServiceId);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"key\":\"key1\",\"value\":\"value1\"}")
        .when()
            .post(url("/cache"))
        .then()
            .statusCode(SC_CREATED);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"key\":\"key1\",\"value\":\"value2\"}")
        .when()
            .post(url("/cache"))
        .then()
            .statusCode(SC_CONFLICT)
            .body("messages[0].messageNumber", is("ZWECS133E"));

        authenticated(serviceId)
        .when()
            .get(url("/cache/key1"))
        .then()
            .statusCode(SC_OK)
            .body("value", is("value1"));

        authenticated(otherServiceId)
            .contentType(ContentType.JSON)
            .body("{\"key\":\"key1\",\"value\":\"value2\"}")
        .when()
            .post(url("/cache"))
        .then()
            .statusCode(SC_CREATED);

        authenticated(otherServiceId)
        .when()
            .get(url("/cache/key1"))
        .then()
            .statusCode(SC_OK)
            .body("value", is("value2"));

        authenticated(serviceId)
        .when()
            .get(url("/cache/key1"))
        .then()
            .statusCode(SC_OK)
            .body("value", is("value1"));
    }

    @Test
    void givenNoClientCertificate_whenCallingCacheApi_thenForbiddenEvenWithServiceHeader() {
        String serviceId = "header-only";
        clearService(serviceId);

        given()
            .contentType(ContentType.JSON)
            .header(SERVICE_ID_HEADER, serviceId)
            .body("{\"key\":\"spoofed\",\"value\":\"spoofed\"}")
        .when()
            .post(url("/cache"))
        .then()
            .statusCode(SC_FORBIDDEN);

        given()
            .header(SERVICE_ID_HEADER, serviceId)
        .when()
            .get(url("/cache"))
        .then()
            .statusCode(SC_FORBIDDEN);

        authenticated(serviceId)
        .when()
            .get(url("/cache/spoofed"))
        .then()
            .statusCode(SC_NOT_FOUND)
            .body("messages[0].messageNumber", is("ZWECS131E"));
    }

    @Test
    void givenStoredMapItems_whenQueryingByKeys_thenOnlyExistingItemsAreReturned() {
        String serviceId = "query";
        clearService(serviceId);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"key\":\"storedKey\",\"value\":\"storedValue\"}")
        .when()
            .post(url("/cache-list/testMaps"))
        .then()
            .statusCode(SC_CREATED);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"testMaps\":[\"storedKey\",\"missingKey\"]}")
        .when()
            .post(url("/cache-query"))
        .then()
            .statusCode(SC_OK)
            .body("testMaps.storedKey", is("storedValue"))
            .body("testMaps", not(hasKey("missingKey")))
            .body("testMaps.size()", is(1));
    }

    @Test
    void givenQueryOverConfiguredLimit_whenQueryingCache_thenRejected() {
        String serviceId = "query-limit";
        clearService(serviceId);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"testMaps\":[\"a\",\"b\"]}")
        .when()
            .post(url("/cache-query"))
        .then()
            .statusCode(SC_OK);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"testMaps\":[\"a\",\"b\"],\"otherMaps\":[\"c\"]}")
        .when()
            .post(url("/cache-query"))
        .then()
            .statusCode(SC_BAD_REQUEST)
            .body("messages[0].messageNumber", is("ZWECS130E"));
    }

    @Test
    void givenMissingKey_whenUpdatingEntry_thenNotFound() {
        String serviceId = "update-missing";
        clearService(serviceId);

        authenticated(serviceId)
            .contentType(ContentType.JSON)
            .body("{\"key\":\"absent\",\"value\":\"value\"}")
        .when()
            .put(url("/cache"))
        .then()
            .statusCode(SC_NOT_FOUND)
            .body("messages[0].messageNumber", is("ZWECS131E"));
    }

}
