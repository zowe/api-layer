/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.swagger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.apicatalog.model.CustomStyleConfig;
import org.zowe.apiml.apicatalog.util.ServicesBuilder;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;
import org.zowe.apiml.product.routing.transform.TransformService;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.AUTHENTICATION_SCHEME;

class ContainerServiceMcpTest {

    private static final String SERVICE_ID = "servicesample";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ContainerService containerService;

    @BeforeEach
    void setUp() {
        containerService = new ContainerService(
            mock(DiscoveryClient.class),
            new TransformService(new GatewayClient(ServiceAddress.builder().scheme("https").hostname("localhost").build())),
            new CustomStyleConfig()
        );
    }

    private APIService createApiService(String serviceId, String... metadata) {
        ServiceInstance instance = ServicesBuilder.createInstance(serviceId, serviceId, metadataEntries(metadata));
        return containerService.createAPIServiceFromInstance(instance);
    }

    private static Map.Entry<String, String>[] metadataEntries(String... keyValues) {
        @SuppressWarnings("unchecked")
        Map.Entry<String, String>[] entries = new Map.Entry[keyValues.length / 2];
        for (int i = 0; i < keyValues.length; i += 2) {
            entries[i / 2] = Pair.of(keyValues[i], keyValues[i + 1]);
        }
        return entries;
    }

    @Test
    void givenMcpServiceWithPath_whenCreateApiService_thenMcpInfoHasServiceIdAndPath() {
        APIService service = createApiService(SERVICE_ID,
            McpServiceMetadata.MCP_ENABLED, "true",
            McpServiceMetadata.MCP_PATH, "/" + SERVICE_ID + "/api/v1/mcp");

        assertTrue(service.getMcp().isEnabled());
        assertEquals("/" + SERVICE_ID + "/api/v1/mcp", service.getMcp().getPath());
    }

    @Test
    void givenMcpServiceWithoutPath_whenCreateApiService_thenMcpInfoHasNullPath() {
        APIService service = createApiService(SERVICE_ID,
            McpServiceMetadata.MCP_ENABLED, "true");

        assertTrue(service.getMcp().isEnabled());
        assertNull(service.getMcp().getPath());
    }

    @Test
    void givenMcpServiceWithForeignPath_whenCreateApiService_thenMcpInfoHasNullPath() {
        APIService service = createApiService(SERVICE_ID,
            McpServiceMetadata.MCP_ENABLED, "true",
            McpServiceMetadata.MCP_PATH, "/otherservice/api/v1/mcp");

        assertTrue(service.getMcp().isEnabled());
        assertNull(service.getMcp().getPath());
    }

    @Test
    void givenNonMcpService_whenCreateApiService_thenSerializedJsonIsUnchangedExceptMcp() throws Exception {
        APIService service = createApiService(SERVICE_ID, AUTHENTICATION_SCHEME, "zoweJwt");

        assertFalse(service.getMcp().isEnabled());
        assertNull(service.getMcp().getPath());

        ObjectNode json = (ObjectNode) objectMapper.readTree(objectMapper.writeValueAsString(service));
        assertEquals("{\"enabled\":false,\"path\":null}", json.get("mcp").toString());
        json.remove("mcp");
        assertEquals(objectMapper.readTree(EXPECTED_NON_MCP_JSON), json);

        JsonNode builderDefault = objectMapper.readTree(
            objectMapper.writeValueAsString(new APIService.Builder("anotherservice").build()));
        assertEquals("{\"enabled\":false,\"path\":null}", builderDefault.get("mcp").toString());
    }

    private static final String EXPECTED_NON_MCP_JSON = "{\"serviceId\":\"servicesample\",\"title\":null,\"description\":null,"
        + "\"tileDescription\":\"Description\",\"status\":\"UP\",\"secured\":false,\"baseUrl\":\"https://localhost:8080/\","
        + "\"homePageUrl\":\"https://localhost:8080/\",\"basePath\":\"\",\"apiDoc\":null,\"defaultApiVersion\":\"v1\","
        + "\"apiDocErrorMessage\":null,\"apiDocError\":null,\"apiVersions\":null,\"sso\":true,\"ssoAllInstances\":false,"
        + "\"apis\":{\"default\":null},\"instances\":[\"servicesample0\"]}";

}
