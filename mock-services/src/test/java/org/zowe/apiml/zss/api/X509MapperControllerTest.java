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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.FileInputStream;
import java.io.InputStream;
import java.security.KeyStore;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class X509MapperControllerTest {

    private static final String MAPPER_PATH = "/zss/api/v1/certificate/x509/map";

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new X509MapperController()).build();
    }

    @Test
    void whenCertificateCnIsMapped_thenReturnUserId() throws Exception {
        mockMvc
            .perform(post(MAPPER_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(certificate("apimtst")))
            .andExpect(status().isCreated())
            .andExpect(content().json("{\"userid\":\"APIMTST\",\"returnCode\":0,\"safReturnCode\":0,"
                + "\"racfReturnCode\":0,\"racfReasonCode\":0}"));
    }

    @Test
    void whenCertificateCnIsNotMapped_thenReturnNotFound() throws Exception {
        mockMvc
            .perform(post(MAPPER_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(certificate("unknownuser")))
            .andExpect(status().isNotFound());
    }

    @Test
    void whenCertificateIsInvalid_thenReturnBadRequest() throws Exception {
        mockMvc
            .perform(post(MAPPER_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("not a certificate"))
            .andExpect(status().isBadRequest());
    }

    private byte[] certificate(String alias) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = new FileInputStream("../keystore/client/client-certs.p12")) {
            keyStore.load(input, "password".toCharArray());
        }
        return keyStore.getCertificate(alias).getEncoded();
    }

}
