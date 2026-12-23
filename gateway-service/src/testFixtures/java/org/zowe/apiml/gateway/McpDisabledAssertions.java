/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway;

import org.springframework.context.ApplicationContext;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.mcp.McpServiceMetadata;

import java.util.Map;
import java.util.function.Function;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Shared disabled-mode checks for both gateway deployments. */
public final class McpDisabledAssertions {

    private McpDisabledAssertions() {
    }

    public static void assertMcpBeansAbsent(ApplicationContext context) {
        assertFalse(context.containsBean("protectedResourceMetadataController"));
        assertFalse(context.containsBean("protectedResourceMetadataSecurityFilterChain"));
        assertFalse(context.containsBean("mcpProtectedResourceMetadataFilterChain"));
        assertFalse(context.containsBean("agentIdentitySanitizerFilter"));
        assertFalse(context.containsBean("mcpOidcFilterFactory"));
        assertFalse(context.containsBean("mcpCredentialFilterFactory"));
        assertFalse(context.containsBean("mcpAuthFailureFilterFactory"));
        assertFalse(context.containsBean("mcpAgentIdentityFilterFactory"));
    }

    public static void assertMarkedServicesRejected(String basePath, Function<String, MockService.MockServiceBuilder> serviceBuilder) {
        MockService nativeService = serviceBuilder.apply("nativemcp").scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.BYPASS)
            .additionalMetadata(Map.of(McpServiceMetadata.MCP_ENABLED, "true", McpServiceMetadata.MCP_AUTHENTICATION, "oidc"))
            .addEndpoint("/nativemcp/tools").responseCode(200).and().start();
        MockService managed = serviceBuilder.apply("managedmcp").scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.ZOWE_JWT)
            .additionalMetadata(Map.of(McpServiceMetadata.MCP_ENABLED, "true"))
            .addEndpoint("/managedmcp/tools").responseCode(200).and().start();

        given().header("Authorization", "Bearer token").get(basePath + "/nativemcp/api/v1/tools").then().statusCode(403);
        given().get(basePath + "/managedmcp/api/v1/tools").then().statusCode(403);
        assertEquals(0, nativeService.getCounter());
        assertEquals(0, managed.getCounter());
    }

    public static void assertOrdinaryBypass(String basePath, MockService.MockServiceBuilder builder) {
        MockService service = builder.scope(MockService.Scope.TEST)
            .authenticationScheme(AuthenticationScheme.BYPASS)
            .addEndpoint("/ordinary/tools").responseCode(200)
            .assertion(exchange -> assertEquals("original", exchange.getRequestHeaders().getFirst("X-Zowe-Agent-Id")))
            .and().start();

        given().header("X-Zowe-Agent-Id", "original").get(basePath + "/ordinary/api/v1/tools").then().statusCode(200);
        assertEquals(1, service.getCounter());
    }
}
