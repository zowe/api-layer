/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.zowe.apiml.registry.codec.WireFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Representation negotiation for the {@code /eureka} surface. The contract is measured: XML is the default and
 * only an explicit {@code application/json} selects JSON, because naive clients and scripts do not send Accept.
 */
class RegistryRepresentationTest {

    @Test
    @DisplayName("an absent or blank Accept header selects XML")
    void defaultsToXml() {
        assertEquals(WireFormat.Syntax.XML, RegistryRepresentation.resolve(null, null).syntax());
        assertEquals(WireFormat.Syntax.XML, RegistryRepresentation.resolve("", null).syntax());
        assertEquals(WireFormat.Syntax.XML, RegistryRepresentation.resolve("   ", null).syntax());
    }

    @Test
    @DisplayName("a wildcard Accept header is not an explicit JSON request")
    void wildcardSelectsXml() {
        assertEquals(WireFormat.Syntax.XML, RegistryRepresentation.resolve("*/*", null).syntax());
        assertEquals(WireFormat.Syntax.XML, RegistryRepresentation.resolve("application/*", null).syntax());
    }

    @Test
    @DisplayName("only an explicit application/json selects JSON, and the request is case-insensitive")
    void explicitJsonSelectsJson() {
        assertEquals(WireFormat.Syntax.JSON, RegistryRepresentation.resolve("application/json", null).syntax());
        assertEquals(WireFormat.Syntax.JSON,
            RegistryRepresentation.resolve("Application/JSON;q=0.9", null).syntax());
    }

    @Test
    @DisplayName("X-Eureka-Accept: compact selects the reduced projection, trimmed and case-insensitively")
    void compactHeaderSelectsTheReducedProjection() {
        assertEquals(true, RegistryRepresentation.resolve("application/json", "compact").compact());
        assertEquals(true, RegistryRepresentation.resolve("application/json", "  COMPACT ").compact());
        assertEquals(false, RegistryRepresentation.resolve("application/json", "full").compact());
        assertEquals(false, RegistryRepresentation.resolve("application/json", null).compact());
    }

    @Test
    @DisplayName("the content type for a format matches the wire syntax")
    void contentTypeFollowsTheSyntax() {
        assertEquals(MediaType.APPLICATION_JSON, RegistryRepresentation.contentTypeFor(WireFormat.of(
            WireFormat.Syntax.JSON, false)));
        assertEquals(MediaType.APPLICATION_XML, RegistryRepresentation.contentTypeFor(WireFormat.of(
            WireFormat.Syntax.XML, false)));
    }

}
