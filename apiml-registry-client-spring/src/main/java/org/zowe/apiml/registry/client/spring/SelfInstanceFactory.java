/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client.spring;

import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.PortInfo;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds this service's own registration from its configuration.
 * <p>
 * The replacement for Netflix's {@code InstanceInfoFactory}, and for the copy of it APIML kept in the
 * Gateway's {@code ConnectionsConfig} so that the Gateway could register under its external URL. Both are
 * here, and the external-URL case is just a different host and port passed in.
 */
public final class SelfInstanceFactory {

    private SelfInstanceFactory() {
    }

    public static ServiceInstance create(RegistryInstanceProperties config, long now) {
        String hostname = config.resolvedHostname();

        // Netflix registered a new instance as STARTING unless instanceEnabledOnit was set, so that peers and
        // the routing table learn about it before it can receive traffic. The lifecycle promotes it to UP once
        // the application reports healthy.
        InstanceStatus initialStatus = config.isInstanceEnabledOnit()
            ? InstanceStatus.UP
            : InstanceStatus.STARTING;

        String instanceId = config.getInstanceId() != null
            ? config.getInstanceId()
            : hostname + ":" + config.getAppname() + ":" + config.advertisedPort();

        return ServiceInstance.builder()
            .instanceId(instanceId)
            .appName(config.getAppname())
            .appGroupName(config.getAppGroupName())
            .hostName(hostname)
            .ipAddr(config.getIpAddress())
            .port(new PortInfo(config.getNonSecurePort(), config.isNonSecurePortEnabled()))
            .securePort(new PortInfo(config.getSecurePort(), config.isSecurePortEnabled()))
            .homePageUrl(config.resolvedHomePageUrl())
            .statusPageUrl(config.resolvedStatusPageUrl())
            .healthCheckUrl(config.resolvedHealthCheckUrl())
            .secureHealthCheckUrl(config.resolvedSecureHealthCheckUrl())
            .vipAddress(config.getVirtualHostName())
            .secureVipAddress(config.getSecureVirtualHostName())
            .dataCenterInfo(DataCenterInfo.MY_OWN)
            .status(initialStatus)
            .lease(Lease.renewable(
                config.getLeaseRenewalIntervalInSeconds(),
                config.getLeaseExpirationDurationInSeconds(),
                now))
            .metadata(config.getMetadataMap())
            .lastUpdatedTimestamp(now)
            .lastDirtyTimestamp(now)
            .build();
    }

    public static ServiceInstance create(RegistryInstanceProperties config, long now, String advertisedBaseUrl) {
        return advertise(create(config, now), config, advertisedBaseUrl);
    }

    /**
     * Rebase an additional registration while preserving the node identity, lease and Gateway metadata.
     * In the modulith the Gateway instance is assembled separately from the client configuration.
     */
    public static ServiceInstance advertise(ServiceInstance gateway, RegistryInstanceProperties config, String advertisedBaseUrl) {
        if (advertisedBaseUrl == null || advertisedBaseUrl.isBlank()) {
            return gateway;
        }
        URI advertised = URI.create(advertisedBaseUrl);
        boolean https = "https".equalsIgnoreCase(advertised.getScheme());
        if (advertised.getHost() == null || (!https && !"http".equalsIgnoreCase(advertised.getScheme()))) {
            throw new IllegalArgumentException("apiml.service.externalUrl must be an HTTP or HTTPS URL with a host");
        }
        String base = trimTrailingSlash(advertisedBaseUrl);
        String hostname = advertised.getHost();
        int port = advertised.getPort() < 0 ? (https ? 443 : 80) : advertised.getPort();
        String healthCheckPath = config.getHealthCheckUrlPath();

        return gateway.toBuilder()
            .hostName(hostname)
            .port(port, gateway.port().enabled())
            .securePort(port, gateway.securePort().enabled())
            .homePageUrl(base + orSlash(config.getHomePageUrlPath()))
            .statusPageUrl(advertisedStatusPageUrl(config.getStatusPageUrlPath(), base))
            .healthCheckUrl(healthCheckPath == null || !gateway.port().enabled()
                ? null : "http://" + hostname + ":" + port + healthCheckPath)
            .secureHealthCheckUrl(healthCheckPath == null || !gateway.securePort().enabled()
                ? null : "https://" + hostname + ":" + port + healthCheckPath)
            .metadata(rewriteBase(gateway.metadata(), gateway.homePageUrl(), base))
            .build();
    }

    /**
     * A path that is already a complete URL must not be prefixed - see
     * RegistryInstanceProperties.absoluteUrl, where the same mistake produced a double-scheme URL that the
     * domain allow list rejected, refusing the whole registration.
     */
    private static String advertisedStatusPageUrl(String statusPageUrlPath, String base) {
        if (statusPageUrlPath == null) {
            return null;
        }
        return RegistryInstanceProperties.isAbsoluteUrl(statusPageUrlPath) ? statusPageUrlPath : base + statusPageUrlPath;
    }

    /**
     * Replaces the configured base URL wherever it appears in a metadata value.
     * <p>
     * Empty values are dropped rather than carried, which is what Netflix's factory did: a metadata key with an
     * empty value is indistinguishable on the wire from one that was never set, and the API Catalog treats the
     * two differently.
     */
    private static Map<String, String> rewriteBase(Map<String, String> metadata, String configuredHomePageUrl, String advertisedBase) {
        String from = configuredHomePageUrl == null ? null : trimTrailingSlash(configuredHomePageUrl) + "/";
        String to = advertisedBase + "/";

        Map<String, String> rewritten = new LinkedHashMap<>();
        metadata.forEach((key, value) -> {
            if (value == null || value.isEmpty()) {
                return;
            }
            rewritten.put(key, from == null ? value : value.replace(from, to));
        });
        return rewritten;
    }

    private static String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String orSlash(String path) {
        return path == null ? "/" : path;
    }

}
