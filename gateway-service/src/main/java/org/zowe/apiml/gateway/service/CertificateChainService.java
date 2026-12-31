/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.security.HttpsConfig;
import org.zowe.apiml.security.HttpsConfigError;
import org.zowe.apiml.security.SecurityUtils;

import jakarta.annotation.PostConstruct;
import java.security.cert.Certificate;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;

/**
 * This service provides gateway's certificate chain which is used for the southbound communication
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CertificateChainService {
    private static final ApimlLogger apimlLog = ApimlLogger.of(CertificateChainService.class, YamlMessageServiceInstance.getInstance());
    Certificate[] certificates;

    private final HttpsConfig config;

    public String getCertificatesInPEMFormat() {
        StringBuilder pem = new StringBuilder();
        if (certificates != null) {
            for (Certificate cert : certificates) {
                if (!(cert instanceof X509Certificate)) {
                    log.error("Failed to convert a certificate to PEM format. Unsupported certificate type: {}", cert == null ? null : cert.getType());
                    return null;
                }
                try {
                    pem.append(SecurityUtils.toPem("CERTIFICATE", cert.getEncoded()));
                } catch (CertificateEncodingException e) {
                    log.error("Failed to convert a certificate to PEM format. {}", e.getMessage());
                    return null;
                }
            }
        }

        return pem.toString();
    }

    @PostConstruct
    void loadCertChain() {
        try {
            certificates = SecurityUtils.loadCertificateChain(config);
        } catch (Exception e) {
            apimlLog.log("org.zowe.apiml.common.sslContextInitializationError", e.getMessage());
            throw new HttpsConfigError("Error initializing SSL Context: " + e.getMessage(),
                e, HttpsConfigError.ErrorCode.HTTP_CLIENT_INITIALIZATION_FAILED, config);
        }
    }
}
