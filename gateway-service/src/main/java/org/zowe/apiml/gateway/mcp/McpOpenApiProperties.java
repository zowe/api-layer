/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Configuration of the MCP tools the Gateway generates from the OpenAPI documents of REST
 * services that opt in with the {@code apiml.mcp.openapi.enabled} metadata.
 */
@Component
public class McpOpenApiProperties {

    /**
     * Default of {@code apiml.mcp.openapi.cacheTtl}: how long the Gateway caches the OpenAPI
     * document and the tools generated from it per service.
     */
    public static final Duration DEFAULT_CACHE_TTL = Duration.ofMinutes(10);

    private final Duration cacheTtl;

    public McpOpenApiProperties(
        @Value("${apiml.mcp.openapi.cacheTtl:10m}") Duration cacheTtl
    ) {
        this.cacheTtl = ((cacheTtl == null) || cacheTtl.isZero() || cacheTtl.isNegative()) ? DEFAULT_CACHE_TTL : cacheTtl;
    }

    /**
     * @return configuration carrying every documented default
     */
    public static McpOpenApiProperties defaults() {
        return new McpOpenApiProperties(DEFAULT_CACHE_TTL);
    }

    /**
     * @return how long the tools generated from the OpenAPI document of a service are cached
     *     before the document is fetched again
     */
    public Duration getCacheTtl() {
        return cacheTtl;
    }

}
