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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.actuate.endpoint.StatusAggregator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.ReactiveHealthIndicator;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.cloud.commons.util.InetUtilsProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.registry.SelfRegistration;
import org.zowe.apiml.registry.client.HttpRegistryTransport;
import org.zowe.apiml.registry.client.RegistryClient;
import org.zowe.apiml.registry.client.RegistryTransport;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wiring of the registry client's own registration, transport and health source.
 * <p>
 * What matters beyond the beans existing: the registration an application publishes comes from the configured
 * instance properties and the port it listens on, a service that cannot reach a Discovery Service fails at
 * start-up rather than silently never registering, and the health source sees every contributor the application
 * declares - blocking and reactive alike.
 */
class RegistryClientAutoConfigurationTest {

    private static final String DISCOVERY_URL = "https://localhost:10011/eureka/";

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RegistryClientAutoConfiguration.class))
            .withPropertyValues(
                "spring.application.name=gateway",
                "apiml.registry.client.serviceUrl.defaultZone=" + DISCOVERY_URL,
                "apiml.registry.instance.hostname=localhost");
    }

    private static ApplicationContextRunner healthCheckRunner() {
        return runner()
            .withPropertyValues("apiml.registry.client.healthcheck.enabled=true")
            .withBean(StatusAggregator.class, StatusAggregator::getDefault);
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    @Nested
    class GivenSelfRegistration {

        @Test
        @DisplayName("Then it reports the identity of the instance the autoconfiguration built")
        void thenItReportsTheBuiltInstanceIdentity() {
            runner().withPropertyValues("server.port=10010").run(context -> {
                assertThat(context).hasNotFailed();
                SelfRegistration registration = context.getBean(SelfRegistration.class);
                ServiceInstance self = context.getBean("selfServiceInstance", ServiceInstance.class);

                assertEquals("gateway", registration.serviceId());
                assertEquals("localhost:gateway:10010", registration.instanceId());
                assertEquals(self.instanceId(), registration.instanceId());
                assertEquals(self.serviceId(), registration.serviceId());
            });
        }

        @Test
        @DisplayName("Then the listening port is advertised, including on the secure port when TLS is on")
        void thenTheListeningPortIsAdvertised() {
            runner().withPropertyValues(
                "server.port=19999",
                "apiml.registry.instance.secure-port-enabled=true").run(context -> {
                    assertThat(context).hasNotFailed();
                    ServiceInstance self = context.getBean("selfServiceInstance", ServiceInstance.class);

                    assertEquals(19999, self.securePort().port());
                    assertTrue(self.securePort().enabled());
                    assertEquals(19999, self.port().port());
                });
        }

        @Test
        @DisplayName("Then without an InetUtils bean the autoconfiguration resolves the host itself")
        void thenTheHostIsResolvedWithoutAnInetUtilsBean() {
            new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(RegistryClientAutoConfiguration.class))
                .withPropertyValues(
                    "spring.application.name=probe",
                    "apiml.registry.client.serviceUrl.defaultZone=" + DISCOVERY_URL,
                    "apiml.registry.instance.ipAddress=127.0.0.1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ServiceInstance self = context.getBean("selfServiceInstance", ServiceInstance.class);
                    String expectedHost = new InetUtils(new InetUtilsProperties())
                        .findFirstNonLoopbackHostInfo().getHostname();

                    assertEquals(expectedHost, self.hostName(),
                        "a service that configures no hostname must still register a resolvable one");
                    assertEquals("127.0.0.1", self.ipAddr(), "a configured address must not be overwritten");
                    assertEquals("probe", self.serviceId());
                });
        }

    }

    @Nested
    class GivenClientConfiguration {

        @Test
        void discoveryCredentialsFromStartScriptTakePrecedenceOverServiceFallbacks() {
            runner().withPropertyValues(
                "apiml.security.ssl.verifySslCertificatesOfServices=false",
                "apiml.discovery.userid=custom",
                "apiml.discovery.password=secret",
                "apiml.service.discoveryServiceUserid=legacy",
                "apiml.service.discoveryServicePassword=old").run(context -> {
                    var credentials = context.getBean(HttpRegistryTransport.Credentials.class);
                    assertEquals("custom", credentials.userid());
                    assertEquals("secret", credentials.password());
                });
        }

        @Test
        void serviceFallbacksApplyWhenThePrimaryClientIsInactive() {
            runner().withPropertyValues(
                "apiml.registry.client.registerWithEureka=false",
                "apiml.registry.client.fetchRegistry=false",
                "apiml.security.ssl.verifySslCertificatesOfServices=false",
                "apiml.service.discoveryServiceUserid=legacy",
                "apiml.service.discoveryServicePassword=old").run(context -> {
                    var credentials = context.getBean(HttpRegistryTransport.Credentials.class);
                    assertEquals("legacy", credentials.userid());
                    assertEquals("old", credentials.password());
                });
        }

        @Test
        @DisplayName("Then configured credentials are not sent with certificate verification enabled (STRICT)")
        void thenNoCredentialsAreSentInStrictMode() {
            runner().withPropertyValues(
                "apiml.security.ssl.verifySslCertificatesOfServices=true",
                "apiml.discovery.userid=custom",
                "apiml.discovery.password=secret").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertSame(HttpRegistryTransport.Credentials.NONE,
                        context.getBean(HttpRegistryTransport.Credentials.class));
                    assertThat(authorizationHeaders(context)).containsOnlyNulls();
                });
        }

        @Test
        @DisplayName("Then configured credentials are not sent with non-strict verification either")
        void thenNoCredentialsAreSentInNonStrictMode() {
            runner().withPropertyValues(
                "apiml.security.ssl.verifySslCertificatesOfServices=true",
                "apiml.security.ssl.nonStrictVerifySslCertificatesOfServices=true",
                "apiml.discovery.userid=custom",
                "apiml.discovery.password=secret").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertSame(HttpRegistryTransport.Credentials.NONE,
                        context.getBean(HttpRegistryTransport.Credentials.class));
                    assertThat(authorizationHeaders(context)).containsOnlyNulls();
                });
        }

        @Test
        @DisplayName("Then the configured credentials are sent with certificate verification disabled")
        void thenConfiguredCredentialsAreSentInDisabledMode() {
            runner().withPropertyValues(
                "apiml.security.ssl.verifySslCertificatesOfServices=false",
                "apiml.discovery.userid=custom",
                "apiml.discovery.password=secret").run(context -> {
                    assertThat(context).hasNotFailed();
                    var credentials = context.getBean(HttpRegistryTransport.Credentials.class);
                    assertEquals("custom", credentials.userid());
                    assertEquals("secret", credentials.password());
                    assertThat(authorizationHeaders(context)).containsExactly("Basic "
                        + Base64.getEncoder().encodeToString("custom:secret".getBytes(StandardCharsets.UTF_8)));
                });
        }

        @Test
        @DisplayName("Then no default credentials are sent in disabled mode when none are configured")
        void thenNoDefaultCredentialsAreSentInDisabledMode() {
            runner().withPropertyValues("apiml.security.ssl.verifySslCertificatesOfServices=false").run(context -> {
                assertThat(context).hasNotFailed();
                assertSame(HttpRegistryTransport.Credentials.NONE,
                    context.getBean(HttpRegistryTransport.Credentials.class));
                assertThat(authorizationHeaders(context)).containsOnlyNulls();
            });
        }

        @Test
        @DisplayName("Then an empty credential pair is treated as unconfigured in disabled mode")
        void thenEmptyCredentialsAreNotSentInDisabledMode() {
            runner().withPropertyValues(
                "apiml.security.ssl.verifySslCertificatesOfServices=false",
                "apiml.discovery.userid=custom",
                "apiml.discovery.password=").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertSame(HttpRegistryTransport.Credentials.NONE,
                        context.getBean(HttpRegistryTransport.Credentials.class));
                    assertThat(authorizationHeaders(context)).containsOnlyNulls();
                });
        }

        @SuppressWarnings("unchecked")
        private static List<String> authorizationHeaders(ApplicationContext context) {
            var transport = (HttpRegistryTransport) context.getBean(RegistryTransport.class);
            return (List<String>) ReflectionTestUtils.invokeMethod(transport, "authorizationHeaders");
        }

        @Test
        @DisplayName("Then the transport is built for the configured Discovery Service")
        void thenTheTransportIsBuilt() {
            runner().run(context -> {
                assertThat(context).hasNotFailed();
                assertInstanceOf(HttpRegistryTransport.class, context.getBean(RegistryTransport.class));
                assertThat(context).hasSingleBean(RegistryClient.class);
                assertThat(context).hasSingleBean(RegistryClientLifecycle.class);
            });
        }

        @Test
        @DisplayName("Then a read-only client is built without a self instance when registration is off")
        void thenRegistrationOffBuildsAReadOnlyClient() {
            runner().withPropertyValues("apiml.registry.client.registerWithEureka=false").run(context -> {
                assertThat(context).hasNotFailed();
                RegistryClient client = context.getBean(RegistryClient.class);

                assertNull(client.self(), "a client that does not register has no instance of its own");
                assertFalse(client.register(), "registering has to be a no-op without a self instance");
            });
        }

        @Test
        @DisplayName("Then a client that neither registers nor fetches is not built at all")
        void thenNoClientIsBuiltWhenItDoesNothing() {
            runner().withPropertyValues(
                "apiml.registry.client.registerWithEureka=false",
                "apiml.registry.client.fetchRegistry=false").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(RegistryClient.class);
                    assertThat(context).doesNotHaveBean(RegistryClientLifecycle.class);
                });
        }

        @Test
        @DisplayName("Then a missing Discovery Service URL fails at start-up with an actionable message")
        void thenAMissingDiscoveryServiceUrlFailsFast() {
            new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(RegistryClientAutoConfiguration.class))
                .withPropertyValues("spring.application.name=gateway")
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable cause = rootCause(context.getStartupFailure());
                    assertInstanceOf(IllegalStateException.class, cause);
                    assertTrue(cause.getMessage().contains("apiml.registry.client.serviceUrl.defaultZone is not set"),
                        cause.getMessage());
                });
        }

    }

    @Nested
    class GivenHealthChecksAreEnabled {

        @Test
        @DisplayName("Then the health source is built from the application's blocking and reactive contributors")
        void thenTheHealthSourceUsesTheApplicationContributors() {
            AtomicBoolean blockingQueried = new AtomicBoolean();
            HealthIndicator database = () -> {
                blockingQueried.set(true);
                return Health.up().build();
            };
            ReactiveHealthIndicator ping = () -> Mono.just(Health.down().build());

            healthCheckRunner()
                .withBean("database", HealthIndicator.class, () -> database)
                .withBean("ping", ReactiveHealthIndicator.class, () -> ping)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    HealthStatusSource source = context.getBean(HealthStatusSource.class);

                    assertEquals(InstanceStatus.DOWN, source.currentStatus(),
                        "a healthy database and an unhealthy reactive contributor aggregate to DOWN");
                    assertTrue(blockingQueried.get(),
                        "blocking HealthIndicator beans have to be read too, not only the reactive ones");
                });
        }

        @Test
        @DisplayName("Then all healthy contributors register the service UP")
        void thenHealthyContributorsReportUp() {
            healthCheckRunner()
                .withBean("database", HealthIndicator.class, () -> () -> Health.up().build())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertEquals(InstanceStatus.UP, context.getBean(HealthStatusSource.class).currentStatus());
                });
        }

        @Test
        @DisplayName("Then the health source backs off when the application defines its own")
        void thenTheHealthSourceBacksOff() {
            HealthStatusSource own =
                new HealthStatusSource(StatusAggregator.getDefault(), Map.of(), Map.of());

            healthCheckRunner()
                .withBean(HealthStatusSource.class, () -> own)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertSame(own, context.getBean(HealthStatusSource.class));
                });
        }

        @Test
        @DisplayName("Then no health source exists unless health checks are switched on")
        void thenNoHealthSourceUnlessEnabled() {
            runner().run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean(HealthStatusSource.class);
            });
            runner().withPropertyValues("apiml.registry.client.healthcheck.enabled=false").run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean(HealthStatusSource.class);
            });
        }

    }

    @Test
    @DisplayName("The autoconfiguration is registered for discovery, health checks included")
    void theAutoConfigurationIsRegistered() throws IOException {
        ClassPathResource registrations = new ClassPathResource(
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports");

        assertTrue(registrations.exists(), "the module has to declare its autoconfiguration to Spring Boot");
        String content = new String(registrations.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(content.lines().anyMatch(line -> line.trim().equals(RegistryClientAutoConfiguration.class.getName())),
            content);
    }

}
