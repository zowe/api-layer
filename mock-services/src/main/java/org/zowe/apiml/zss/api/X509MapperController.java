/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zss.api;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.zowe.apiml.zss.model.MapperResponse;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import java.io.ByteArrayInputStream;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Locale;

/**
 * Mock the ZSS X.509 certificate to mainframe user id mapping endpoint.
 *
 * <p>The client contract matched here: {@code X509ExternalMapper.java:63-66} posts the DER encoded
 * certificate as the body and maps a JSON {@link MapperResponse} from a 2xx response to the user
 * id; {@code ExternalMapper.java:72} sets {@code Content-Type: application/json} over the entity's
 * text/plain, and {@code ExternalMapper.java:83-95,102} returns null for a non-2xx response or an
 * empty body, which {@code X509ExternalMapper.java:64-67} turns into no user. The unmapped CN list
 * matches {@code X509DummyCommonNameUserMapper.java:27-35}.</p>
 */
@Slf4j
@RestController
public class X509MapperController {

    static final String MAPPER_PATH = "/zss/api/v1/certificate/x509/map";

    private static final List<String> NON_MAPPED_USERS = List.of(
        "unknownuser",
        "unknown_user"
    );

    /**
     * Map the client certificate CN to the user id the way {@code X509DummyCommonNameUserMapper}
     * does.
     *
     * @param certificate DER encoded X.509 client certificate.
     * @return 201 with the mapped user id, 404 when the CN is not mapped, 400 for an invalid
     * certificate.
     */
    @PostMapping(value = MAPPER_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MapperResponse> mapCertificate(@RequestBody byte[] certificate) {
        String commonName;
        try {
            commonName = extractCommonName(certificate);
        } catch (CertificateException | InvalidNameException e) {
            log.debug("Cannot parse the client certificate: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
        if (commonName == null) {
            return ResponseEntity.badRequest().build();
        }
        if (NON_MAPPED_USERS.contains(commonName.toLowerCase(Locale.ROOT))) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(new MapperResponse(commonName, 0, 0, 0, 0));
    }

    private String extractCommonName(byte[] certificate) throws CertificateException, InvalidNameException {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        X509Certificate x509Certificate =
            (X509Certificate) factory.generateCertificate(new ByteArrayInputStream(certificate));
        LdapName ldapName = new LdapName(x509Certificate.getSubjectX500Principal().getName());
        for (Rdn rdn : ldapName.getRdns()) {
            if ("cn".equalsIgnoreCase(rdn.getType())) {
                return String.valueOf(rdn.getValue());
            }
        }
        return null;
    }

}
