/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import jakarta.annotation.Nonnull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.cloud.commons.util.InetUtilsProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.zowe.apiml.discovery.staticdef.StaticServicesRegistrationService;
import org.zowe.apiml.registry.RegistrationKind;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.PortInfo;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.product.service.ServiceStartupEventHandler;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Brings the registry up and keeps it swept.
 * <p>
 * Replaces three separate Eureka-era mechanisms: {@code EurekaRegistryAvailableListener} (which triggered static
 * registration), Eureka's own eviction timer, and the Discovery Service registering itself as a Eureka client of
 * itself. That last one is worth noting - the old arrangement had the Discovery Service run a
 * {@code EurekaClient} that talked over HTTP to its own server port in order to appear in its own registry, and
 * {@code EurekaConfig} had to call {@code eurekaClient.getApplications()} purely to force that client to
 * initialise. Here it simply inserts itself.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RegistryLifecycle implements ApplicationListener<ApplicationReadyEvent> {

    private final ApplicationContext applicationContext;
    private final ServiceRegistry registry;
    private final StaticServicesRegistrationService staticServicesRegistrationService;
    private final ServiceStartupEventHandler startupEventHandler;
    private final ObjectProvider<InetUtils> inetUtilsProvider;

    @Value("${apiml.service.id:discovery}")
    private String serviceId;

    @Value("${apiml.service.hostname:localhost}")
    private String hostname;

    @Value("${apiml.service.port:10011}")
    private int port;

    @Value("${server.ssl.enabled:true}")
    private boolean sslEnabled;

    @Value("${apiml.registry.instance.ipAddress:#{null}}")
    private String configuredIpAddress;

    /**
     * Optional initial count for self-preservation. Local permanent registrations send no renewals.
     */
    @Value("${apiml.registry.server.defaultOpenForTrafficCount:0}")
    private int expectedClientsSendingRenews;

    @Value("${apiml.registry.server.evictionIntervalTimerInMs:60000}")
    private long evictionIntervalMs;

    private final AtomicBoolean startUpInfoPublished = new AtomicBoolean(false);
    /** Start of the previous eviction sweep, in {@link System#nanoTime()} units; 0 before the first run. */
    private final AtomicLong lastEvictionNanos = new AtomicLong();

    @Override
    public void onApplicationEvent(@Nonnull ApplicationReadyEvent event) {
        // ApimlConfig registers the modulith's core services, including the Gateway, with permanent leases.
        //
        // Everything else below has to happen in both deployments, which is what this class originally got
        // wrong: it was gated to servlet applications wholesale, leaving the modulith with no RegistryAvailable
        // event, no static service definitions and, worst of all, no lease eviction at all.
        //
        // The bean name is `apimlConfig`: the class was called ModulithConfig until the multi-service deployment
        // was removed (#5121) and the bean name follows the class name. Checking a name nothing defines makes the
        // guard permanently false, and the modulith then registers its Gateway here as a bare SELF instance -
        // empty metadata - with the same instance id ApimlConfig registers with the full Gateway registration.
        if (!applicationContext.containsBean("apimlConfig")) {
            try {
                registerSelf();
            } catch (RuntimeException e) {
                // Never fatal. The registry's job is to serve other services; not appearing in its own registry
                // is a degradation, not a reason to refuse to start. Under Eureka this was implicitly the case
                // because self-registration went over HTTP asynchronously and its failures were only logged.
                log.error("The Discovery Service could not register itself; it will still serve other services", e);
            }
        }

        // Opening for traffic publishes RegistryAvailable, which is what drives static registration - the same
        // ordering the Eureka-based implementation had, where static services were loaded from
        // EurekaRegistryAvailableEvent, published by Spring Cloud's server initializer in both deployments.
        registry.openForTraffic(expectedClientsSendingRenews);
        staticServicesRegistrationService.registerServices();

        if (startUpInfoPublished.compareAndSet(false, true)) {
            startupEventHandler.onServiceStartup("Discovery Service", ServiceStartupEventHandler.DEFAULT_DELAY_FACTOR);
        }
    }

    /**
     * Puts the Discovery Service into its own registry.
     * <p>
     * Registered as SELF: never evicted, never counted towards the heartbeat-expected total - it does not
     * heartbeat to itself - and not run through the registration interceptors, because its own identity is not
     * third-party input. Under Eureka the renewal accounting was fudged instead, by
     * {@code ApimlInstanceRegistry.getNumOfRenewsInLastMin()} adding a constant 2 to the observed rate.
     */
    private void registerSelf() {
        String scheme = sslEnabled ? "https" : "http";
        String baseUrl = scheme + "://" + hostname + ":" + port;

        ServiceInstance self = ServiceInstance.builder()
            .instanceId(hostname + ":" + serviceId + ":" + port)
            .appName(serviceId.toUpperCase())
            .hostName(hostname)
            .ipAddr(resolveIpAddress())
            .port(new PortInfo(port, !sslEnabled))
            .securePort(new PortInfo(sslEnabled ? port : 0, sslEnabled))
            .vipAddress(serviceId)
            .secureVipAddress(serviceId)
            .status(InstanceStatus.UP)
            .homePageUrl(baseUrl + "/")
            .statusPageUrl(baseUrl + "/application/info")
            .secureHealthCheckUrl(sslEnabled ? baseUrl + "/application/health" : null)
            .healthCheckUrl(sslEnabled ? null : baseUrl + "/application/health")
            .dataCenterInfo(DataCenterInfo.MY_OWN)
            .lease(Lease.permanent(System.currentTimeMillis()))
            .build();

        registry.register(self, RegistrationKind.SELF);
        log.debug("Discovery Service registered itself as {}", self.instanceId());
    }

    /**
     * Resolves the address the Discovery Service advertises in its own registration.
     * <p>
     * {@code apiml.registry.instance.ipAddress} is deliberately left unset in the default configuration so Eureka could
     * discover the address from the network interfaces; the replacement client does that through
     * {@code RegistryInstanceDefaults}, but this path bypasses the client and builds its own instance. Falling
     * back to the first non-loopback address (the same rule the client uses) keeps an explicit
     * {@code apiml.registry.instance.ipAddress} override authoritative while ensuring the registration is never
     * rejected for a blank {@code ipAddr}.
     */
    String resolveIpAddress() {
        if (configuredIpAddress != null && !configuredIpAddress.isBlank()) {
            return configuredIpAddress;
        }

        InetUtils inetUtils = inetUtilsProvider.getIfAvailable(() -> new InetUtils(new InetUtilsProperties()));
        String resolved = inetUtils.findFirstNonLoopbackHostInfo().getIpAddress();
        if (resolved == null || resolved.isBlank()) {
            // InetUtils already falls back to the loopback address, but the registry rejects a blank ipAddr,
            // so never pass one through even if that ever changes.
            return "127.0.0.1";
        }
        return resolved;
    }

    /**
     * Expires lapsed leases.
     * <p>
     * The slack passed to {@code evict} compensates for this task not firing exactly on schedule - a long GC
     * pause or a busy scheduler would otherwise make leases look older than they are and evict healthy services.
     * This is Eureka's {@code EvictionTask.getCompensationTimeMs}: the time since the previous sweep minus the
     * configured interval, floored at zero, so a sweep that ran on time adds no slack and one that ran 10
     * seconds late lets leases live 10 seconds longer.
     */
    @Scheduled(fixedDelayString = "${apiml.registry.server.evictionIntervalTimerInMs:60000}")
    public void evictExpiredLeases() {
        // Measured on every sweep, as Eureka did: time under self-preservation is not scheduler delay.
        long compensationMs = compensationTimeMs();
        if (!registry.evictionAllowed()) {
            log.debug("Lease expiration is currently disabled by self-preservation");
            return;
        }
        if (compensationMs > 0) {
            log.debug("Running the evict task with compensationTime {}ms", compensationMs);
        }
        int evicted = registry.evict(compensationMs);
        if (evicted > 0) {
            log.info("Evicted {} expired instance(s)", evicted);
        }
    }

    /**
     * How much later than its interval this sweep runs, in milliseconds.
     * <p>
     * {@link #lastEvictionNanos} holds the start of the previous sweep, so the first run after startup stakes
     * the clock and adds no slack. Eureka measured the same thing from {@code System.nanoTime()}.
     */
    long compensationTimeMs() {
        long now = System.nanoTime();
        long previous = lastEvictionNanos.getAndSet(now);
        if (previous == 0) {
            return 0;
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(now - previous);
        return Math.max(0, elapsedMs - evictionIntervalMs);
    }

}
