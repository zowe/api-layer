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

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Configuration of the MCP tool discovery of the API Catalog ({@code apiml.catalog.mcp.discovery.*}).
 * <p>
 * The technical user authenticates with a client certificate. Its keystore settings default to the
 * API Catalog's own keystore settings; {@code certificate.keyAlias} is required when discovery is
 * enabled so that the technical user's certificate is selected explicitly. The trust store is the
 * API Catalog's own trust store.
 */
@Component
public class McpDiscoveryProperties implements InitializingBean {

    /**
     * Prefix of the discovery configuration properties.
     */
    public static final String PREFIX = "apiml.catalog.mcp.discovery";

    /**
     * Default refresh interval of the cached tool lists.
     */
    public static final Duration DEFAULT_REFRESH_INTERVAL = Duration.ofMinutes(10);

    private final boolean enabled;
    private final Duration refreshInterval;
    private final Certificate certificate;
    private final String trustStore;
    private final String trustStoreType;
    private final String trustStorePassword;
    private final boolean verifySslCertificatesOfServices;
    private final boolean nonStrictVerifySslCertificatesOfServices;

    public McpDiscoveryProperties(
        @Value("${apiml.catalog.mcp.discovery.enabled:false}") boolean enabled,
        @Value("${apiml.catalog.mcp.discovery.refreshInterval:10m}") Duration refreshInterval,
        @Value("${apiml.catalog.mcp.discovery.certificate.keystore:${apiml.service.ssl.key-store:${server.ssl.keyStore:#{null}}}}") String keystore,
        @Value("${apiml.catalog.mcp.discovery.certificate.keystoreType:${apiml.service.ssl.key-store-type:PKCS12}}") String keystoreType,
        @Value("${apiml.catalog.mcp.discovery.certificate.keystorePassword:${apiml.service.ssl.key-store-password:${server.ssl.keyStorePassword:#{null}}}}") String keystorePassword,
        @Value("${apiml.catalog.mcp.discovery.certificate.keyAlias:}") String keyAlias,
        @Value("${apiml.service.ssl.trust-store:${server.ssl.trustStore:#{null}}}") String trustStore,
        @Value("${apiml.service.ssl.trust-store-type:${server.ssl.trustStoreType:PKCS12}}") String trustStoreType,
        @Value("${apiml.service.ssl.trust-store-password:${server.ssl.trustStorePassword:#{null}}}") String trustStorePassword,
        @Value("${apiml.security.ssl.verifySslCertificatesOfServices:true}") boolean verifySslCertificatesOfServices,
        @Value("${apiml.security.ssl.nonStrictVerifySslCertificatesOfServices:false}") boolean nonStrictVerifySslCertificatesOfServices
    ) {
        this.enabled = enabled;
        this.refreshInterval = refreshInterval;
        this.certificate = new Certificate(keystore, keystoreType, keystorePassword, keyAlias);
        this.trustStore = trustStore;
        this.trustStoreType = trustStoreType;
        this.trustStorePassword = trustStorePassword;
        this.verifySslCertificatesOfServices = verifySslCertificatesOfServices;
        this.nonStrictVerifySslCertificatesOfServices = nonStrictVerifySslCertificatesOfServices;
    }

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    /**
     * Validates the configuration. Discovery that is switched off is never validated so that the
     * Catalog behaves identically to the configuration without the feature.
     *
     * @throws IllegalStateException when discovery is enabled and required configuration is missing
     */
    public void validate() {
        if (!enabled) {
            return;
        }
        if (StringUtils.isBlank(certificate.keystore())) {
            throw new IllegalStateException(PREFIX + ".certificate.keystore (or the API Catalog keystore) is required when "
                + PREFIX + ".enabled is true");
        }
        if (StringUtils.isBlank(certificate.keystoreType())) {
            throw new IllegalStateException(PREFIX + ".certificate.keystoreType is required when " + PREFIX + ".enabled is true");
        }
        if (StringUtils.isBlank(certificate.keyAlias())) {
            throw new IllegalStateException(PREFIX + ".certificate.keyAlias is required when " + PREFIX + ".enabled is true");
        }
        if ((refreshInterval == null) || refreshInterval.isZero() || refreshInterval.isNegative()) {
            throw new IllegalStateException(PREFIX + ".refreshInterval must be positive when " + PREFIX + ".enabled is true");
        }
    }

    /**
     * @return {@code true} when the API Catalog discovers MCP tools itself
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @return interval after which the cached tool list of a service is refreshed on demand
     */
    public Duration getRefreshInterval() {
        return refreshInterval;
    }

    /**
     * @return client certificate of the technical user
     */
    public Certificate getCertificate() {
        return certificate;
    }

    public String getTrustStore() {
        return trustStore;
    }

    public String getTrustStoreType() {
        return trustStoreType;
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    public boolean isVerifySslCertificatesOfServices() {
        return verifySslCertificatesOfServices;
    }

    public boolean isNonStrictVerifySslCertificatesOfServices() {
        return nonStrictVerifySslCertificatesOfServices;
    }

    /**
     * Client certificate of the technical user.
     *
     * @param keystore         path or {@code safkeyring://} URL of the keystore
     * @param keystoreType     type of the keystore
     * @param keystorePassword password of the keystore (and of its key)
     * @param keyAlias         alias of the technical user's certificate in the keystore
     */
    public record Certificate(String keystore, String keystoreType, String keystorePassword, String keyAlias) {
    }

}
