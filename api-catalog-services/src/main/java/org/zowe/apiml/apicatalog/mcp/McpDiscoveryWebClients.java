/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import io.netty.channel.ChannelOption;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.resolver.DefaultAddressResolverGroup;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.security.SecurityUtils;
import org.zowe.apiml.security.common.util.ConnectionUtil;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.client.HttpClientSecurityUtils;
import reactor.netty.tcp.SslProvider;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;
import java.security.KeyStore;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Builds the HTTP clients used by the MCP tool discovery and the Gateway registry proxy.
 * <p>
 * The login client presents the technical user's client certificate (mTLS) so that the Gateway
 * can issue a Zowe JWT for the technical user. The discovery client does not present any client
 * certificate: it calls the Gateway and the MCP servers only with the technical user's
 * {@code Authorization: Bearer} token, and the registry proxy forwards the caller's own
 * credentials. Both clients trust the Gateway through the API Catalog's trust store and apply the
 * same hostname verification settings as the Catalog's other outbound clients.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpDiscoveryWebClients {

    private static final String KEYRING_PASSWORD = "password";

    private final McpDiscoveryProperties properties;

    private final AtomicReference<WebClient> loginClient = new AtomicReference<>();
    private final AtomicReference<WebClient> discoveryClient = new AtomicReference<>();

    /**
     * @return client presenting the technical user's client certificate, used to log in at the Gateway
     */
    public WebClient loginClient() {
        WebClient client = loginClient.get();
        if (client == null) {
            synchronized (this) {
                client = loginClient.get();
                if (client == null) {
                    client = buildLoginClient();
                    loginClient.set(client);
                }
            }
        }
        return client;
    }

    /**
     * @return client without a client certificate, used for MCP calls and the Gateway registry proxy
     */
    public WebClient discoveryClient() {
        WebClient client = discoveryClient.get();
        if (client == null) {
            synchronized (this) {
                client = discoveryClient.get();
                if (client == null) {
                    client = buildDiscoveryClient();
                    discoveryClient.set(client);
                }
            }
        }
        return client;
    }

    private WebClient buildLoginClient() {
        properties.validate();
        McpDiscoveryProperties.Certificate certificate = properties.getCertificate();
        try {
            String keyStorePath = normalizeKeyring(certificate.keystore());
            char[] keyStorePassword = storePassword(certificate.keystore(), certificate.keystorePassword());

            KeyStore keyStore = SecurityUtils.loadKeyStore(certificate.keystoreType(), keyStorePath, keyStorePassword);
            KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagerFactory.init(keyStore, keyStorePassword);

            SslContextBuilder sslContextBuilder = SslContextBuilder.forClient()
                .trustManager(trustManagerFactory())
                .keyManager(new ConnectionUtil.X509KeyManagerSelectedAlias(keyManagerFactory, certificate.keyAlias()));
            if (!isHostnameVerificationEnabled()) {
                sslContextBuilder.endpointIdentificationAlgorithm(null);
            }
            return createWebClient(createHttpClient(sslContextBuilder.build()));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialize the MCP discovery technical user client: " + e.getMessage(), e);
        }
    }

    private WebClient buildDiscoveryClient() {
        try {
            SslContextBuilder sslContextBuilder = SslContextBuilder.forClient()
                .trustManager(trustManagerFactory());
            if (!isHostnameVerificationEnabled()) {
                sslContextBuilder.endpointIdentificationAlgorithm(null);
            }
            return createWebClient(createHttpClient(sslContextBuilder.build()));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialize the MCP discovery client: " + e.getMessage(), e);
        }
    }

    private TrustManagerFactory trustManagerFactory() {
        try {
            TrustManagerFactory trustManagerFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            if (StringUtils.isBlank(properties.getTrustStore())) {
                trustManagerFactory.init((KeyStore) null);
                return trustManagerFactory;
            }
            KeyStore trustStore = SecurityUtils.loadKeyStore(
                properties.getTrustStoreType(),
                normalizeKeyring(properties.getTrustStore()),
                storePassword(properties.getTrustStore(), properties.getTrustStorePassword())
            );
            trustManagerFactory.init(trustStore);
            return trustManagerFactory;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialize the trust manager of the MCP discovery client: " + e.getMessage(), e);
        }
    }

    private HttpClient createHttpClient(SslContext sslContext) {
        SslProvider.Builder sslProviderBuilder = SslProvider.builder().sslContext(sslContext);
        if (isHostnameVerificationEnabled()) {
            sslProviderBuilder.handlerConfigurator(HttpClientSecurityUtils.HOSTNAME_VERIFICATION_CONFIGURER);
        } else {
            sslProviderBuilder.handlerConfigurator(handler -> {
                var sslEngine = handler.engine();
                var sslParameters = sslEngine.getSSLParameters();
                sslParameters.setEndpointIdentificationAlgorithm(null);
                sslEngine.setSSLParameters(sslParameters);
            });
        }
        return HttpClient.create()
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) McpDiscoveryLimits.CONNECT_TIMEOUT.toMillis())
            .responseTimeout(McpDiscoveryLimits.READ_TIMEOUT)
            .resolver(DefaultAddressResolverGroup.INSTANCE)
            .secure(sslProviderBuilder.build());
    }

    private WebClient createWebClient(HttpClient httpClient) {
        return WebClient.builder()
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(McpDiscoveryLimits.MAX_RESPONSE_BYTES))
            .build();
    }

    private boolean isHostnameVerificationEnabled() {
        return properties.isVerifySslCertificatesOfServices() && !properties.isNonStrictVerifySslCertificatesOfServices();
    }

    private static String normalizeKeyring(String path) {
        return SecurityUtils.isKeyring(path) ? SecurityUtils.formatKeyringUrl(path) : path;
    }

    private static char[] storePassword(String path, String password) {
        if (SecurityUtils.isKeyring(path) && StringUtils.isBlank(password)) {
            return KEYRING_PASSWORD.toCharArray();
        }
        return (password == null) ? null : password.toCharArray();
    }

}
