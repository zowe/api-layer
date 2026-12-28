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
import org.springframework.boot.health.actuate.endpoint.StatusAggregator;
import org.springframework.boot.health.contributor.CompositeHealthContributor;
import org.springframework.boot.health.contributor.CompositeReactiveHealthContributor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.ReactiveHealthContributor;
import org.springframework.boot.health.contributor.ReactiveHealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.zowe.apiml.registry.model.InstanceStatus;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Translates Spring Boot's aggregated health into the status this service is registered under.
 * <p>
 * The translation is what makes {@code apiml.registry.client.healthcheck.enabled} work: a service that is running
 * but unhealthy must be registered {@code DOWN} so it leaves the routing table. Every contributor shape Spring
 * Boot's health endpoint supports - plain, composite, reactive, reactive composite - has to be understood, and a
 * non-UP aggregate has to say which contributor decided it.
 */
class HealthStatusSourceTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(HealthStatusSource.class);
    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();

    @BeforeEach
    void attachLogCapture() {
        logAppender.list = new CopyOnWriteArrayList<>();
        logAppender.start();
        logger.addAppender(logAppender);
    }

    @AfterEach
    void detachLogCapture() {
        logger.detachAppender(logAppender);
        logAppender.stop();
    }

    private static HealthStatusSource source(Map<String, HealthContributor> blocking,
                                             Map<String, ReactiveHealthContributor> reactive) {
        return new HealthStatusSource(StatusAggregator.getDefault(), blocking, reactive);
    }

    private static HealthIndicator indicator(Status status) {
        return () -> Health.status(status).build();
    }

    private static ReactiveHealthIndicator reactiveIndicator(Status status) {
        return () -> Mono.just(Health.status(status).build());
    }

    private List<String> warnings() {
        return logAppender.list.stream()
            .filter(event -> event.getLevel() == Level.WARN)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }

    @Nested
    class GivenPlainHealthIndicators {

        @Test
        @DisplayName("an UP contributor registers the service UP without warning")
        void thenHealthyContributorsReportUp() {
            HealthStatusSource source = source(
                Map.<String, HealthContributor>of("db", indicator(Status.UP), "diskSpace", indicator(Status.UP)),
                Map.of());

            assertEquals(InstanceStatus.UP, source.currentStatus());
            assertEquals(List.of(), warnings(), "a healthy service must not log a warning on every heartbeat");
        }

        @Test
        @DisplayName("the worst contributor decides, and the warning names every contributor")
        void thenTheWorstContributorDecides() {
            HealthStatusSource source = source(
                Map.<String, HealthContributor>of("db", indicator(Status.UP), "diskSpace", indicator(Status.DOWN)),
                Map.of());

            assertEquals(InstanceStatus.DOWN, source.currentStatus());
            List<String> logged = warnings();
            assertEquals(1, logged.size());
            assertTrue(logged.get(0).contains("Aggregate health is DOWN"), logged.get(0));
            assertTrue(logged.get(0).contains("the registered status is DOWN"), logged.get(0));
            assertTrue(logged.get(0).contains("db=UP"), logged.get(0));
            assertTrue(logged.get(0).contains("diskSpace=DOWN"), logged.get(0));
        }

        @Test
        @DisplayName("no contributors at all aggregate to UNKNOWN and say so")
        void thenNoContributorsReportUnknown() {
            HealthStatusSource source = source(Map.of(), Map.of());

            assertEquals(InstanceStatus.UNKNOWN, source.currentStatus());
            List<String> logged = warnings();
            assertEquals(1, logged.size(), "an empty aggregate is not UP and has to say so");
            assertTrue(logged.get(0).contains("Contributors: {}"), logged.get(0));
        }

    }

    @Nested
    class GivenCompositeHealthContributors {

        @Test
        @DisplayName("children are flattened under their path, through nested composites as well")
        void thenChildrenAreFlattenedByPath() {
            HealthContributor system = CompositeHealthContributor.fromMap(Map.<String, HealthContributor>of(
                "cpu", indicator(Status.UP),
                "disk", indicator(Status.DOWN)));
            HealthContributor root = CompositeHealthContributor.fromMap(Map.<String, HealthContributor>of(
                "db", indicator(Status.UP),
                "system", system));

            HealthStatusSource source = source(Map.of("health", root), Map.of());

            assertEquals(InstanceStatus.DOWN, source.currentStatus());
            String warned = warnings().get(0);
            assertTrue(warned.contains("db=UP"), warned);
            assertTrue(warned.contains("health.system.cpu=UP"), warned);
            assertTrue(warned.contains("health.system.disk=DOWN"), warned);
        }

        @Test
        @DisplayName("a healthy composite registers the service UP")
        void thenAHealthyCompositeReportsUp() {
            HealthContributor root = CompositeHealthContributor.fromMap(Map.<String, HealthContributor>of(
                "db", indicator(Status.UP)));

            assertEquals(InstanceStatus.UP, source(Map.of("health", root), Map.of()).currentStatus());
            assertEquals(List.of(), warnings());
        }

    }

    @Nested
    class GivenReactiveHealthContributors {

        @Test
        @DisplayName("a reactive indicator is blocked and its status counted")
        void thenReactiveIndicatorsAreIncluded() {
            HealthStatusSource source = source(Map.of(), Map.<String, ReactiveHealthContributor>of(
                "ping", reactiveIndicator(Status.UP),
                "redis", reactiveIndicator(Status.DOWN)));

            assertEquals(InstanceStatus.DOWN, source.currentStatus());
            String warned = warnings().get(0);
            assertTrue(warned.contains("ping=UP"), warned);
            assertTrue(warned.contains("redis=DOWN"), warned);
        }

        @Test
        @DisplayName("a reactive composite is flattened under its path")
        void thenReactiveCompositesAreFlattened() {
            ReactiveHealthContributor nested = CompositeReactiveHealthContributor.fromMap(
                Map.<String, ReactiveHealthContributor>of("mail", reactiveIndicator(Status.DOWN)));
            ReactiveHealthContributor root = CompositeReactiveHealthContributor.fromMap(
                Map.<String, ReactiveHealthContributor>of("ping", reactiveIndicator(Status.UP), "branch", nested));

            HealthStatusSource source = source(Map.of(), Map.of("reactive", root));

            assertEquals(InstanceStatus.DOWN, source.currentStatus());
            String warned = warnings().get(0);
            assertTrue(warned.contains("reactive.ping=UP"), warned);
            assertTrue(warned.contains("reactive.branch.mail=DOWN"), warned);
        }

        @Test
        @DisplayName("a reactive contributor that completes empty contributes no status")
        void thenAnEmptyReactiveResultIsIgnored() {
            RecordingStatusAggregator aggregator = new RecordingStatusAggregator();
            ReactiveHealthIndicator optional = Mono::empty;
            HealthStatusSource source = new HealthStatusSource(aggregator, Map.of(),
                Map.<String, ReactiveHealthContributor>of("optional", optional, "ping", reactiveIndicator(Status.UP)));

            assertEquals(InstanceStatus.UP, source.currentStatus());
            assertEquals(List.of(Set.of(Status.UP)), aggregator.calls,
                "an empty result must not be recorded as an UNKNOWN contributor");
            assertEquals(List.of(), warnings());
        }

        @Test
        @DisplayName("with only an empty reactive result the aggregate is empty, so UNKNOWN")
        void thenOnlyAnEmptyReactiveResultAggregatesToUnknown() {
            RecordingStatusAggregator aggregator = new RecordingStatusAggregator();
            ReactiveHealthIndicator optional = Mono::empty;
            HealthStatusSource source = new HealthStatusSource(aggregator, Map.of(),
                Map.<String, ReactiveHealthContributor>of("optional", optional));

            assertEquals(InstanceStatus.UNKNOWN, source.currentStatus());
            assertEquals(List.of(Set.of()), aggregator.calls);
        }

    }

    @Nested
    class GivenTheStatusMapping {

        @Test
        @DisplayName("each Boot status maps to the registry status the integration tests expect")
        void thenEveryBootStatusHasARegistryCounterpart() {
            assertEquals(InstanceStatus.UP, HealthStatusSource.toInstanceStatus(Status.UP));
            assertEquals(InstanceStatus.DOWN, HealthStatusSource.toInstanceStatus(Status.DOWN));
            assertEquals(InstanceStatus.OUT_OF_SERVICE, HealthStatusSource.toInstanceStatus(Status.OUT_OF_SERVICE));
            assertEquals(InstanceStatus.UNKNOWN, HealthStatusSource.toInstanceStatus(Status.UNKNOWN));
        }

        @Test
        @DisplayName("a custom status maps to UNKNOWN and is still reported in the warning")
        void thenACustomStatusMapsToUnknown() {
            assertEquals(InstanceStatus.UNKNOWN, HealthStatusSource.toInstanceStatus(new Status("DEGRADED")));

            HealthStatusSource source = source(
                Map.<String, HealthContributor>of("db", indicator(new Status("DEGRADED"))), Map.of());

            assertEquals(InstanceStatus.UNKNOWN, source.currentStatus());
            assertTrue(warnings().get(0).contains("db=DEGRADED"), warnings().get(0));
        }

        @Test
        @DisplayName("out of service is reported as out of service, never as plain down")
        void thenOutOfServiceIsKeptDistinct() {
            HealthStatusSource source = source(
                Map.<String, HealthContributor>of("db", indicator(Status.OUT_OF_SERVICE)), Map.of());

            assertEquals(InstanceStatus.OUT_OF_SERVICE, source.currentStatus());
            assertTrue(warnings().get(0).contains("Aggregate health is OUT_OF_SERVICE"), warnings().get(0));
        }

    }

    /** Records the statuses the aggregate was computed from, so the test can see what each contributor added. */
    private static final class RecordingStatusAggregator implements StatusAggregator {

        private final List<Set<Status>> calls = new ArrayList<>();

        @Override
        public Status getAggregateStatus(Set<Status> statuses) {
            calls.add(Set.copyOf(statuses));
            return StatusAggregator.getDefault().getAggregateStatus(statuses);
        }

    }

}
