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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.Appender;
import org.apache.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.ApimlApplication;
import org.zowe.apiml.filter.AttlsHttpHandler;
import org.zowe.apiml.product.web.ApimlTomcatCustomizer;
import org.zowe.commons.attls.InboundAttls;

import javax.net.ssl.SSLException;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;

/**
 * AT-TLS behavior for API Catalog endpoints in the modulith. Replaces the two cases of the deleted catalog
 * AttlsConfigTest: catalog endpoints are served by the single modulith AT-TLS handler, so HTTPS requests fail
 * the handshake and plain HTTP requests are rejected with the AT-TLS reason.
 */
@TestInstance(Lifecycle.PER_CLASS)
@ActiveProfiles({"test", "attlsClient", "attlsServer"})
@DirtiesContext
@SpringBootTest(
    classes = ApimlApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@TestPropertySource(properties = "apiml.health.protected=false")
@ExtendWith(MockitoExtension.class)
class ApiCatalogAttlsAcceptanceTest {

    @LocalServerPort
    private int port;

    @Value("${apiml.service.hostname:localhost}")
    private String hostname;

    @Mock
    private Appender<ILoggingEvent> mockedAppender;

    @Captor
    private ArgumentCaptor<LoggingEvent> loggingEventCaptor;

    @MockitoBean
    private ApimlTomcatCustomizer apimlTomcatCustomizer;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(InboundAttls.class, "contexts", new ThreadLocal<>());
    }

    private String getUrl(String scheme, String path) {
        return String.format("%s://%s:%d/%s", scheme, hostname, port, path);
    }

    @Test
    void givenAttlsProfile_whenHttpsRequestToCatalog_thenFailsWithHttps() {
        assertThrows(SSLException.class, () ->
            given()
                .log().all()
            .when()
                .get(getUrl("https", "apicatalog/api/v1/containers"))
            .then()
                .log().all()
        );
    }

    @Test
    void givenAttlsProfile_whenHttpRequestToCatalog_thenRejectedWithAttlsReason() {
        var logger = (Logger) LoggerFactory.getLogger(AttlsHttpHandler.class);
        logger.addAppender(mockedAppender);
        logger.setLevel(Level.ERROR);

        // Prevent use of native code but verify it calls the customizer
        doNothing().when(apimlTomcatCustomizer).customize(any());

        given()
            .log().all()
        .when()
            .get(getUrl("http", "apicatalog/api/v1/containers"))
        .then()
            .log().all()
            .statusCode(HttpStatus.SC_INTERNAL_SERVER_ERROR)
            .body(containsString("org.zowe.apiml.common.internalServerError"));

        verify(mockedAppender, atLeast(1)).doAppend(loggingEventCaptor.capture());
        assertThat(loggingEventCaptor.getAllValues())
            .filteredOn(element -> element.getMessage().contains("Cannot verify AT-TLS status"))
            .isNotEmpty();
    }

}
