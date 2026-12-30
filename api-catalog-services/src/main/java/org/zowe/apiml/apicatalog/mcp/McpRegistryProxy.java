/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriUtils;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Calls the Gateway MCP tools endpoint
 * ({@code GET /gateway/api/v1/mcp/services/{serviceId}/tools}) on behalf of the caller of the API
 * Catalog. Used when the Catalog's own discovery is switched off so that the Catalog endpoint
 * returns the tools of the Gateway registry.
 * <p>
 * The caller's own credentials ({@code Authorization}, {@code Cookie} and {@code OIDC-token}
 * headers) are forwarded; the proxy never adds the API Catalog's client certificate or a
 * technical user token, so the Gateway authorizes the tools against the actual caller.
 */
@Slf4j
@Component
public class McpRegistryProxy {

    @SuppressWarnings("squid:S1075") // fixed path of the internal Gateway API
    static final String GATEWAY_TOOLS_PATH = "/gateway/api/v1/mcp/services/";
    static final String GATEWAY_TOOLS_SUFFIX = "/tools";
    private static final String TOO_LARGE = "response body exceeds 10 MiB";
    private static final Duration BLOCK_TIMEOUT = McpDiscoveryLimits.READ_TIMEOUT.plusSeconds(15);

    private final Supplier<WebClient> webClientSupplier;
    private final GatewayClient gatewayClient;

    @Autowired
    public McpRegistryProxy(McpDiscoveryWebClients webClients, GatewayClient gatewayClient) {
        this(webClients::discoveryClient, gatewayClient);
    }

    McpRegistryProxy(Supplier<WebClient> webClientSupplier, GatewayClient gatewayClient) {
        this.webClientSupplier = webClientSupplier;
        this.gatewayClient = gatewayClient;
    }

    /**
     * Fetches the tools of a service from the Gateway registry endpoint.
     *
     * @param serviceId     ID of the service
     * @param callerHeaders headers of the API Catalog request carrying the caller's credentials
     * @return status and raw body returned by the Gateway
     * @throws McpDiscoveryException when the Gateway cannot be reached or answers an oversized body
     */
    public ProxyResponse fetch(String serviceId, HttpHeaders callerHeaders) {
        URI uri = URI.create(gatewayBaseUrl() + GATEWAY_TOOLS_PATH
            + UriUtils.encodePathSegment(serviceId, StandardCharsets.UTF_8) + GATEWAY_TOOLS_SUFFIX);
        try {
            ProxyResponse response = webClientSupplier.get()
                .get()
                .uri(uri)
                .accept(MediaType.APPLICATION_JSON)
                .headers(headers -> copyCredentials(callerHeaders, headers))
                .exchangeToMono(clientResponse -> clientResponse.bodyToMono(String.class)
                    .defaultIfEmpty("")
                    .map(body -> new ProxyResponse(clientResponse.statusCode().value(), body)))
                .block(BLOCK_TIMEOUT);
            if (response == null) {
                throw new McpDiscoveryException("Gateway returned no response");
            }
            if (response.body().getBytes(StandardCharsets.UTF_8).length > McpDiscoveryLimits.MAX_RESPONSE_BYTES) {
                throw new McpDiscoveryException(TOO_LARGE);
            }
            return response;
        } catch (McpDiscoveryException e) {
            throw e;
        } catch (DataBufferLimitException e) {
            throw new McpDiscoveryException(TOO_LARGE);
        } catch (RuntimeException e) {
            throw new McpDiscoveryException("Gateway request failed (" + McpHttpUtils.shortThrowable(e) + ")");
        }
    }

    private static void copyCredentials(HttpHeaders from, HttpHeaders to) {
        copyHeader(from, to, HttpHeaders.AUTHORIZATION);
        copyHeader(from, to, HttpHeaders.COOKIE);
        copyHeader(from, to, ApimlConstants.HEADER_OIDC_TOKEN);
    }

    private static void copyHeader(HttpHeaders from, HttpHeaders to, String name) {
        if (from == null) {
            return;
        }
        String value = from.getFirst(name);
        if (StringUtils.isNotBlank(value)) {
            to.set(name, value);
        }
    }

    private String gatewayBaseUrl() {
        try {
            ServiceAddress address = gatewayClient.getGatewayConfigProperties();
            String baseUrl = address.getScheme() + "://" + address.getHostname();
            return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        } catch (RuntimeException e) {
            throw new McpDiscoveryException("Gateway is not available");
        }
    }

    /**
     * Raw response of the Gateway MCP tools endpoint.
     *
     * @param status HTTP status code
     * @param body   response body as text
     */
    public record ProxyResponse(int status, String body) {
    }

}
