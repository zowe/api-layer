/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.config;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.product.logging.annotations.InjectApimlLogger;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.springframework.boot.health.contributor.Status.DOWN;
import static org.springframework.boot.health.contributor.Status.UP;

/**
 * Gateway health information (/application/health)
 * This class contributes Gateway's information to {@link org.springframework.cloud.netflix.eureka.EurekaHealthCheckHandler}
 *
 */
@Component
@ConditionalOnMissingBean(name = "modulithConfig")
public class GatewayHealthIndicator extends AbstractHealthIndicator implements InitializingBean {

    protected final DiscoveryClient discoveryClient;
    private final String apiCatalogServiceId;

    /**
     * The Gateway does not know apiml.discovery.allPeersUrls (it is a Discovery Service / modulith property). The list
     * of Discovery Service peers is available to it only as the Eureka client's default zone.
     */
    @Value("${eureka.client.serviceUrl.defaultZone:#{null}}")
    private String discoveryServiceUrls;

    @InjectApimlLogger
    private final ApimlLogger apimlLog = ApimlLogger.empty();

    private final AtomicBoolean startedInformationPublished = new AtomicBoolean(false);
    private final AtomicBoolean startedHaInformationPublished = new AtomicBoolean(false);
    private final AtomicBoolean applicationReady = new AtomicBoolean(false);

    private final AtomicInteger gatewayCount = new AtomicInteger(0);
    private final AtomicInteger zaasCount = new AtomicInteger(0);
    private final AtomicInteger discoveryCount = new AtomicInteger(0);

    private int expectedInstanceCount;

    public GatewayHealthIndicator(DiscoveryClient discoveryClient,
                                  @Value("${apiml.catalog.serviceId:}") String apiCatalogServiceId) {
        this.discoveryClient = discoveryClient;
        this.apiCatalogServiceId = apiCatalogServiceId;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        this.expectedInstanceCount = Optional.ofNullable(discoveryServiceUrls)
            .map(discoveryServicesList -> discoveryServicesList.split(","))
            .filter(Objects::nonNull)
            .map(i -> i.length)
            .orElse(1);
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        var anyCatalogIsAvailable = StringUtils.isNotBlank(apiCatalogServiceId);
        var apiCatalogUp = anyCatalogIsAvailable && !this.discoveryClient.getInstances(apiCatalogServiceId).isEmpty();

        // When DS goes 'down' after it was already 'up', the new status is not shown. This is probably feature of
        // Eureka client which caches the status of services. When DS is down the cache is not refreshed.
        var discoveryUp = !this.discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId()).isEmpty();
        var zaasUp = !this.discoveryClient.getInstances(CoreService.ZAAS.getServiceId()).isEmpty();

        refreshInstanceCounts();

        builder.status(toStatus(discoveryUp))
            .withDetail(CoreService.DISCOVERY.getServiceId(), toStatus(discoveryUp).getCode())
            .withDetail(CoreService.ZAAS.getServiceId(), toStatus(zaasUp).getCode())
            .withDetail("gatewayCount", gatewayCount)
            .withDetail("zaasCount", zaasCount);

        if (anyCatalogIsAvailable) {
            builder.withDetail(CoreService.API_CATALOG.getServiceId(), toStatus(apiCatalogUp).getCode());
        }

        var fullyUp = discoveryUp && apiCatalogUp && zaasUp && applicationReady.get();
        if (fullyUp) {
            onFullyUp();
        }
        // check number of instances (non-modulith), the HA is complete only if this instance is fully up too
        if (fullyUp && isFullyHaUp()) {
            onFullyHaUp();
        }
    }

    private void refreshInstanceCounts() {
        gatewayCount.set(this.discoveryClient.getInstances(CoreService.GATEWAY.getServiceId()).size());
        discoveryCount.set(this.discoveryClient.getInstances(CoreService.DISCOVERY.getServiceId()).size());
        zaasCount.set(this.discoveryClient.getInstances(CoreService.ZAAS.getServiceId()).size());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationEvent(ApplicationReadyEvent event) {
        applicationReady.set(true);
    }

    private void onFullyUp() {
        if (startedInformationPublished.compareAndSet(false, true)) {
            apimlLog.log("org.zowe.apiml.common.mediationLayerStarted");
        }
    }

    private boolean isFullyHaUp() {
        if (expectedInstanceCount > 1) {
            refreshInstanceCounts();
            return expectedInstanceCount == gatewayCount.get()
                && expectedInstanceCount == zaasCount.get()
                && expectedInstanceCount == discoveryCount.get();
        }
        return false;
    }

    private void onFullyHaUp() {
        if (startedHaInformationPublished.compareAndSet(false, true)) {
            apimlLog.log("org.zowe.apiml.common.mediationLayerStartedHA");
        }
    }

    boolean isStartedInformationPublished() {
        return startedInformationPublished.get();
    }

    private Status toStatus(boolean up) {
        return up ? UP : DOWN;
    }

}
