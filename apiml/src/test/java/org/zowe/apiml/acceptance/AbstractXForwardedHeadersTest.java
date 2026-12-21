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

import io.restassured.config.RestAssuredConfig;
import io.restassured.config.SSLConfig;
import lombok.SneakyThrows;
import org.apache.http.conn.ssl.SSLSocketFactory;
import org.apache.http.ssl.PrivateKeyDetails;
import org.apache.http.ssl.SSLContextBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.ResourceUtils;
import org.zowe.apiml.gateway.filters.proxyheaders.AdditionalRegistrationGatewayRegistry;
import org.zowe.apiml.gateway.filters.proxyheaders.X509AndGwAwareXForwardedHeadersFilter;

import javax.net.ssl.SSLContext;
import java.net.Socket;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.Map;

/**
 * Shared setup for the tests of {@link X509AndGwAwareXForwardedHeadersFilter}: remote address
 * manipulation (the tests run on loopback, so the proxy address must be simulated) and the two
 * client certificate variants.
 */
abstract class AbstractXForwardedHeadersTest extends AcceptanceTestWithMockServices {

    static final String PROXY_TEST_PROFILE = "forward-headers-proxy-test";

    static final String X_FORWARDED_FOR = X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_FOR_HEADER;
    static final String X_FORWARDED_HOST = X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_HOST_HEADER;
    static final String X_FORWARDED_PREFIX = X509AndGwAwareXForwardedHeadersFilter.X_FORWARDED_PREFIX_HEADER;
    static final String FORWARDED = X509AndGwAwareXForwardedHeadersFilter.FORWARDED_HEADER;

    static final String PROXY_ADDRESS = "6.6.6.6";
    static final String CLIENT_ADDRESS = "11.11.11.11";
    static final String ADDITIONAL_GATEWAY_ADDRESS = "7.7.7.7";

    private static final String CLIENT_CERT_KEYSTORE = "../keystore/client/client-certs.p12";
    private static final String CLIENT_CERT_ALIAS = "apimtst";
    private static final String GATEWAY_CERT_ALIAS = "localhost";

    @Autowired
    protected AdditionalRegistrationGatewayRegistry additionalGatewayRegistry;

    @Autowired
    protected MutateRemoteAddressFilter mutateRemoteAddressFilter;

    @Value("${server.ssl.keyStore}")
    private String keyStorePath;

    @Value("${server.ssl.keyStorePassword}")
    private char[] keyStorePassword;

    /**
     * Client configured with the gateway's own certificate.
     */
    protected RestAssuredConfig gatewayCert;

    /**
     * Client configured with a regular client certificate (not the gateway's one).
     */
    protected RestAssuredConfig clientCert;

    @BeforeAll
    @SneakyThrows
    void prepareClientCertificates() {
        gatewayCert = sslConfig(keyStorePath, GATEWAY_CERT_ALIAS);
        clientCert = sslConfig(CLIENT_CERT_KEYSTORE, CLIENT_CERT_ALIAS);
    }

    private RestAssuredConfig sslConfig(String keyStore, String keyAlias) throws Exception {
        SSLContext sslContext = SSLContextBuilder.create()
            .loadKeyMaterial(
                ResourceUtils.getFile(keyStore),
                keyStorePassword,
                keyStorePassword,
                (Map<String, PrivateKeyDetails> aliases, Socket socket) -> keyAlias
            )
            .loadTrustMaterial(null, (X509Certificate[] chain, String authType) -> true)
            .build();

        return RestAssuredConfig.newConfig()
            .sslConfig(new SSLConfig().sslSocketFactory(
                new SSLSocketFactory(sslContext, SSLSocketFactory.ALLOW_ALL_HOSTNAME_VERIFIER)
            ));
    }

    @AfterEach
    void resetProxyAddressAndAdditionalGateways() {
        mutateRemoteAddressFilter.reset();
        additionalGatewayRegistry.getAdditionalGatewayIpAddressesReference().set(Collections.emptySet());
    }

}
