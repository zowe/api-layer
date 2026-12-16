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
import org.apache.http.conn.ssl.SSLSocketFactory;
import org.apache.http.ssl.PrivateKeyDetails;
import org.apache.http.ssl.SSLContextBuilder;

import javax.net.ssl.SSLContext;
import java.io.File;
import java.net.Socket;
import java.util.Map;

/**
 * TLS configuration for tests that authenticate with a client certificate.
 * <p>
 * The client certificates live in {@code keystore/client/client-certs.p12} (aliases {@code apimtst}, {@code user} and
 * {@code unknownuser}, all signed by the client CA that the modulith trusts). {@code SslContext} cannot be reused for
 * them because it is initialized once per JVM with the server keystore.
 */
final class ClientCertificateConfig {

    private static final String CLIENT_CERTIFICATES = "../keystore/client/client-certs.p12";
    private static final char[] PASSWORD = "password".toCharArray();

    private ClientCertificateConfig() {
    }

    static RestAssuredConfig forAlias(String alias) {
        try {
            SSLContext sslContext = SSLContextBuilder.create()
                .loadKeyMaterial(new File(CLIENT_CERTIFICATES), PASSWORD, PASSWORD,
                    (Map<String, PrivateKeyDetails> aliases, Socket socket) -> alias)
                .loadTrustMaterial(null, (chain, authType) -> true)
                .build();
            return RestAssuredConfig.newConfig().sslConfig(new SSLConfig().sslSocketFactory(
                new SSLSocketFactory(sslContext, SSLSocketFactory.ALLOW_ALL_HOSTNAME_VERIFIER) // NOSONAR: test certificate
            ));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot prepare client certificate for alias " + alias, e);
        }
    }

}
