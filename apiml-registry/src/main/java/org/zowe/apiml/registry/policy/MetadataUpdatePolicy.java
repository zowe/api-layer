/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.policy;

import org.zowe.apiml.registry.RestrictedMetadataException;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * The metadata-update policy (finding R-2 / decision D6).
 * <p>
 * A service declares its routing, authentication scheme, CORS settings and external URL in its registration
 * metadata, and that initial registration is deliberately unrestricted - an onboarded service has to be able to
 * declare them. The post-registration metadata write is another matter: it lets any authenticated registry client
 * rewrite those same keys on any instance, which changes where the Gateway routes the service, how callers
 * authenticate to it and which origins the browser accepts.
 * <p>
 * So this policy refuses a metadata update that would set or change one of those keys. It compares the merged
 * candidate with what is already stored: re-sending the current value is not a change and stays allowed. A blank
 * value is a change like any other - some Eureka clients remove a key by writing an empty string.
 * <p>
 * The matchers follow the predicates the consumers actually use, not the "clean" dotted key shapes: a lookalike
 * key that starts with the same prefix, or that the V1 translation merely renames, reaches the same Gateway code
 * path as the canonical key and must be refused just the same.
 * <ul>
 *     <li>any key starting with {@code apiml.authentication.} - the authentication scheme, APPLID, SSO and
 *         header settings read by {@code EurekaMetadataParser.parseAuthentication}</li>
 *     <li>any key starting with {@code apiml.routes} - {@code EurekaMetadataParser.filterMetadata} accepts every
 *         key with that prefix whose last segment is {@code gatewayUrl} or {@code serviceUrl}, so
 *         {@code apiml.routesX.evil.gatewayUrl} is a route to the Gateway exactly like
 *         {@code apiml.routes.1.gatewayUrl}</li>
 *     <li>any key containing {@code routed-services} - {@code MetadataTranslationService.translateRoutes} matches
 *         any key that contains the V1 name and rewrites it into {@code apiml.routes...}, so a V1 key with any
 *         prefix reaches the Gateway as a route through the translation interceptor</li>
 *     <li>any key starting with {@code apiml.cors} - {@code CorsUtils.createCorsConfigurationForService} reads
 *         {@code apiml.corsEnabled}, {@code apiml.corsAllowedOrigins}, {@code apiml.corsAllowedHeaders},
 *         {@code apiml.corsAllowCredentials} and {@code apiml.corsAllowedMethods}</li>
 *     <li>{@code apiml.service.externalUrl} - the advertised external URL used to build route predicates</li>
 *     <li>{@code apiml.service.supportClientCertForwarding} - whether the client certificate is forwarded</li>
 *     <li>{@code apiml.enableUrlEncodedCharacters} - whether encoded characters are let through the route</li>
 *     <li>{@code apiml.gateway.applyRateLimiterFilter}, {@code apiml.gateway.rateLimiterCapacity},
 *         {@code apiml.gateway.rateLimiterTokens}, {@code apiml.gateway.rateLimiterRefillDuration} - the
 *         per-service rate limiter configuration, which decides whether traffic reaches the service at all</li>
 *     <li>{@code apiml.service.apimlId}, {@code apiml.registrationType}, {@code apiml.lb.type} - how the
 *         instance is grouped, exposed through the Gateway index and picked by the load balancer</li>
 * </ul>
 * Display-only keys ({@code apiml.service.title}, {@code apiml.catalog.tile.*}, {@code apiml.apiInfo.*} document
 * links) are not restricted: they change what the catalog shows but not where traffic goes or who may send it.
 */
public final class MetadataUpdatePolicy {

    private static final List<String> RESTRICTED_PREFIXES = List.of(
        "apiml.authentication.",
        "apiml.routes",
        "apiml.cors"
    );

    /** The V1 route translation matches any key that contains this name, wherever it appears. */
    private static final String RESTRICTED_CONTAINS = "routed-services";

    private static final Set<String> RESTRICTED_KEYS = Set.of(
        "apiml.service.externalUrl",
        "apiml.service.supportClientCertForwarding",
        "apiml.enableUrlEncodedCharacters",
        "apiml.gateway.applyRateLimiterFilter",
        "apiml.gateway.rateLimiterCapacity",
        "apiml.gateway.rateLimiterTokens",
        "apiml.gateway.rateLimiterRefillDuration",
        "apiml.service.apimlId",
        "apiml.registrationType",
        "apiml.lb.type"
    );

    private MetadataUpdatePolicy() {
    }

    /** Whether a metadata update may not set or change the key. */
    public static boolean isRestricted(String key) {
        if (key == null) {
            return false;
        }
        return RESTRICTED_KEYS.contains(key)
            || key.contains(RESTRICTED_CONTAINS)
            || RESTRICTED_PREFIXES.stream().anyMatch(key::startsWith);
    }

    /**
     * The restricted keys an update would actually set or change.
     *
     * @param stored   what the instance currently carries, or null for an empty map
     * @param incoming what the client sent
     * @return the sorted key names whose value would differ from the stored one
     */
    public static List<String> restrictedChanges(Map<String, String> stored, Map<String, String> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return List.of();
        }
        Set<String> changed = new TreeSet<>();
        for (Map.Entry<String, String> entry : incoming.entrySet()) {
            if (!isRestricted(entry.getKey())) {
                continue;
            }
            String previous = stored == null ? null : stored.get(entry.getKey());
            if (!Objects.equals(previous, entry.getValue())) {
                changed.add(entry.getKey());
            }
        }
        return List.copyOf(changed);
    }

    /**
     * Refuses the update when it would set or change a restricted key.
     *
     * @throws RestrictedMetadataException naming the keys that would change and nothing else
     */
    public static void check(Map<String, String> stored, Map<String, String> incoming) {
        List<String> changed = restrictedChanges(stored, incoming);
        if (!changed.isEmpty()) {
            throw new RestrictedMetadataException(changed);
        }
    }

}
