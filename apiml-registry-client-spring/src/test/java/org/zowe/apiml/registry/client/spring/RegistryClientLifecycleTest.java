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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.discovery.event.HeartbeatEvent;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.actuate.endpoint.StatusAggregator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.client.RegistryTransport;
import org.zowe.apiml.registry.model.Application;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistryClientLifecycleTest {

    private RecordingTransport transport;
    private RegistryClient client;
    private RegistryFetchProperties config;
    private RegistryInstanceProperties instanceConfig;
    private List<ApplicationEvent> events;

    private final Logger lifecycleLog = (Logger) LoggerFactory.getLogger(RegistryClientLifecycle.class);
    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private Level previousLogLevel;

    @BeforeEach
    void setUp() {
        transport = new RecordingTransport();
        instanceConfig = new RegistryInstanceProperties();
        instanceConfig.setAppname("zaas");
        instanceConfig.setHostname("localhost");
        instanceConfig.setIpAddress("127.0.0.1");
        client = new RegistryClient(transport, SelfInstanceFactory.create(instanceConfig, 1L));

        config = new RegistryFetchProperties();
        // Long enough that no scheduled run can interleave with the assertions; start() and stop() do their
        // work synchronously, which is the point of testing them this way.
        config.setRegistryFetchIntervalSeconds(3600);
        config.setInstanceInfoReplicationIntervalSeconds(3600);
        // The heartbeat is paced by the lease, not by instance-info replication, so this is what has to be pushed
        // out for the scheduled work not to interleave.
        instanceConfig.setLeaseRenewalIntervalInSeconds(3600);

        events = new CopyOnWriteArrayList<>();

        logAppender.list = new CopyOnWriteArrayList<>();
        logAppender.start();
        previousLogLevel = lifecycleLog.getLevel();
        lifecycleLog.setLevel(Level.DEBUG);
        lifecycleLog.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        lifecycleLog.detachAppender(logAppender);
        logAppender.stop();
        lifecycleLog.setLevel(previousLogLevel);
    }

    private RegistryClientLifecycle lifecycle(HealthStatusSource healthStatusSource) {
        ApplicationEventPublisher publisher = event -> events.add((ApplicationEvent) event);
        return new RegistryClientLifecycle(client, config, instanceConfig, publisher, healthStatusSource);
    }

    private static HealthStatusSource health(Status status) {
        HealthIndicator indicator = () -> Health.status(status).build();
        return new HealthStatusSource(
            StatusAggregator.getDefault(),
            Map.<String, HealthContributor>of("test", indicator),
            Map.of());
    }

    private static ServiceInstance instance(String instanceId, String appName, InstanceStatus status) {
        return ServiceInstance.builder()
            .instanceId(instanceId)
            .appName(appName)
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .status(status)
            .build();
    }

    private List<String> messages(Level level, String fragment) {
        return logAppender.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .filter(message -> message.contains(fragment))
            .toList();
    }

    private boolean logged(Level level, String fragment) {
        return !messages(level, fragment).isEmpty();
    }

    private ILoggingEvent logEvent(String message) {
        return logAppender.list.stream()
            .filter(event -> event.getFormattedMessage().equals(message))
            .findFirst()
            .orElseThrow(() -> new AssertionError("No log event '" + message + "' in " + logAppender.list));
    }

    private List<HeartbeatEvent> heartbeatEvents() {
        return events.stream()
            .filter(HeartbeatEvent.class::isInstance)
            .map(HeartbeatEvent.class::cast)
            .toList();
    }

    private List<RegistryRegisteredEvent> registrationEvents() {
        return events.stream()
            .filter(RegistryRegisteredEvent.class::isInstance)
            .map(RegistryRegisteredEvent.class::cast)
            .toList();
    }

    @Nested
    class GivenAHealthyService {

        @Test
        @DisplayName("Then it registers, fetches once, and advertises UP")
        void thenItRegistersAndBecomesUp() {
            RegistryClientLifecycle lifecycle = lifecycle(health(Status.UP));

            lifecycle.start();

            assertTrue(lifecycle.isRunning());
            assertEquals(2, transport.registrations.size());
            // Registered as STARTING so nothing routes to it before it is ready, then promoted.
            assertEquals(InstanceStatus.STARTING, transport.registrations.get(0).status());
            assertEquals(InstanceStatus.UP, transport.registrations.get(1).status());
            // A health change is not an operator override - see RegistryClient.updateStatus.
            assertEquals(List.of(), transport.statusUpdates,
                "a health-driven status change must not be written as a status override");
            assertEquals(1, transport.fullFetches.get(), "The first view must be fetched before serving requests");

            assertInstanceOf(RegistryCacheRefreshedEvent.class, events.get(0));
            // Spring Cloud's own discovery event, published on every cache refresh exactly as Eureka's client
            // did. GatewayInstanceInitializer re-resolves the Gateway on it and RouteRefreshListener rebuilds
            // the Gateway's routes, so dropping it removes both behaviours without failing to compile.
            assertInstanceOf(HeartbeatEvent.class, events.get(1));
            assertInstanceOf(RegistryRegisteredEvent.class, events.get(2));
            RegistryCacheRefreshedEvent refreshed = (RegistryCacheRefreshedEvent) events.get(0);
            assertSame(client.cache(), refreshed.getCache(),
                "consumers of the refresh event read this cache, so it has to be the one the client refreshes");
            RegistryRegisteredEvent registered = (RegistryRegisteredEvent) events.get(2);
            assertEquals(client.self(), registered.getInstance(),
                "the registration event announces this service's own instance");

            lifecycle.stop();

            assertFalse(lifecycle.isRunning());
            // Upper-cased app name, as the registry keys applications - see ServiceInstance.appName().
            assertEquals(List.of("ZAAS/localhost:zaas:80"), transport.cancellations);
        }

        @Test
        @DisplayName("Then a second start is ignored")
        void thenStartIsIdempotent() {
            RegistryClientLifecycle lifecycle = lifecycle(health(Status.UP));

            lifecycle.start();
            lifecycle.start();

            // STARTING at registration and UP when health promoted it; the second start does neither again.
            assertEquals(2, transport.registrations.size());
        }

    }

    @Nested
    class GivenAnUnhealthyService {

        /**
         * The reason {@code apiml.registry.client.healthcheck.enabled} exists: a process that is running but cannot
         * serve must not be advertised as available. It stays out of the routing table rather than accepting
         * requests it will fail.
         */
        @Test
        void thenItIsNotAdvertisedAsUp() {
            lifecycle(health(Status.DOWN)).start();

            assertEquals(2, transport.registrations.size());
            assertEquals(InstanceStatus.DOWN, transport.registrations.get(1).status());
            assertEquals(List.of(), transport.statusUpdates,
                "an unhealthy service must report its own status, not an operator override");
        }

        @Test
        @DisplayName("Then an unknown health status leaves the registered status alone")
        void thenUnknownHealthChangesNothing() {
            lifecycle(health(Status.UNKNOWN)).start();

            // Only the initial STARTING registration: an unknown status changes nothing.
            assertEquals(1, transport.registrations.size());
            assertEquals(List.of(), transport.statusUpdates);
        }

        @Test
        @DisplayName("Then the warning says which instances of which services this service can see")
        void thenTheWarningCarriesTheCacheDescription() {
            config.setFetchRegistry(false);
            client.cache().replace(new Applications(List.of(
                new Application("APILOOKUP", List.of(
                    instance("apilookup:10011", "APILOOKUP", InstanceStatus.UP),
                    instance("apilookup:20011", "APILOOKUP", InstanceStatus.STARTING))),
                new Application("GATEWAY", List.of(
                    instance("gateway:10010", "GATEWAY", InstanceStatus.UP),
                    instance("gateway:10023", "GATEWAY", InstanceStatus.DOWN)))
            ), 7L, "UP_2_"));

            RegistryClientLifecycle lifecycle = lifecycle(health(Status.DOWN));
            lifecycle.start();
            lifecycle.stop();

            List<String> warned = messages(Level.WARN, "Advertising DOWN");
            assertEquals(List.of("Advertising DOWN after 0 failed fetch(es); own registry view holds 4 instance(s): "
                    + "apilookup=apilookup:10011:UP|apilookup:20011:STARTING, "
                    + "gateway=gateway:10010:UP|gateway:10023:DOWN"),
                warned,
                "the warning must name every visible service and its instances, so an operator can tell a genuine "
                    + "fault from a service that cannot see the registry");
        }

        @Test
        @DisplayName("Then a status change the registry refuses is retried rather than believed")
        void thenARefusedStatusUpdateIsNotConsideredAdvertised() {
            instanceConfig.setLeaseRenewalIntervalInSeconds(1);
            config.setRegistryFetchIntervalSeconds(3600);
            transport.rejectRegistrationWithStatus = InstanceStatus.DOWN;

            RegistryClientLifecycle lifecycle = lifecycle(health(Status.DOWN));
            lifecycle.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> transport.registrationAttempts.stream()
                    .filter(status -> status == InstanceStatus.DOWN).count() >= 2);
            } finally {
                lifecycle.stop();
            }

            assertEquals(List.of(InstanceStatus.STARTING),
                transport.registrations.stream().map(ServiceInstance::status).toList(),
                "the registry rejected the DOWN registration, so the instance was never advertised DOWN");
            assertFalse(logged(Level.DEBUG, "Registered status is now DOWN"),
                "a refused status update must not be reported as applied");
        }

    }

    @Nested
    class GivenNoHealthCheck {

        @Test
        @DisplayName("Then the service is advertised UP once registered")
        void thenItGoesUpOnRegistration() {
            lifecycle(null).start();

            assertEquals(2, transport.registrations.size());
            assertEquals(InstanceStatus.UP, transport.registrations.get(1).status());
            assertEquals(List.of(), transport.statusUpdates);
        }

    }

    @Nested
    class GivenRegistrationIsDisabled {

        @Test
        @DisplayName("Then it only reads, and shutdown cancels nothing")
        void thenItOnlyReads() {
            config.setRegisterWithEureka(false);
            client = new RegistryClient(transport);
            RegistryClientLifecycle lifecycle = lifecycle(null);

            lifecycle.start();
            lifecycle.stop();

            assertEquals(List.of(), transport.registrations);
            assertEquals(List.of(), transport.cancellations);
            assertEquals(1, transport.fullFetches.get());
        }

    }

    @Nested
    class GivenFetchingIsDisabled {

        @Test
        @DisplayName("Then nothing is read, which is what a service that only publishes itself needs")
        void thenNothingIsFetched() {
            config.setFetchRegistry(false);

            lifecycle(null).start();

            // STARTING at registration, then UP from the health status; nothing else is read or written.
            assertEquals(2, transport.registrations.size());
            assertEquals(0, transport.fullFetches.get());
            assertEquals(0, transport.deltaFetches.get());
        }

    }

    @Nested
    class GivenUnregisterOnShutdownIsOff {

        @Test
        void thenTheLeaseIsLeftToExpire() {
            config.setShouldUnregisterOnShutdown(false);
            RegistryClientLifecycle lifecycle = lifecycle(null);

            lifecycle.start();
            lifecycle.stop();

            assertEquals(List.of(), transport.cancellations);
        }

    }

    @Nested
    class GivenShutdownIsRequested {

        @Test
        @DisplayName("Then stopping it is a no-op and touches no registry")
        void thenStopBeforeStartDoesNothing() {
            RegistryClientLifecycle lifecycle = lifecycle(health(Status.UP));

            lifecycle.stop();
            lifecycle.stop();

            assertFalse(lifecycle.isRunning());
            assertEquals(List.of(), transport.registrations);
            assertEquals(List.of(), transport.cancellations);
            assertEquals(0, transport.fullFetches.get());
        }

        @Test
        @DisplayName("Then a second stop does not unregister the service twice")
        void thenStopTwiceCancelsOnce() {
            RegistryClientLifecycle lifecycle = lifecycle(health(Status.UP));

            lifecycle.start();
            lifecycle.stop();
            lifecycle.stop();

            assertFalse(lifecycle.isRunning());
            assertEquals(List.of("ZAAS/localhost:zaas:80"), transport.cancellations);
        }

    }

    @Nested
    class GivenTheHeartbeatIsScheduled {

        @Test
        @DisplayName("Then a failed renewal is logged with the retry interval and no registration is announced")
        void thenAFailedRenewalIsLoggedAndRetriedLater() {
            instanceConfig.setLeaseRenewalIntervalInSeconds(1);
            config.setRegistryFetchIntervalSeconds(3600);
            config.setInstanceInfoReplicationIntervalSeconds(3600);
            transport.rejectRegistration = true;
            transport.renewRejected = true;

            RegistryClientLifecycle lifecycle = lifecycle(health(Status.UP));
            lifecycle.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(() ->
                    logged(Level.DEBUG, "Lease renewal failed; will retry in 3600s"));
            } finally {
                lifecycle.stop();
            }

            assertEquals(List.of(), transport.registrations, "the registry refused every registration");
            assertEquals(List.of(), registrationEvents(),
                "a service the registry has not accepted must not be announced as registered");
        }

        @Test
        @DisplayName("Then a renewal after a transient failure announces the service with its current status")
        void thenARenewalAfterAForgettingRegistryReannouncesTheService() {
            instanceConfig.setLeaseRenewalIntervalInSeconds(1);
            config.setRegistryFetchIntervalSeconds(3600);
            transport.renewalFailuresRemaining.set(1);

            RegistryClientLifecycle lifecycle = lifecycle(health(Status.UP));
            lifecycle.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> registrationEvents().size() >= 2);
            } finally {
                lifecycle.stop();
            }

            assertEquals(List.of(InstanceStatus.STARTING, InstanceStatus.UP),
                transport.registrations.stream().map(ServiceInstance::status).toList(),
                "the re-announcement must not write a status the service is already advertised under");
            RegistryRegisteredEvent reAnnounced = registrationEvents().get(1);
            assertEquals(client.self(), reAnnounced.getInstance());
            assertEquals(InstanceStatus.UP, reAnnounced.getInstance().status(),
                "the re-announcement carries the status the client last advertised, not the initial STARTING one");
        }

        @Test
        @DisplayName("Then a runtime failure in a scheduled heartbeat is logged and the schedule survives")
        void thenARuntimeFailureInTheHeartbeatIsSurvived() {
            instanceConfig.setLeaseRenewalIntervalInSeconds(1);
            config.setRegistryFetchIntervalSeconds(3600);
            transport.nextRenewalError = new IllegalStateException("registry exploded");

            RegistryClientLifecycle lifecycle = lifecycle(health(Status.UP));
            lifecycle.start();
            boolean registeredAfterTheFailure;
            try {
                await().atMost(Duration.ofSeconds(10)).until(() ->
                    logged(Level.DEBUG, "Heartbeat failed") && transport.successfulRenewals.get() >= 1);
                registeredAfterTheFailure = client.registered();
            } finally {
                lifecycle.stop();
            }

            ILoggingEvent failure = logEvent("Heartbeat failed");
            assertNotNull(failure.getThrowableProxy(), "the cause has to be logged or the failure is invisible");
            assertEquals("registry exploded", failure.getThrowableProxy().getMessage());
            assertTrue(registeredAfterTheFailure,
                "the later renewal succeeded, so the schedule survived the exception and stayed registered");
        }

    }

    @Nested
    class GivenTheCacheRefreshIsScheduled {

        @Test
        @DisplayName("Then every refreshed view publishes the cache event and Spring Cloud's heartbeat")
        void thenEveryRefreshedViewIsAnnounced() {
            config.setRegisterWithEureka(false);
            config.setRegistryFetchIntervalSeconds(1);
            client = new RegistryClient(transport);

            RegistryClientLifecycle lifecycle = lifecycle(null);
            lifecycle.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> heartbeatEvents().size() >= 2);
            } finally {
                lifecycle.stop();
            }

            List<HeartbeatEvent> heartbeats = heartbeatEvents();
            assertTrue(heartbeats.size() >= 2);
            assertEquals(1L, heartbeats.get(0).getValue(),
                "the first refresh happens synchronously in start() so nothing is served from an empty view");
            assertEquals(2L, heartbeats.get(1).getValue(),
                "each scheduled refresh advances the value listeners use to tell one view from the next");
            List<RegistryCacheRefreshedEvent> refreshed = events.stream()
                .filter(RegistryCacheRefreshedEvent.class::isInstance)
                .map(RegistryCacheRefreshedEvent.class::cast)
                .toList();
            assertEquals(heartbeats.size(), refreshed.size(), "both events describe the same refresh");
            assertSame(client.cache(), refreshed.get(0).getCache());
        }

        @Test
        @DisplayName("Then a failing fetch keeps the last known view and logs the consecutive failure count")
        void thenAFailingFetchKeepsTheLastKnownView() {
            config.setRegisterWithEureka(false);
            config.setRegistryFetchIntervalSeconds(1);
            client = new RegistryClient(transport);
            client.cache().replace(new Applications(List.of(
                new Application("GATEWAY", List.of(instance("gateway:10010", "GATEWAY", InstanceStatus.UP)))),
                4L, "UP_1_"));
            transport.fetchRejected = true;

            RegistryClientLifecycle lifecycle = lifecycle(null);
            lifecycle.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(() ->
                    logged(Level.DEBUG, "Registry fetch failed (2 in a row)"));
            } finally {
                lifecycle.stop();
            }

            assertEquals(1, client.cache().instances("gateway").size(),
                "a registry that cannot be reached is not an empty registry: the routing view must survive");
            assertTrue(logged(Level.DEBUG, "still serving the last known view"),
                "the failure has to be recorded somewhere, or a stale routing view looks healthy");
        }

        @Test
        @DisplayName("Then a runtime failure in a scheduled refresh is logged and the schedule survives")
        void thenARuntimeFailureInTheRefreshIsSurvived() {
            config.setRegisterWithEureka(false);
            config.setRegistryFetchIntervalSeconds(1);
            client = new RegistryClient(transport);

            RegistryClientLifecycle lifecycle = lifecycle(null);
            lifecycle.start();
            transport.nextFetchError = new IllegalStateException("fetch exploded");
            try {
                await().atMost(Duration.ofSeconds(10)).until(() ->
                    logged(Level.DEBUG, "Registry refresh failed") && heartbeatEvents().size() >= 2);
            } finally {
                lifecycle.stop();
            }

            ILoggingEvent failure = logEvent("Registry refresh failed");
            assertNotNull(failure.getThrowableProxy());
            assertEquals("fetch exploded", failure.getThrowableProxy().getMessage());
            assertEquals(2L, heartbeatEvents().get(1).getValue(),
                "the next scheduled refresh ran and published, so the schedule survived the exception");
        }

    }

    /** Records what the lifecycle asked of the registry. */
    @Test
    @DisplayName("the lease is renewed on the interval the lease is measured against")
    void heartbeatsFollowTheLeaseRenewalInterval() {
        // The API Catalog's docker configuration is the case that matters: a six second lease, renewed every
        // second. Pacing the heartbeat by instanceInfoReplicationIntervalSeconds - thirty seconds there - left the
        // Catalog registered, evicted six seconds later, and unheard from until the next replication tick. It was
        // the only service in the whole deployment that never appeared in the registry, and every integration test
        // job failed its startup check on it.
        instanceConfig.setLeaseRenewalIntervalInSeconds(1);
        config.setInstanceInfoReplicationIntervalSeconds(3600);
        config.setRegistryFetchIntervalSeconds(3600);

        var lifecycle = lifecycle(null);
        lifecycle.start();
        try {
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                synchronized (transport.renewals) {
                    return transport.renewals.size() >= 2;
                }
            });
        } finally {
            lifecycle.stop();
        }

        assertTrue(transport.renewals.size() >= 2,
            "a lease that expires in a second has to be renewed well inside instanceInfoReplicationIntervalSeconds");
    }

    private static boolean consume(AtomicInteger remaining) {
        while (true) {
            int current = remaining.get();
            if (current <= 0) {
                return false;
            }
            if (remaining.compareAndSet(current, current - 1)) {
                return true;
            }
        }
    }

    private static class RecordingTransport implements RegistryTransport {

        private final List<ServiceInstance> registrations = new CopyOnWriteArrayList<>();
        private final List<InstanceStatus> registrationAttempts = new CopyOnWriteArrayList<>();
        private final List<InstanceStatus> statusUpdates = new CopyOnWriteArrayList<>();
        private final List<Long> renewals = new CopyOnWriteArrayList<>();
        private final List<String> cancellations = new CopyOnWriteArrayList<>();
        private final AtomicInteger fullFetches = new AtomicInteger();
        private final AtomicInteger deltaFetches = new AtomicInteger();
        private final AtomicInteger successfulRenewals = new AtomicInteger();
        private final AtomicInteger renewalFailuresRemaining = new AtomicInteger();
        private volatile boolean rejectRegistration;
        private volatile InstanceStatus rejectRegistrationWithStatus;
        private volatile boolean renewRejected;
        private volatile RuntimeException nextRenewalError;
        private volatile boolean fetchRejected;
        private volatile RuntimeException nextFetchError;

        @Override
        public Applications fetchApplications() throws RegistryTransportException {
            fullFetches.incrementAndGet();
            if (fetchRejected) {
                throw new RegistryTransportException("the registry is unavailable");
            }
            RuntimeException error = nextFetchError;
            if (error != null) {
                nextFetchError = null;
                throw error;
            }
            return new Applications(List.of(), 1L, Applications.computeHashCode(List.of()));
        }

        @Override
        public Applications fetchDelta() {
            deltaFetches.incrementAndGet();
            // Null means "no delta support", which sends the client to a full fetch - the same path the
            // in-JVM transport takes.
            return null;
        }

        @Override
        public void register(ServiceInstance instance) throws RegistryTransportException {
            registrationAttempts.add(instance.status());
            if (rejectRegistration || instance.status() == rejectRegistrationWithStatus) {
                throw new RegistryTransportException("the registry rejected " + instance.status());
            }
            registrations.add(instance);
        }

        @Override
        public boolean renew(String appName, String instanceId) throws RegistryTransportException {
            synchronized (renewals) {
                renewals.add(System.currentTimeMillis());
            }
            if (consume(renewalFailuresRemaining)) {
                throw new RegistryTransportException("the registry rejected the lease renewal");
            }
            RuntimeException error = nextRenewalError;
            if (error != null) {
                nextRenewalError = null;
                throw error;
            }
            if (renewRejected) {
                return false;
            }
            successfulRenewals.incrementAndGet();
            return true;
        }

        @Override
        public void cancel(String appName, String instanceId) {
            cancellations.add(appName + "/" + instanceId);
        }

        @Override
        public void updateStatus(String appName, String instanceId, InstanceStatus status) {
            statusUpdates.add(status);
        }

    }

}
