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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;

/**
 * What the search needs from an API document, read once.
 * <p>
 * The search runs on every keystroke a user types, over the document of every registered service. Parsing each of
 * those documents for every one of those keystrokes is the cost this avoids: the paths and the operations are read
 * when the document is first retrieved and kept with it, and a search only reads the text of an operation.
 *
 * @param operations the operations the document declares, each path with the methods it defines
 */
@Slf4j
public record ApiDocument(List<Operation> operations) {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final List<String> METHODS =
        List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    public ApiDocument {
        operations = List.copyOf(operations);
    }

    /**
     * Reads the operations of a document.
     * <p>
     * A document that cannot be read is a document nobody can search: the answer is a document with no operations,
     * and the service it belongs to is still found by what it registered.
     *
     * @param document the document, as the Catalog retrieved it
     * @return the operations the document declares
     */
    public static ApiDocument read(String document) {
        List<Operation> operations = new ArrayList<>();
        JsonNode paths;
        try {
            paths = OBJECT_MAPPER.readTree(document).path("paths");
        } catch (Exception e) {
            log.debug("An API document could not be read for the search", e);
            return new ApiDocument(List.of());
        }

        paths.properties().forEach(path -> METHODS.forEach(method -> {
            JsonNode operation = path.getValue().path(method);
            if (operation.isMissingNode()) {
                return;
            }
            operations.add(new Operation(
                path.getKey(),
                method,
                textOf(operation, "summary"),
                textOf(operation, "description"),
                textOf(operation, "operationId"),
                tagsOf(operation)
            ));
        }));
        return new ApiDocument(operations);
    }

    private static String textOf(JsonNode operation, String field) {
        return operation.path(field).asText("");
    }

    private static List<String> tagsOf(JsonNode operation) {
        List<String> tags = new ArrayList<>();
        operation.path("tags").forEach(tag -> tags.add(tag.asText("")));
        return tags;
    }

    /**
     * One operation of an API document.
     *
     * @param path        the path, as the document declares it
     * @param method      the HTTP method, lowercase as the document declares it
     * @param summary     what the document says the operation does, or an empty string
     * @param description the longer text of the operation, or an empty string
     * @param operationId the identifier the document gives the operation, or an empty string
     * @param tags        the tags the operation is grouped under
     */
    public record Operation(
        String path,
        String method,
        String summary,
        String description,
        String operationId,
        List<String> tags
    ) {

        public Operation {
            tags = List.copyOf(tags);
        }

        /**
         * Everything the operation says about itself, as one text the search reads.
         *
         * @return the searchable text of the operation
         */
        public String searchableText() {
            return String.join(" ", path, method, summary, description, operationId, tagsOf());
        }

        private String tagsOf() {
            return String.join(" ", tags);
        }

    }

}
