/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.staticdef;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.product.discovery.Route;
import org.zowe.apiml.product.discovery.Service;
import org.zowe.apiml.product.discovery.StaticRegistrationResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validates the static definition of the mock MCP server ({@code mcpmock}) in every api-defs
 * copy the integration test jobs load: the service must be MCP-enabled with the Gateway URL
 * path of its MCP endpoint and must expect a Zowe JWT.
 */
class McpMockStaticDefinitionTest {

    private static final String MCP_PATH = "/mcpmock/api/v1/mcp";

    @ParameterizedTest
    @CsvSource({
        "../config/docker/api-defs/mock-services.yml, https://mock-services:10013/",
        "../config/docker/api-defs-unknown-host/mock-services.yml, https://mock-services-unknown:10013/",
        "../config/local/api-defs/mock-services.yml, https://localhost:10013/",
        "../config/local/api-defs-http/mock-services.yml, http://localhost:10013/"
    })
    void givenStaticDefinition_whenParsed_thenMcpMockIsRegisteredAsMcpEnabledService(
        String path,
        String instanceBaseUrl
    ) throws IOException {
        StaticRegistrationResult context = new StaticRegistrationResult();
        Definition definition = new ServiceDefinitionProcessor().loadDefinition(context, Files.readString(Path.of(path)));

        assertFalse(context.hasError(), "the static definition file must parse without errors");
        assertNotNull(definition);
        assertNotNull(definition.getCatalogUiTiles());
        assertTrue(definition.getCatalogUiTiles().containsKey("mcpmock"), "the file must define the mcpmock UI tile");

        Service mcpmock = definition.getServices().stream()
            .filter(service -> "mcpmock".equals(service.getServiceId()))
            .findFirst()
            .orElse(null);
        assertNotNull(mcpmock, "the static definition must register the serviceId mcpmock");

        assertEquals(List.of(instanceBaseUrl), mcpmock.getInstanceBaseUrls());
        assertEquals("mcpmock", mcpmock.getCatalogUiTileId());
        assertEquals(AuthenticationScheme.ZOWE_JWT, mcpmock.getAuthentication().getScheme());

        List<Route> routes = mcpmock.getRoutes();
        assertNotNull(routes);
        assertEquals(1, routes.size());
        assertEquals("api/v1", routes.get(0).getGatewayUrl());
        assertTrue((routes.get(0).getServiceRelativeUrl() == null) || routes.get(0).getServiceRelativeUrl().isEmpty());

        Map<String, Object> apiml = nestedMap(mcpmock.getCustomMetadata(), "apiml");
        Map<String, Object> mcp = nestedMap(apiml, "mcp");
        assertEquals(Boolean.TRUE, mcp.get("enabled"));
        assertEquals(MCP_PATH, mcp.get("path"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nestedMap(Map<String, Object> source, String key) {
        assertNotNull(source, "customMetadata must be present");
        Object value = source.get(key);
        assertNotNull(value, "customMetadata must contain '" + key + "'");
        assertTrue(value instanceof Map);
        return (Map<String, Object>) value;
    }

}
