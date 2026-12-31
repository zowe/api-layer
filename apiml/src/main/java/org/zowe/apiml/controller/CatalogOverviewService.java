/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.controller;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.stereotype.Service;
import org.zowe.apiml.config.ApplicationInfo;
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionInfoDetails;
import org.zowe.apiml.product.version.VersionService;
import org.zowe.apiml.zaas.security.login.Providers;
import org.zowe.apiml.zaas.security.service.JwtSecurity;

import java.util.List;

/**
 * Collects the data the public API ML overview shows: whether the authentication service is ready, how
 * many instances of the authentication service are registered, and the static build information.
 *
 * <p>The build information never changes while the process runs, so it is resolved once at construction.
 * The readiness and the registered instances are observations of a system that changes, so every call
 * reads them again; nothing is cached. Both readings are nullable: a lookup that fails is reported as
 * unknown rather than as a negative answer.
 */
@Slf4j
@Service
public class CatalogOverviewService {

    private static final String UNKNOWN_VERSION = "unknown";

    private final DiscoveryClient discoveryClient;
    private final Providers providers;
    private final JwtSecurity jwtSecurity;
    private final String authenticationServiceId;
    private final CatalogOverview.BuildInfo apiMl;
    private final CatalogOverview.BuildInfo zowe;

    /**
     * The registry client is injected by name: more than one {@link DiscoveryClient} bean exists on the
     * classpath ({@code registryDiscoveryClient}, the in-JVM registry this service reads, and
     * {@code apimlRegistryDiscoveryClient} for a service that fetches the registry over HTTP), and Spring
     * Cloud's {@code CompositeDiscoveryClient} is {@code @Primary} and aggregates them. The overview reports
     * the instances this process registered, so it reads the local registry directly.
     */
    public CatalogOverviewService(@Qualifier("registryDiscoveryClient") DiscoveryClient discoveryClient,
                                  VersionService versionService, ApplicationInfo applicationInfo,
                                  Providers providers, JwtSecurity jwtSecurity) {
        this.discoveryClient = discoveryClient;
        this.providers = providers;
        this.jwtSecurity = jwtSecurity;
        this.authenticationServiceId = applicationInfo.getAuthServiceId();

        VersionInfo versionInfo = versionService.getVersion();
        this.apiMl = buildInfo(versionInfo == null ? null : versionInfo.getApiml());
        this.zowe = buildInfo(versionInfo == null ? null : versionInfo.getZowe());
    }

    /**
     * Reads the current state of the API ML. The discovery lookup blocks, so callers on an event loop have
     * to move the call to a worker thread.
     *
     * @return the overview as observed now
     */
    public CatalogOverview overview() {
        return new CatalogOverview(authenticationReady(), instanceCount(), apiMl, zowe);
    }

    private Boolean authenticationReady() {
        try {
            if (!providers.isZosfmUsed()) {
                return Boolean.TRUE;
            }
            return jwtSecurity.getZosmfListener().isZosmfReady();
        } catch (RuntimeException e) {
            log.debug("Cannot determine whether the authentication service is ready: {}", e.getMessage());
            return null;
        }
    }

    private Integer instanceCount() {
        try {
            List<ServiceInstance> instances = discoveryClient.getInstances(authenticationServiceId);
            return instances == null ? 0 : instances.size();
        } catch (RuntimeException e) {
            log.debug("Cannot read the registered instances of {} from discovery: {}", authenticationServiceId, e.getMessage());
            return null;
        }
    }

    private static CatalogOverview.BuildInfo buildInfo(VersionInfoDetails details) {
        if (details == null || isUnknown(details.getVersion())) {
            return null;
        }
        String build = StringUtils.isBlank(details.getBuildNumber()) ? null : details.getBuildNumber();
        return new CatalogOverview.BuildInfo(details.getVersion(), build);
    }

    private static boolean isUnknown(String version) {
        return StringUtils.isBlank(version) || UNKNOWN_VERSION.equalsIgnoreCase(version.trim());
    }

}
