/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.functional.apicatalog;

import io.restassured.RestAssured;
import io.restassured.config.RestAssuredConfig;
import io.restassured.config.SSLConfig;
import io.restassured.specification.RequestSpecification;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.connector.Connector;
import org.apache.commons.lang3.StringUtils;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.zowe.apiml.util.SecurityUtils;
import org.zowe.apiml.util.categories.CatalogTest;
import org.zowe.apiml.util.categories.TestsNotMeantForZowe;
import org.zowe.apiml.util.config.ConfigReader;
import org.zowe.apiml.util.config.ItSslConfigFactory;
import org.zowe.apiml.util.config.RandomPorts;
import org.zowe.apiml.util.config.SslContext;
import org.zowe.apiml.util.service.DiscoveryUtils;
import org.zowe.apiml.util.service.VirtualService;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Date;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.apache.http.HttpStatus.SC_OK;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zowe.apiml.util.SecurityUtils.getConfiguredSslConfig;
import static org.zowe.apiml.util.http.HttpRequestUtils.getUriFromGateway;

/**
 * Black-box tests for zowe/api-layer#5158: when the API Catalog fetches the OpenAPI document of a service
 * ({@code apiml.apiInfo.*.swaggerUrl}) on behalf of a signed-in user, it forwards that user's API ML JWT.
 * <p>
 * A stub service {@code gh5158tokenstub} registers with the Discovery Service and serves its OpenAPI document
 * over HTTPS (certificate signed by the local service CA for {@code test.hostname}). It records every request,
 * including the TLS client certificate, and answers 401 unless the request carries an API ML JWT (cookie
 * {@code apimlAuthenticationToken} or {@code Authorization: Bearer}). The tests assert what the stub received,
 * not only what the Catalog answered. The story leaves the token form open (Q1): either carrier satisfies the
 * positive tests.
 * <p>
 * Expected until the feature lands: the two "receives the user token" cases fail, every control passes.
 */
@CatalogTest
@TestsNotMeantForZowe
@Slf4j
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApiCatalogApiDocUserTokenTest {

    private static final boolean IS_MODULITH_ENABLED = Boolean.getBoolean("environment.modulith");

    private static final String TOKEN_STUB_ID = "gh5158tokenstub";
    private static final String HTTP_STUB_ID = "gh5158httpstub";
    private static final String API_DOC_PATH = "/gh5158/api-doc";
    private static final String CATALOG_APIDOC = "/apicatalog/api/v1/apidoc/";

    private static final String STUB_ALIAS = "gh5158stub";
    private static final char[] STUB_PASSWORD = "password".toCharArray();
    private static final String CA_ALIAS = "service-ca";
    private static final char[] CA_PASSWORD =
        System.getProperty("apiml.keystore.caPassword", "local_ca_password").toCharArray();

    private static final String OPENAPI_DOCUMENT = """
        {"openapi":"3.0.1","info":{"title":"gh5158 stub","version":"1.0.0"},
         "servers":[{"url":"/api/v1"}],
         "paths":{"/hello":{"get":{"responses":{"200":{"description":"ok"}}}}}}
        """;

    private static final Duration DISCOVERY_TIMEOUT = Duration.ofMinutes(3);

    /**
     * Calls to the Catalog carry no TLS client certificate, so the only user credential is the one under test.
     * The global RestAssured config keeps the service certificate for the stubs' Eureka registration and heartbeats.
     */
    private static final RestAssuredConfig NO_CLIENT_CERTIFICATE =
        RestAssuredConfig.config().sslConfig(SSLConfig.sslConfig().relaxedHTTPSValidation());

    private final String hostname = System.getProperty("test.hostname", "localhost");

    private ApiDocServlet tokenStub;
    private VirtualService tokenService;

    private String jwt;

    @BeforeAll
    void startStubs() throws Exception {
        SslContext.prepareSslAuthentication(ItSslConfigFactory.integrationTests());
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());

        // RandomPorts.generateUniquePorts(1) fails on a null-seeded array; ask for two.
        int port = RandomPorts.generateUniquePorts(2).get(0);

        tokenStub = new ApiDocServlet(true);
        tokenService = stubService(TOKEN_STUB_ID, port, "https", tokenStub);
        enableTls(tokenService, hostname);
        tokenService.start();

        jwt = SecurityUtils.gatewayToken();

        // The stub is not routable through the Gateway (it speaks TLS on a port registered as non-secure),
        // so readiness is "the Catalog found the instance and called its swaggerUrl".
        awaitCatalogFetches(TOKEN_STUB_ID, tokenStub);
    }

    @AfterAll
    void stopStubs() {
        try {
            if (tokenService != null) {
                tokenService.close();
            }
        } catch (Exception e) {
            log.debug("Could not stop the stub service", e);
        }
    }

    @BeforeEach
    void resetStubs() {
        RestAssured.config = RestAssured.config().sslConfig(getConfiguredSslConfig());
        tokenStub.seen.clear();
    }

    static Stream<Arguments> userTokenCarriers() {
        return Stream.of(
            Arguments.of("apimlAuthenticationToken cookie",
                (UnaryOperator<RequestSpecification>) (given) -> given.cookie(SecurityUtils.COOKIE_NAME, SecurityUtils.gatewayToken())),
            Arguments.of("Authorization: Bearer header",
                (UnaryOperator<RequestSpecification>) (given) -> given.header("Authorization", "Bearer " + SecurityUtils.gatewayToken()))
        );
    }

    @Nested
    class GivenSignedInUser {

        @ParameterizedTest(name = "whenCatalogFetchesApiDoc_thenServiceReceivesTheUserToken [{0}]")
        @MethodSource("org.zowe.apiml.functional.apicatalog.ApiCatalogApiDocUserTokenTest#userTokenCarriers")
        void whenCatalogFetchesApiDoc_thenServiceReceivesTheUserToken(String carrier, UnaryOperator<RequestSpecification> credentials) {
            var response = credentials.apply(user()).when().get(getUriFromGateway(CATALOG_APIDOC + TOKEN_STUB_ID));

            var request = lastRequest(tokenStub);
            assertNotNull(request.userToken(),
                "The service received no API ML JWT from the Catalog (" + carrier + " on the Catalog request). " + request);
            assertEquals(SecurityUtils.parseJwtStringUnsecure(jwt).getSubject(),
                SecurityUtils.parseJwtStringUnsecure(request.userToken()).getSubject(),
                "The forwarded token belongs to a different user");
            assertEquals(SC_OK, response.statusCode(),
                "The Catalog did not return the document of a service that accepts only the user token: " + response.asString());
            assertTrue(response.asString().contains("gh5158 stub"), "The Catalog did not return the stub's document");
        }

        @Test
        void whenCatalogFetchesApiDoc_thenApimlClientCertificateIsStillPresented() {
            user().cookie(SecurityUtils.COOKIE_NAME, jwt)
                .when().get(getUriFromGateway(CATALOG_APIDOC + TOKEN_STUB_ID));

            var request = lastRequest(tokenStub);
            assertTrue(request.secure(), "The Catalog did not call the swaggerUrl over TLS");
            assertNotNull(request.clientCertificateSubject(),
                "The Catalog no longer presents the API ML client certificate (non-breaking on V3, story Q3)");
        }

    }

    @Nested
    class GivenPlainHttpSwaggerUrl {

        /**
         * Guard for the "token only over TLS" rule: outside AT-TLS ({@code server.attlsClient.enabled=false}),
         * Discovery rejects an {@code http://} swaggerUrl at registration (MetadataValidator#isAllowedScheme), so the
         * Catalog never has a plain-HTTP document URL to send the token to. If this starts passing registration,
         * the implementation must decide the token rule for http URLs explicitly.
         */
        @Test
        void whenServiceRegistersHttpSwaggerUrl_thenDiscoveryRejectsIt() throws Exception {
            int port = RandomPorts.generateUniquePorts(2).get(0);
            try (var service = stubService(HTTP_STUB_ID, port, "http", new ApiDocServlet(false))) {
                var error = assertThrows(AssertionError.class, service::start,
                    "Discovery accepted an http:// swaggerUrl, so the user token could leave API ML unencrypted");
                assertTrue(error.getMessage().contains("<400>"), error.getMessage());
            }
        }
    }

    @Nested
    class GivenNoApiMlToken {

        @Test
        void whenBasicAuthenticationOnly_thenServiceReceivesNoUserToken() {
            user().auth().preemptive().basic(SecurityUtils.USERNAME, SecurityUtils.PASSWORD)
                .when().get(getUriFromGateway(CATALOG_APIDOC + TOKEN_STUB_ID));

            var request = lastRequest(tokenStub);
            assertNull(request.userToken(), "A token was minted for a Basic-only caller (story Q2): " + request);
            assertNull(request.authorization(), "Basic credentials were passed on to the service: " + request);
        }

        @Test
        void whenClientCertificateOnlyCaller_thenServiceReceivesNoUserToken() {
            given().config(SslContext.clientCertUser)
                .when().get(catalogServiceUrl() + catalogServiceApiDocPath() + TOKEN_STUB_ID);

            var request = lastRequest(tokenStub);
            assertNull(request.userToken(), "A user token was sent for a certificate-only caller (story Q4): " + request);
            assertNotNull(request.clientCertificateSubject(), "The certificate-only path stopped presenting the API ML client certificate");
        }
    }

    private static RequestSpecification user() {
        return given().config(NO_CLIENT_CERTIFICATE);
    }

    private VirtualService stubService(String serviceId, int port, String scheme, ApiDocServlet servlet) {
        var service = new VirtualService(serviceId, port).hostname(hostname);
        service.addServlet(ApiDocServlet.class.getSimpleName() + serviceId, API_DOC_PATH, servlet);
        service.addMetadata("apiml.apiInfo.0.apiId", "zowe.apiml." + serviceId);
        service.addMetadata("apiml.apiInfo.0.version", "1.0.0");
        service.addMetadata("apiml.apiInfo.0.gatewayUrl", "api/v1");
        service.addMetadata("apiml.apiInfo.0.defaultApi", "true");
        service.addMetadata("apiml.apiInfo.0.swaggerUrl", String.format("%s://%s:%d%s", scheme, hostname, port, API_DOC_PATH));
        return service;
    }

    private void awaitCatalogFetches(String serviceId, ApiDocServlet servlet) {
        await("Catalog fetches the API doc of " + serviceId)
            .atMost(DISCOVERY_TIMEOUT)
            .pollInterval(Duration.ofSeconds(5))
            .until(() -> {
                user().auth().preemptive().basic(SecurityUtils.USERNAME, SecurityUtils.PASSWORD)
                    .when().get(getUriFromGateway(CATALOG_APIDOC + serviceId));
                return !servlet.seen.isEmpty();
            });
    }

    private static SeenRequest lastRequest(ApiDocServlet servlet) {
        await().atMost(Duration.ofSeconds(10)).until(() -> !servlet.seen.isEmpty());
        SeenRequest last = null;
        for (SeenRequest request : servlet.seen) {
            last = request;
        }
        return last;
    }

    private static String catalogServiceUrl() {
        var catalogConfig = ConfigReader.environmentConfiguration().getApiCatalogServiceConfiguration();
        if (StringUtils.isNotEmpty(catalogConfig.getUrl())) {
            return catalogConfig.getUrl();
        }
        return DiscoveryUtils.getInstances("apicatalog").stream()
            .filter(instance -> instance.getPort() == catalogConfig.getPort())
            .findFirst()
            .map(instance -> instance.getUrl().replace("https://", "http://").replace("http://", catalogConfig.getScheme() + "://"))
            .orElseThrow(() -> new IllegalStateException("Cannot determine API Catalog service from Discovery"));
    }

    private static String catalogServiceApiDocPath() {
        return "/apicatalog" + (IS_MODULITH_ENABLED ? "/api/v1" : "") + "/apidoc/";
    }

    /**
     * Serves the stub on TLS with a certificate for {@code host} signed by the local service CA, which the
     * Catalog trusts. The TLS client certificate is requested (not required) and checked against the same CA,
     * so the API ML client certificate is recorded and a request without one still reaches the servlet.
     */
    private static void enableTls(VirtualService service, String host) throws Exception {
        Connector connector = service.getTomcat().getConnector();
        ((AbstractHttp11Protocol<?>) connector.getProtocolHandler()).setSSLEnabled(true);

        var sslHostConfig = new SSLHostConfig();
        sslHostConfig.setCertificateVerification("optional");
        sslHostConfig.setTrustStore(caTrustStore());
        var certificate = new SSLHostConfigCertificate(sslHostConfig, SSLHostConfigCertificate.Type.RSA);
        certificate.setCertificateKeystore(stubKeyStore(host));
        certificate.setCertificateKeystorePassword(new String(STUB_PASSWORD));
        certificate.setCertificateKeyAlias(STUB_ALIAS);
        sslHostConfig.addCertificate(certificate);
        connector.addSslHostConfig(sslHostConfig);
    }

    private static KeyStore caKeyStore() throws Exception {
        var ca = KeyStore.getInstance("PKCS12");
        try (var in = new FileInputStream(caKeyStoreFile())) {
            ca.load(in, CA_PASSWORD);
        }
        return ca;
    }

    private static KeyStore caTrustStore() throws Exception {
        var trustStore = KeyStore.getInstance("PKCS12");
        trustStore.load(null, null);
        trustStore.setCertificateEntry(CA_ALIAS, caKeyStore().getCertificate(CA_ALIAS));
        return trustStore;
    }

    private static KeyStore stubKeyStore(String host) throws Exception {
        var ca = caKeyStore();
        var caKey = (PrivateKey) ca.getKey(CA_ALIAS, CA_PASSWORD);
        var caCertificate = (X509Certificate) ca.getCertificate(CA_ALIAS);

        var keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        var keyPair = keyPairGenerator.generateKeyPair();

        var now = Instant.now();
        var builder = new JcaX509v3CertificateBuilder(
            X500Name.getInstance(caCertificate.getSubjectX500Principal().getEncoded()),
            BigInteger.valueOf(now.toEpochMilli()),
            Date.from(now.minus(1, ChronoUnit.DAYS)),
            Date.from(now.plus(1, ChronoUnit.DAYS)),
            new X500Name("CN=" + host + ", OU=gh5158 stub"),
            keyPair.getPublic()
        );
        int sanType = host.matches("[0-9.]+") || host.contains(":") ? GeneralName.iPAddress : GeneralName.dNSName;
        builder.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName(sanType, host)));
        builder.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth));
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(false));

        var certificate = new JcaX509CertificateConverter()
            .getCertificate(builder.build(new JcaContentSignerBuilder("SHA256withRSA").build(caKey)));

        var keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry(STUB_ALIAS, keyPair.getPrivate(), STUB_PASSWORD, new Certificate[]{certificate, caCertificate});
        return keyStore;
    }

    private static File caKeyStoreFile() {
        // Gradle runs the tests from the module directory; IDE runs may use the repository root.
        for (String path : new String[]{"../keystore/ca/service-ca.keystore.p12", "keystore/ca/service-ca.keystore.p12"}) {
            var file = new File(path);
            if (file.exists()) {
                return file;
            }
        }
        throw new IllegalStateException("keystore/ca/service-ca.keystore.p12 not found - run ./gradlew generateCertificates");
    }

    /**
     * What the stub saw on one request from the Catalog.
     */
    record SeenRequest(String authorization, String jwtCookie, String clientCertificateSubject, boolean secure) {

        String userToken() {
            if (jwtCookie != null) {
                return jwtCookie;
            }
            if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
                return authorization.substring(7).trim();
            }
            return null;
        }

    }

    static class ApiDocServlet extends HttpServlet {

        private final boolean requireUserToken;
        private final Queue<SeenRequest> seen = new ConcurrentLinkedQueue<>();

        ApiDocServlet(boolean requireUserToken) {
            this.requireUserToken = requireUserToken;
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            var certificates = (X509Certificate[]) req.getAttribute("jakarta.servlet.request.X509Certificate");
            var request = new SeenRequest(
                req.getHeader("Authorization"),
                jwtCookie(req.getCookies()),
                certificates != null && certificates.length > 0 ? certificates[0].getSubjectX500Principal().getName() : null,
                req.isSecure()
            );
            seen.add(request);

            if (requireUserToken && request.userToken() == null) {
                resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }

            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json");
            resp.getOutputStream().write(OPENAPI_DOCUMENT.getBytes(StandardCharsets.UTF_8));
        }

        private static String jwtCookie(Cookie[] cookies) {
            if (cookies == null) {
                return null;
            }
            return Arrays.stream(cookies)
                .filter(cookie -> SecurityUtils.COOKIE_NAME.equals(cookie.getName()))
                .map(Cookie::getValue)
                .findFirst()
                .orElse(null);
        }

    }

}
