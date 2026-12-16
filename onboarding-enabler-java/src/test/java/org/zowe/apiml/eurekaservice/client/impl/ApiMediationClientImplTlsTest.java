/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.eurekaservice.client.impl;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zowe.apiml.eurekaservice.client.ApiMediationClient;
import org.zowe.apiml.config.ApiInfo;
import org.zowe.apiml.eurekaservice.client.config.ApiMediationServiceConfig;
import org.zowe.apiml.eurekaservice.client.config.Route;
import org.zowe.apiml.eurekaservice.client.config.Ssl;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The enabler has to load the configured trust store whenever it verifies the Discovery Service certificate,
 * including the non-strict mode (verify the chain, do not check the hostname) - the mode Zowe runs in by default.
 * <p>
 * Every case below talks real TLS to a local HTTPS server whose certificate is signed by the local service CA.
 * The JVM default trust store does not contain that CA, so a case passes only when the enabler actually loaded the
 * configured trust store. A registration that never reached the server is exactly the production symptom: the
 * enabler logs at DEBUG and the caller is told nothing.
 */
class ApiMediationClientImplTlsTest {

    private static final char[] PASSWORD = "password".toCharArray();
    private static final String KEYSTORE = "../keystore/service/service.keystore.p12";
    private static final String TRUSTSTORE = "../keystore/service/service.truststore.p12";

    private HttpsServer server;
    private final AtomicInteger registrations = new AtomicInteger();

    @BeforeEach
    void startDiscoveryService() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (var in = new FileInputStream(KEYSTORE)) {
            keyStore.load(in, PASSWORD);
        }
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance("SunX509");
        keyManagers.init(keyStore, PASSWORD);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), null, null);

        server = HttpsServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        server.createContext("/eureka", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            int status;
            if ("POST".equals(method) && path.startsWith("/eureka/apps/")) {
                registrations.incrementAndGet();
                status = 204;
            } else if (path.equals("/eureka/apps/delta")) {
                // The client falls back to a full fetch, which this handler serves.
                status = 404;
            } else if ("GET".equals(method) && path.equals("/eureka/apps")) {
                byte[] body = ("{\"applications\":{\"versions__delta\":\"1\",\"apps__hashcode\":\"UP_0_\","
                    + "\"application\":[]}}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
                return;
            } else {
                status = 200;
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopDiscoveryService() {
        server.stop(0);
    }

    private ApiMediationServiceConfig config(String host, boolean verify, boolean nonStrict) {
        Ssl ssl = new Ssl(true, verify, nonStrict, "TLSv1.2", "localhost", PASSWORD,
            KEYSTORE, PASSWORD, "PKCS12",
            TRUSTSTORE, PASSWORD, "PKCS12");
        return ApiMediationServiceConfig.builder()
            .serviceId("probe")
            .baseUrl("https://localhost:1/probe")
            .healthCheckRelativeUrl("")
            .homePageRelativeUrl("")
            .statusPageRelativeUrl("")
            .discoveryServiceUrls(Collections.singletonList(
                "https://" + host + ":" + server.getAddress().getPort() + "/eureka"))
            .ssl(ssl)
            .apiInfo(List.of(new ApiInfo("org.zowe.enabler.java", "api/v1", "1.0.0", "https://localhost:1/api-doc", null, null)))
            .routes(List.of(new Route("api/v1", "/api/v1")))
            .serviceIpAddress("127.0.0.1")
            .build();
    }

    @ParameterizedTest(name = "verify={0}, nonStrict={1} registers through TLS")
    @CsvSource({
        "true, false",
        "true, true",
        "false, false"
    })
    void givenVerifySslCertificatesOfServices_whenRegister_thenTheTrustStoreIsLoadedAndRegistrationArrives(
        boolean verify, boolean nonStrict
    ) throws IOException {
        // The certificate carries DNS:localhost only. With strict hostname verification the registry has to be
        // addressed by the name it was issued for; without it the address the socket connects to is irrelevant.
        String host = verify && !nonStrict ? "localhost" : "127.0.0.1";
        ApiMediationClient client = new ApiMediationClientImpl();
        try {
            client.register(config(host, verify, nonStrict));
            assertTrue(registrations.get() > 0,
                "No registration reached the Discovery Service over TLS (verify=" + verify
                    + ", nonStrict=" + nonStrict + ")");
        } catch (Exception e) {
            throw new AssertionError("Registration with verify=" + verify + ", nonStrict=" + nonStrict
                + " failed: " + e, e);
        } finally {
            client.unregister();
        }
    }
}
