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

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.GeneratedTool;
import org.zowe.apiml.mcp.McpServiceMetadata;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Provides the MCP tools the Gateway generates from the OpenAPI documents of REST services that
 * opted in with the {@code apiml.mcp.openapi.enabled} metadata (decision F8 of #5108).
 * <p>
 * Every UP instance of an opted-in service is discovered; the OpenAPI document is read from the
 * {@code swaggerUrl} of the selected {@code apiml.apiInfo} entry using the Gateway's service HTTP
 * client (mTLS) and cached per service for {@code apiml.mcp.openapi.cacheTtl}. A service whose
 * document cannot be fetched or parsed is omitted from {@code tools/list} with exactly one WARN;
 * the list never fails as a whole. A service that did not opt in is never fetched.
 * <p>
 * When {@code apiml.mcp.authorization.enabled} is on, the generated tools are filtered with the
 * {@link McpAuthorizer} and the E5 SAF profile of the tool
 * ({@code <prefix>MCP.<SERVICEID>.<TOOL>} with the generated name before prefixing), where the
 * user is the authenticated principal of the aggregated request; a SAF error omits the tool (fail
 * closed). When {@code apiml.mcp.policy.enabled} is on, a generated tool the embedded policy
 * engine hides from a tool list (decision G6 of #5108) is omitted as well. The filtered list is
 * never cached, the cache keeps the unfiltered tools only.
 */
@Slf4j
@Component
public class McpOpenApiTools {

    private final ReactiveDiscoveryClient discoveryClient;
    private final WebClient client;
    private final McpOpenApiProperties properties;
    private final McpOpenApiToolGenerator generator;
    private final McpAuthorizer authorizer;
    private final McpAuthorizationProperties authorizationProperties;
    private final McpAggregationProperties aggregationProperties;
    private final McpPolicyEnforcement policy;
    private final Clock clock;
    private final Map<String, CachedTools> cache = new ConcurrentHashMap<>();

    /**
     * Creates the component with the system UTC clock.
     *
     * @param discoveryClient        discovery client used to find the opted-in services
     * @param webClient              Gateway service HTTP client (client certificate, mTLS)
     * @param properties             OpenAPI configuration
     * @param generator              generator of the tools of an OpenAPI document
     * @param authorizer             MCP SAF authorizer
     * @param authorizationProperties configuration of the per-tool SAF authorization
     * @param aggregationProperties  configuration of the aggregated endpoint (separator, timeout)
     * @param responseProperties     configuration of the response body limit
     * @param policy                 embedded policy engine shared with the MCP routes
     */
    @Autowired
    public McpOpenApiTools(
        ReactiveDiscoveryClient discoveryClient,
        @Qualifier("webClientClientCert") WebClient webClient,
        McpOpenApiProperties properties,
        McpOpenApiToolGenerator generator,
        McpAuthorizer authorizer,
        McpAuthorizationProperties authorizationProperties,
        McpAggregationProperties aggregationProperties,
        McpResponseProperties responseProperties,
        McpPolicyEnforcement policy
    ) {
        this(discoveryClient, webClient, properties, generator, authorizer, authorizationProperties,
            aggregationProperties, responseProperties, policy, Clock.systemUTC());
    }

    /**
     * Creates the component with the given clock. The Gateway has no clock bean (the modulith
     * already defines one for OIDC tokens), so the clock is an implementation detail passed in
     * directly, like in {@link McpAggregationSessionRegistry}.
     *
     * @param discoveryClient         discovery client used to find the opted-in services
     * @param webClient               Gateway service HTTP client (client certificate, mTLS)
     * @param properties              OpenAPI configuration
     * @param generator               generator of the tools of an OpenAPI document
     * @param authorizer              MCP SAF authorizer
     * @param authorizationProperties configuration of the per-tool SAF authorization
     * @param aggregationProperties   configuration of the aggregated endpoint (separator, timeout)
     * @param responseProperties      configuration of the response body limit
     * @param policy                  embedded policy engine shared with the MCP routes
     * @param clock                   clock whose instant decides about the cache expiry
     */
    McpOpenApiTools(
        ReactiveDiscoveryClient discoveryClient,
        WebClient webClient,
        McpOpenApiProperties properties,
        McpOpenApiToolGenerator generator,
        McpAuthorizer authorizer,
        McpAuthorizationProperties authorizationProperties,
        McpAggregationProperties aggregationProperties,
        McpResponseProperties responseProperties,
        McpPolicyEnforcement policy,
        Clock clock
    ) {
        this.discoveryClient = discoveryClient;
        this.properties = properties;
        this.generator = generator;
        this.authorizer = authorizer;
        this.authorizationProperties = authorizationProperties;
        this.aggregationProperties = aggregationProperties;
        this.policy = policy;
        this.clock = clock;
        this.client = webClient.mutate()
            .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(responseProperties.getMaxResponseBodySize()))
            .build();
    }

    /**
     * Lists the tools generated from the OpenAPI documents of the opted-in services the caller
     * is allowed to use, sorted by the service ID.
     *
     * @param principal name of the authenticated principal of the aggregated request, the user
     *                  of the SAF authorization and of the policy engine
     * @param agentId   agent ID of the aggregated request, {@code null} when there is none
     * @return the tools as they appear in the aggregated {@code tools/list}, every tool filtered
     *     with the SAF authorization when it is enabled and hidden by the embedded policy engine
     *     when it is enabled
     */
    public Mono<List<JsonNode>> list(String principal, String agentId) {
        return discoveryClient.getServices()
            .map(String::trim)
            .filter(StringUtils::isNotBlank)
            .distinct()
            .flatMap(this::discoverService)
            .collectList()
            .map(McpOpenApiTools::sorted)
            .flatMapMany(Flux::fromIterable)
            .concatMap(instance -> toolsOf(instance, principal, agentId))
            .collectList()
            .map(McpOpenApiTools::flatten);
    }

    private Mono<ServiceInstance> discoverService(String serviceId) {
        return discoveryClient.getInstances(serviceId)
            .filter(McpAggregationBackends::isUp)
            .filter(McpServiceMetadata::isOpenApiEnabled)
            .next();
    }

    private static List<ServiceInstance> sorted(List<ServiceInstance> instances) {
        Map<String, ServiceInstance> unique = new LinkedHashMap<>();
        for (ServiceInstance instance : instances) {
            unique.putIfAbsent(lowerCaseServiceId(instance), instance);
        }
        return unique.values().stream()
            .sorted(Comparator.comparing(McpOpenApiTools::lowerCaseServiceId))
            .toList();
    }

    private static List<JsonNode> flatten(List<List<JsonNode>> toolLists) {
        List<JsonNode> tools = new ArrayList<>();
        for (List<JsonNode> toolList : toolLists) {
            tools.addAll(toolList);
        }
        return List.copyOf(tools);
    }

    private static String lowerCaseServiceId(ServiceInstance instance) {
        return instance.getServiceId().toLowerCase(Locale.ROOT);
    }

    private Mono<List<JsonNode>> toolsOf(ServiceInstance instance, String principal, String agentId) {
        String serviceId = lowerCaseServiceId(instance);
        return generatedTools(instance)
            .onErrorResume(error -> {
                log.warn("Omitted OpenAPI service '{}' from tools/list: {}", serviceId,
                    error.getClass().getSimpleName());
                return Mono.just(List.of());
            })
            .map(tools -> published(tools, principal, agentId));
    }

    private Mono<List<GeneratedTool>> generatedTools(ServiceInstance instance) {
        String serviceId = lowerCaseServiceId(instance);
        Optional<List<GeneratedTool>> cached = cachedTools(serviceId);
        if (cached.isPresent()) {
            return Mono.just(cached.get());
        }
        String documentUrl = documentUrl(instance);
        if (documentUrl == null) {
            return Mono.error(new OpenApiFetchException("no swaggerUrl"));
        }
        Set<String> methods = McpServiceMetadata.getOpenApiMethods(instance.getMetadata());
        String separator = aggregationProperties.getSeparator();
        return client.get()
            .uri(documentUrl)
            .exchangeToMono(response -> {
                if (!response.statusCode().is2xxSuccessful()) {
                    return response.releaseBody()
                        .then(Mono.error(new OpenApiFetchException("HTTP " + response.statusCode().value())));
                }
                return response.bodyToMono(String.class).defaultIfEmpty("");
            })
            .map(document -> {
                List<GeneratedTool> tools = generator.generate(serviceId, separator, document, methods);
                cache.put(serviceId, new CachedTools(tools, clock.instant().plus(properties.getCacheTtl())));
                return tools;
            })
            .timeout(aggregationProperties.getBackendTimeout());
    }

    private Optional<List<GeneratedTool>> cachedTools(String serviceId) {
        CachedTools cached = cache.get(serviceId);
        if (cached == null) {
            return Optional.empty();
        }
        if (!clock.instant().isBefore(cached.expiresAt())) {
            cache.remove(serviceId, cached);
            return Optional.empty();
        }
        return Optional.of(cached.tools());
    }

    /**
     * Resolves a tool generated from the OpenAPI document of an opted-in service for a
     * {@code tools/call} (decision F9 of #5108).
     *
     * @param serviceId ID of the service in lower case, as it appears in the aggregated tool name
     * @param toolName  generated name of the tool before prefixing (the part the SAF profile uses)
     * @return the service instance and the tool; empty when the service is unknown, is not UP,
     *     did not opt in or has no such tool; an error when the document cannot be fetched or
     *     parsed
     */
    public Mono<ResolvedTool> find(String serviceId, String toolName) {
        if (StringUtils.isBlank(serviceId) || StringUtils.isBlank(toolName)) {
            return Mono.empty();
        }
        return discoveryClient.getServices()
            .map(String::trim)
            .filter(StringUtils::isNotBlank)
            .distinct()
            .filter(id -> id.toLowerCase(Locale.ROOT).equals(serviceId))
            .flatMap(this::discoverService)
            .next()
            .flatMap(instance -> generatedTools(instance)
                .flatMap(tools -> found(instance, tools, toolName)));
    }

    private static Mono<ResolvedTool> found(
        ServiceInstance instance, List<GeneratedTool> tools, String toolName
    ) {
        for (GeneratedTool tool : tools) {
            if (toolName.equals(tool.name())) {
                return Mono.just(new ResolvedTool(instance, tool));
            }
        }
        return Mono.empty();
    }

    private List<JsonNode> published(List<GeneratedTool> tools, String principal, String agentId) {
        List<JsonNode> published = new ArrayList<>(tools.size());
        boolean authorize = authorizationProperties.isEnabled();
        for (GeneratedTool tool : tools) {
            if ((!authorize || isAllowed(tool, principal)) && !isHidden(tool, principal, agentId)) {
                published.add(tool.tool());
            }
        }
        return List.copyOf(published);
    }

    private boolean isHidden(GeneratedTool tool, String principal, String agentId) {
        return policy.isEnabled() && policy.isHidden(tool.serviceId(), tool.name(), principal, agentId);
    }

    private boolean isAllowed(GeneratedTool tool, String principal) {
        try {
            return authorizer.isAllowed(tool.serviceId(), McpSafProfile.Kind.TOOL, tool.name(), principal);
        } catch (RuntimeException e) {
            log.debug("SAF authorization of generated MCP tool '{}' of service '{}' failed closed: {}",
                tool.name(), tool.serviceId(), e.getClass().getName());
            return false;
        }
    }

    /**
     * Resolves the URL of the OpenAPI document of a service instance: the {@code swaggerUrl} of
     * the {@code apiml.apiInfo} entry selected by {@code apiml.mcp.openapi.apiId}, or of the
     * first entry with a {@code swaggerUrl} when no API ID is configured. An absolute http(s)
     * URL is used as announced; a path is resolved against the instance (scheme, host, port).
     *
     * @param instance service instance
     * @return URL of the OpenAPI document, {@code null} when the instance announces none or one
     *     with an unsupported scheme
     */
    static String documentUrl(ServiceInstance instance) {
        Map<String, String> metadata = instance.getMetadata();
        if (metadata == null) {
            return null;
        }
        String wantedApiId = McpServiceMetadata.getOpenApiApiId(metadata);
        for (Integer index : apiInfoIndices(metadata)) {
            String prefix = EurekaMetadataDefinition.API_INFO + "." + index + ".";
            String swaggerUrl = metadata.get(prefix + EurekaMetadataDefinition.API_INFO_SWAGGER_URL);
            if (StringUtils.isNotBlank(swaggerUrl)) {
                String apiId = metadata.get(prefix + EurekaMetadataDefinition.API_INFO_API_ID);
                if ((wantedApiId == null) || wantedApiId.equalsIgnoreCase(apiId)) {
                    return resolveUrl(instance, swaggerUrl.trim());
                }
            }
        }
        return null;
    }

    private static List<Integer> apiInfoIndices(Map<String, String> metadata) {
        String prefix = EurekaMetadataDefinition.API_INFO + ".";
        Set<Integer> indices = new TreeSet<>();
        for (String key : metadata.keySet()) {
            if ((key == null) || !key.startsWith(prefix)) {
                continue;
            }
            String rest = key.substring(prefix.length());
            int separator = rest.indexOf('.');
            String index = (separator > 0) ? rest.substring(0, separator) : rest;
            try {
                indices.add(Integer.parseInt(index));
            } catch (NumberFormatException e) {
                log.debug("Ignoring metadata key with a non-numeric API info index");
            }
        }
        return new ArrayList<>(indices);
    }

    private static String resolveUrl(ServiceInstance instance, String swaggerUrl) {
        String lowerCase = swaggerUrl.toLowerCase(Locale.ROOT);
        if (lowerCase.startsWith("http://") || lowerCase.startsWith("https://")) {
            return swaggerUrl;
        }
        if (!swaggerUrl.startsWith("/")) {
            return null;
        }
        if (StringUtils.isBlank(instance.getHost()) || (instance.getPort() <= 0)) {
            return null;
        }
        return (instance.isSecure() ? "https" : "http") + "://" + instance.getHost() + ":" + instance.getPort()
            + swaggerUrl;
    }

    /**
     * Tools generated from the OpenAPI document of one service and the time the cache expires.
     */
    private record CachedTools(List<GeneratedTool> tools, Instant expiresAt) {
    }

    /**
     * A generated tool together with the service instance whose document it was generated from;
     * the instance carries the routes the gateway path of the operation is derived from.
     *
     * @param instance service instance the tool belongs to
     * @param tool     the generated tool and its HTTP operation
     */
    public record ResolvedTool(ServiceInstance instance, GeneratedTool tool) {
    }

    /**
     * Failure of a fetch of an OpenAPI document. The message carries only the failing step and
     * an HTTP status, never a document or a URL.
     */
    static class OpenApiFetchException extends RuntimeException {

        OpenApiFetchException(String message) {
            super(message);
        }

    }

}
