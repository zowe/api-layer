/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.search;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the search reads of an API document, read once when the document is retrieved.
 */
class ApiDocumentTest {

    @Test
    void whenADocumentIsRead_thenEveryOperationIsKeptWithWhatItSays() {
        String document = """
            {
              "paths": {
                "/api/v1/certificates": {
                  "post": {
                    "summary": "Uploads a certificate",
                    "description": "Stores the certificate of a service",
                    "operationId": "uploadCertificate",
                    "tags": ["Security", "Certificates"]
                  },
                  "get": { "description": "Lists the certificates of the service" },
                  "parameters": [{ "name": "ignored" }],
                  "x-vendor": { "extension": true }
                }
              }
            }
            """;

        List<ApiDocument.Operation> operations = ApiDocument.read(document).operations();
        ApiDocument.Operation post = operations.stream()
            .filter(op -> op.method().equals("post"))
            .findFirst()
            .orElseThrow();
        ApiDocument.Operation get = operations.stream()
            .filter(op -> op.method().equals("get"))
            .findFirst()
            .orElseThrow();

        assertAll(
            () -> assertEquals(2, operations.size(), "only the HTTP methods are operations, not extensions"),
            () -> assertEquals("/api/v1/certificates", post.path()),
            () -> assertEquals("Uploads a certificate", post.summary()),
            () -> assertEquals(
                "/api/v1/certificates post Uploads a certificate Stores the certificate of a service "
                    + "uploadCertificate Security Certificates",
                post.searchableText()
            ),
            () -> assertEquals("/api/v1/certificates", get.path()),
            () -> assertEquals("", get.summary()),
            () -> assertEquals(List.of(), get.tags()),
            () -> assertTrue(get.description().contains("Lists the certificates"))
        );
    }

    @Test
    void whenADocumentCannotBeRead_thenItHasNoOperations() {
        assertAll(
            () -> assertTrue(ApiDocument.read("<html>not a document</html>").operations().isEmpty()),
            () -> assertTrue(ApiDocument.read("{}").operations().isEmpty()),
            () -> assertTrue(ApiDocument.read("{\"paths\":null}").operations().isEmpty())
        );
    }

}
