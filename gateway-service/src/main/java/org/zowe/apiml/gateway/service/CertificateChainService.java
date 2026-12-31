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
import javax.security.auth.x500.X500Principal;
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
            for (int i = 0; i < certificates.length; i++) {
                Certificate cert = certificates[i];
                if (cert == null) {
                    log.error("Failed to convert a certificate to PEM format. The certificate at position {} of the chain is null.", i);
                    return null;
                }
                // BouncyCastle's JcaMiscPEMGenerator, used before, only encoded X.509 certificates and CRLs;
                // any other Certificate implementation made it throw an IOException, so the whole chain was null.
                if (!(cert instanceof X509Certificate x509)) {
                    log.error("Failed to convert a certificate to PEM format. The certificate at position {} of the chain has the unsupported type {}.", i, cert.getType());
                    return null;
                }
                try {
                    pem.append(SecurityUtils.toPem("CERTIFICATE", x509.getEncoded()));
                } catch (CertificateEncodingException e) {
                    X500Principal subject = x509.getSubjectX500Principal();
                    log.error("Failed to convert a certificate to PEM format. The certificate at position {} of the chain with subject {} cannot be encoded: {}",
                        i, subject == null ? "unknown" : subject.getName(), e.getMessage());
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
