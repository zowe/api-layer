/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.gateway.filters.IdleBucketEviction;
import org.zowe.apiml.gateway.filters.InMemoryRateLimiter;
import org.zowe.apiml.gateway.filters.InMemoryRateLimiterFilterFactory;
import org.zowe.apiml.gateway.filters.KeyResolver;
import org.zowe.apiml.gateway.filters.RateLimitConfiguration;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.routing.RoutedService;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.APPLY_RATE_LIMITER_FILTER;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.RATE_LIMITER_CAPACITY;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.RATE_LIMITER_REFILL_DURATION;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.RATE_LIMITER_TOKENS;

/**
 * Acceptance tests of the per-service rate limiting of the Gateway.
 * <p>
 * The tests drive the real {@link RouteLocator} and {@link InMemoryRateLimiterFilterFactory} with
 * the gateway defaults 5/5/1 and verify that every service keeps its own configuration and its own
 * allowance for the same caller.
 */
class RateLimiterServiceIsolationTest {

    private static final String CALLER = "callerCookie";
    private static final String ANOTHER_CALLER = "anotherCallerCookie";

    private static final String SERVICE_A = "serviceA";
    private static final String SERVICE_B = "serviceB";
    private static final String SERVICE_C = "serviceC";
    private static final String SERVICE_D = "serviceD";
    private static final String SERVICE_E = "serviceE";
    private static final String ROUTE = "route";

    private Harness gateway;

    @BeforeEach
    void setUp() {
        gateway = new Harness(List.of(SERVICE_A, SERVICE_C));
    }

    @Test
    void givenServicesEnabledInDifferentWays_whenTheyAreConfigured_thenEachUsesItsOwnEffectiveConfiguration() {
        gateway.enable(SERVICE_A, Map.of());
        gateway.enable(SERVICE_B, Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "50",
            RATE_LIMITER_TOKENS, "50",
            RATE_LIMITER_REFILL_DURATION, "2"
        ));
        gateway.enable(SERVICE_C, Map.of());
        gateway.enable(SERVICE_D, Map.of(APPLY_RATE_LIMITER_FILTER, "true"));
        gateway.enable(SERVICE_E, Map.of(APPLY_RATE_LIMITER_FILTER, "true", RATE_LIMITER_CAPACITY, "10"));

        assertConfiguration(SERVICE_A, 5, 5, 1);
        assertConfiguration(SERVICE_B, 50, 50, 2);
        assertConfiguration(SERVICE_C, 5, 5, 1);
        assertConfiguration(SERVICE_D, 5, 5, 1);
        assertConfiguration(SERVICE_E, 10, 5, 1);

        gateway.assertAllowance(SERVICE_A, CALLER, 5);
        gateway.assertAllowance(SERVICE_B, CALLER, 50);
        gateway.assertAllowance(SERVICE_C, CALLER, 5);
        gateway.assertAllowance(SERVICE_D, CALLER, 5);
        gateway.assertAllowance(SERVICE_E, CALLER, 10);
    }

    @Test
    void givenConfiguredServices_whenTheSameCallerExhaustsOneOfThem_thenTheOthersKeepTheirAllowance() {
        gateway.enableAll();

        assertTrue(gateway.exhaustAllowance(SERVICE_A, CALLER), "The allowance of service A should be exhausted");

        assertTrue(gateway.isAllowed(SERVICE_B, CALLER), "Service B has its own allowance of the same caller");
        assertTrue(gateway.isAllowed(SERVICE_C, CALLER), "Service C has its own allowance of the same caller");
        assertTrue(gateway.isAllowed(SERVICE_D, CALLER), "Service D has its own allowance of the same caller");
        assertTrue(gateway.isAllowed(SERVICE_E, CALLER), "Service E has its own allowance of the same caller");
        assertFalse(gateway.isAllowed(SERVICE_A, CALLER), "Service A keeps rejecting the caller");
    }

    @Test
    void givenServicesWithActiveAndIdleCallers_whenIdleBucketsAreReclaimed_thenTheActiveAllowancesAreUnchanged() {
        gateway.enable(SERVICE_A, Map.of());
        gateway.enable(SERVICE_C, Map.of());
        assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        assertTrue(gateway.isAllowed(SERVICE_A, ANOTHER_CALLER));
        assertTrue(gateway.isAllowed(SERVICE_C, CALLER));

        gateway.advance(Duration.ofMinutes(30));
        assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        gateway.advance(Duration.ofMinutes(40));

        assertEquals(2, gateway.evictIdleBuckets(),
            "Only the idle bucket of the other caller and the idle bucket of the other service are reclaimed; the caller active on service A keeps its bucket");
        gateway.assertAllowance(SERVICE_A, CALLER, 5);
        gateway.assertAllowance(SERVICE_A, ANOTHER_CALLER, 5);
        gateway.assertAllowance(SERVICE_C, CALLER, 5);
    }

    @Test
    void givenSeveralRoutesOfOneService_whenTheCallerUsesThem_thenTheAllowanceIsShared() {
        gateway.enable(SERVICE_A, Map.of(), "routeOne", "routeTwo");

        for (int request = 1; request <= 3; request++) {
            assertTrue(gateway.request(SERVICE_A, "routeOne", CALLER));
        }
        for (int request = 1; request <= 2; request++) {
            assertTrue(gateway.request(SERVICE_A, "routeTwo", CALLER));
        }

        assertFalse(gateway.request(SERVICE_A, "routeOne", CALLER), "Routes of one service share the allowance");
        assertFalse(gateway.request(SERVICE_A, "routeTwo", CALLER), "Routes of one service share the allowance");
    }

    @Test
    void givenConfiguredServices_whenTheCallerExhaustsThemInReverseOrder_thenEachKeepsItsOwnAllowance() {
        gateway.enableAll();

        gateway.assertAllowance(SERVICE_E, CALLER, 10);
        gateway.assertAllowance(SERVICE_D, CALLER, 5);
        gateway.assertAllowance(SERVICE_C, CALLER, 5);
        gateway.assertAllowance(SERVICE_B, CALLER, 50);
        gateway.assertAllowance(SERVICE_A, CALLER, 5);
    }

    @Test
    void givenServiceWithSeveralBackendInstances_whenTheCallerUsesThem_thenTheAllowanceIsShared() {
        gateway.enableInstance(SERVICE_A, "instanceOne", "routeOne");
        gateway.enableInstance(SERVICE_A, "instanceTwo", "routeTwo");

        for (int request = 1; request <= 3; request++) {
            assertTrue(gateway.request(SERVICE_A, "routeOne", CALLER));
        }
        for (int request = 1; request <= 2; request++) {
            assertTrue(gateway.request(SERVICE_A, "routeTwo", CALLER));
        }

        assertFalse(gateway.request(SERVICE_A, "routeOne", CALLER), "Instances of one service share the allowance");
        assertFalse(gateway.request(SERVICE_A, "routeTwo", CALLER), "Instances of one service share the allowance");
    }

    @Test
    void givenPartiallyConsumedAllowances_whenAllUnchangedRoutesAreRebuilt_thenNoServiceLosesItsState() {
        gateway.enableAll();
        for (int request = 1; request <= 3; request++) {
            assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        }

        gateway.rebuildAll();

        assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        assertFalse(gateway.isAllowed(SERVICE_A, CALLER), "Rebuilding all routes must not reset the bucket of service A");
        assertConfiguration(SERVICE_B, 50, 50, 2);
        assertConfiguration(SERVICE_E, 10, 5, 1);
        gateway.assertAllowance(SERVICE_B, CALLER, 50);
    }

    @Test
    void givenService_whenDifferentCallersUseIt_thenTheirAllowancesAreIndependent() {
        gateway.enable(SERVICE_A, Map.of());

        gateway.assertAllowance(SERVICE_A, CALLER, 5);
        gateway.assertAllowance(SERVICE_A, ANOTHER_CALLER, 5);
    }

    @Test
    void givenExhaustedServices_whenTheirRefillIntervalElapses_thenEachRefillsByItsOwnConfiguration() {
        gateway.enable(SERVICE_A, Map.of());
        gateway.enable(SERVICE_B, Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "3",
            RATE_LIMITER_TOKENS, "2",
            RATE_LIMITER_REFILL_DURATION, "2"
        ));
        assertTrue(gateway.exhaustAllowance(SERVICE_A, CALLER));
        assertTrue(gateway.exhaustAllowance(SERVICE_B, CALLER));

        gateway.advance(Duration.ofMinutes(1));

        gateway.assertAllowance(SERVICE_A, CALLER, 5);
        assertFalse(gateway.isAllowed(SERVICE_B, CALLER), "Nothing should be refilled before the interval of service B");

        gateway.advance(Duration.ofMinutes(1));

        gateway.assertAllowance(SERVICE_B, CALLER, 2);
    }

    @Test
    void givenReversedConstructionOrder_whenServicesAreConfigured_thenTheEffectiveConfigurationIsTheSame() {
        gateway.enableAll();

        Harness reversed = new Harness(List.of(SERVICE_A, SERVICE_C));
        reversed.enable(SERVICE_E, Map.of(APPLY_RATE_LIMITER_FILTER, "true", RATE_LIMITER_CAPACITY, "10"));
        reversed.enable(SERVICE_D, Map.of(APPLY_RATE_LIMITER_FILTER, "true"));
        reversed.enable(SERVICE_C, Map.of());
        reversed.enable(SERVICE_B, Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "50",
            RATE_LIMITER_TOKENS, "50",
            RATE_LIMITER_REFILL_DURATION, "2"
        ));
        reversed.enable(SERVICE_A, Map.of());

        for (String serviceId : List.of(SERVICE_A, SERVICE_B, SERVICE_C, SERVICE_D, SERVICE_E)) {
            assertEquals(gateway.configuration(serviceId), reversed.configuration(serviceId), "Configuration of " + serviceId);
        }
    }

    @Test
    void givenRequestInProgress_whenUnchangedRoutesAreRebuilt_thenBucketsArePreserved() {
        gateway.enable(SERVICE_A, Map.of());
        for (int request = 1; request <= 3; request++) {
            assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        }

        gateway.rebuildRoutes(SERVICE_A, Map.of());

        assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        assertTrue(gateway.isAllowed(SERVICE_A, CALLER));
        assertFalse(gateway.isAllowed(SERVICE_A, CALLER), "Rebuilding an unchanged route must not reset the bucket");
    }

    @Test
    void givenInstancesOfOneServiceWithDifferentSettings_whenTheRouteIsRefreshedInAnyOrder_thenEveryInstanceSharesTheResolvedSettings() {
        ServiceInstance oldInstance = gateway.instance(SERVICE_B, "serviceB:instance:1", Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "5"
        ));
        ServiceInstance newInstance = gateway.instance(SERVICE_B, "serviceB:instance:2", Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "10"
        ));

        List<Map<String, String>> forward = gateway.rebuildSnapshot(SERVICE_B, ROUTE, oldInstance, newInstance);
        List<Map<String, String>> reversed = gateway.rebuildSnapshot(SERVICE_B, ROUTE, newInstance, oldInstance);

        assertEquals(forward.get(0), forward.get(1), "Instances of one service must share the resolved filter arguments");
        assertEquals(forward, reversed, "The discovery order must not change the resolved settings");
        assertConfiguration(SERVICE_B, 5, 5, 1);
        gateway.assertAllowance(SERVICE_B, CALLER, 5);
    }

    @Test
    void givenCallerConsumedPartOfTheAllowance_whenRoutesAreRefreshedDuringRollingUpdate_thenTheBucketIsPreserved() {
        ServiceInstance oldInstance = gateway.instance(SERVICE_A, "serviceA:instance:1", Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "5"
        ));
        ServiceInstance newInstance = gateway.instance(SERVICE_A, "serviceA:instance:2", Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "10"
        ));

        gateway.rebuildSnapshot(SERVICE_A, ROUTE, oldInstance, newInstance);
        for (int request = 1; request <= 3; request++) {
            assertTrue(gateway.request(SERVICE_A, ROUTE, CALLER));
        }

        gateway.rebuildSnapshot(SERVICE_A, ROUTE, newInstance, oldInstance);
        gateway.rebuildSnapshot(SERVICE_A, ROUTE, oldInstance, newInstance);
        gateway.rebuildSnapshot(SERVICE_A, ROUTE, newInstance, oldInstance);

        assertTrue(gateway.request(SERVICE_A, ROUTE, CALLER));
        assertTrue(gateway.request(SERVICE_A, ROUTE, CALLER));
        assertFalse(gateway.request(SERVICE_A, ROUTE, CALLER), "Refreshing routes during a rolling update must not reset the bucket");
        assertConfiguration(SERVICE_A, 5, 5, 1);
    }

    @Test
    void givenRollingUpdateIsCompleted_whenTheOldInstanceIsGone_thenTheServiceUsesTheSettingsOfTheRemainingInstance() {
        ServiceInstance oldInstance = gateway.instance(SERVICE_A, "serviceA:instance:1", Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "5"
        ));
        ServiceInstance newInstance = gateway.instance(SERVICE_A, "serviceA:instance:2", Map.of(
            APPLY_RATE_LIMITER_FILTER, "true",
            RATE_LIMITER_CAPACITY, "10"
        ));
        gateway.rebuildSnapshot(SERVICE_A, ROUTE, oldInstance, newInstance);
        assertConfiguration(SERVICE_A, 5, 5, 1);

        gateway.rebuildSnapshot(SERVICE_A, ROUTE, newInstance);

        assertConfiguration(SERVICE_A, 10, 5, 1);
        gateway.assertAllowance(SERVICE_A, CALLER, 10);
    }

    @Test
    void givenOnlyOneInstanceEnablesTheRateLimiter_whenTheServiceRoutesAreRefreshed_thenAllRoutesAreLimited() {
        ServiceInstance enabled = gateway.instance(SERVICE_B, "serviceB:instance:1", Map.of(APPLY_RATE_LIMITER_FILTER, "true"));
        ServiceInstance plain = gateway.instance(SERVICE_B, "serviceB:instance:2", Map.of());

        List<Map<String, String>> plainFirst = gateway.rebuildSnapshot(SERVICE_B, ROUTE, plain, enabled);
        List<Map<String, String>> enabledFirst = gateway.rebuildSnapshot(SERVICE_B, ROUTE, enabled, plain);

        assertEquals(plainFirst.get(0), plainFirst.get(1), "Every route of the service must carry the resolved filter arguments");
        assertEquals(plainFirst, enabledFirst);
        assertEquals("serviceB", plainFirst.get(0).get("serviceId"));
        assertConfiguration(SERVICE_B, 5, 5, 1);
    }

    private void assertConfiguration(String serviceId, int capacity, int tokens, int refillDuration) {
        assertEquals(new RateLimitConfiguration(capacity, tokens, refillDuration), gateway.configuration(serviceId), "Configuration of " + serviceId);
    }

    /**
     * Gateway with the real routing, filtering and limiting components.
     */
    private static final class Harness {

        private final ManualTimeMeter timeMeter = new ManualTimeMeter();
        private final InMemoryRateLimiter rateLimiter = new InMemoryRateLimiter();
        private final Map<String, ServiceInstance> instances = new HashMap<>();
        private final Map<String, GatewayFilter> filters = new HashMap<>();
        private final Map<String, Map<String, String>> metadataByService = new HashMap<>();
        private final Map<String, List<String>> routesByService = new HashMap<>();
        private final InMemoryRateLimiterFilterFactory filterFactory;
        private final RouteLocator routeLocator;

        private Harness(List<String> servicesToLimit) {
            ReflectionTestUtils.setField(rateLimiter, "capacity", 5);
            ReflectionTestUtils.setField(rateLimiter, "tokens", 5);
            ReflectionTestUtils.setField(rateLimiter, "refillDuration", 1);
            ReflectionTestUtils.setField(rateLimiter, "timeMeter", timeMeter);

            KeyResolver keyResolver = mock(KeyResolver.class);
            when(keyResolver.resolve(any())).thenAnswer(invocation -> {
                ServerWebExchange exchange = invocation.getArgument(0);
                return Mono.just(Optional.ofNullable(exchange.getRequest().getHeaders().getFirst("X-Caller")).orElse(""));
            });

            MessageService messageService = mock(MessageService.class);
            Message message = mock(Message.class);
            when(message.mapToView()).thenReturn(new ApiMessageView());
            when(messageService.createMessage(anyString(), any(), any(), any(), any(), any())).thenReturn(message);

            filterFactory = new InMemoryRateLimiterFilterFactory(rateLimiter, keyResolver, new ObjectMapper(), messageService);

            routeLocator = new RouteLocator(
                mock(ReactiveDiscoveryClient.class),
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList()
            );
            routeLocator.otelDisabled = true;
            routeLocator.servicesToLimitRequestRateProperty = servicesToLimit;
            routeLocator.servicesToDisableRetryProperty = Collections.emptyList();
            routeLocator.afterPropertiesSet();
        }

        private void enableAll() {
            enable(SERVICE_A, Map.of());
            enable(SERVICE_B, Map.of(
                APPLY_RATE_LIMITER_FILTER, "true",
                RATE_LIMITER_CAPACITY, "50",
                RATE_LIMITER_TOKENS, "50",
                RATE_LIMITER_REFILL_DURATION, "2"
            ));
            enable(SERVICE_C, Map.of());
            enable(SERVICE_D, Map.of(APPLY_RATE_LIMITER_FILTER, "true"));
            enable(SERVICE_E, Map.of(APPLY_RATE_LIMITER_FILTER, "true", RATE_LIMITER_CAPACITY, "10"));
        }

        private void enable(String serviceId, Map<String, String> metadata, String... gatewayUrls) {
            List<String> urls = (gatewayUrls.length == 0) ? List.of(ROUTE) : List.of(gatewayUrls);
            metadataByService.put(serviceId, metadata);
            routesByService.put(serviceId, urls);
            instances.put(serviceId, serviceInstance(serviceId, metadata));
            rebuildRoutes(serviceId, metadata, urls.toArray(new String[0]));
        }

        private void enableInstance(String serviceId, String instanceId, String... gatewayUrls) {
            ServiceInstance instance = serviceInstance(serviceId, instanceId, metadataByService.getOrDefault(serviceId, Map.of()));
            rebuildRoutes(instance, gatewayUrls);
        }

        private void rebuildAll() {
            metadataByService.forEach((serviceId, metadata) -> {
                ServiceInstance instance = instances.computeIfAbsent(serviceId, id -> serviceInstance(id, metadata));
                rebuildRoutes(instance, routesByService.get(serviceId).toArray(new String[0]));
            });
        }

        private void rebuildRoutes(String serviceId, Map<String, String> metadata, String... gatewayUrls) {
            ServiceInstance instance = instances.computeIfAbsent(serviceId, id -> serviceInstance(id, metadata));
            rebuildRoutes(instance, gatewayUrls);
        }

        private ServiceInstance instance(String serviceId, String instanceId, Map<String, String> metadata) {
            return serviceInstance(serviceId, instanceId, metadata);
        }

        /**
         * Rebuilds the routes of a service from one discovery snapshot, the way {@code getRouteDefinitions}
         * does: the rate limiter settings are resolved once for the service and used by every instance.
         *
         * @return rate limiter filter arguments applied for each instance of the snapshot
         */
        private List<Map<String, String>> rebuildSnapshot(String serviceId, String gatewayUrl, ServiceInstance... snapshot) {
            Optional<RouteLocator.RateLimiterSettings> settings = routeLocator.resolveRateLimiterSettings(serviceId, List.of(snapshot));
            List<Map<String, String>> arguments = new ArrayList<>();
            for (ServiceInstance instance : snapshot) {
                FilterDefinition definition = routeLocator
                    .getPostRoutingFilters(instance, new RoutedService("api/v1", gatewayUrl, "/" + gatewayUrl), settings)
                    .stream()
                    .filter(filter -> "InMemoryRateLimiterFilterFactory".equals(filter.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No rate limiter filter for service " + serviceId));
                arguments.add(new HashMap<>(definition.getArgs()));
                filters.put(key(serviceId, gatewayUrl), filterFactory.apply(toConfig(definition.getArgs())));
            }
            return arguments;
        }

        private void rebuildRoutes(ServiceInstance instance, String... gatewayUrls) {
            for (String gatewayUrl : gatewayUrls) {
                filters.put(key(instance.getServiceId(), gatewayUrl), createFilter(instance, gatewayUrl));
            }
        }

        private GatewayFilter createFilter(ServiceInstance instance, String gatewayUrl) {
            FilterDefinition definition = routeLocator
                .getPostRoutingFilters(instance, new RoutedService("api/v1", gatewayUrl, "/" + gatewayUrl))
                .stream()
                .filter(filter -> "InMemoryRateLimiterFilterFactory".equals(filter.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No rate limiter filter for service " + instance.getServiceId()));

            return filterFactory.apply(toConfig(definition.getArgs()));
        }

        private static InMemoryRateLimiterFilterFactory.Config toConfig(Map<String, String> args) {
            InMemoryRateLimiterFilterFactory.Config config = new InMemoryRateLimiterFilterFactory.Config();
            config.setServiceId(args.get("serviceId"));
            config.setCapacity(intArg(args.get("capacity")));
            config.setTokens(intArg(args.get("tokens")));
            config.setRefillDuration(intArg(args.get("refillDuration")));
            return config;
        }

        private static ServiceInstance serviceInstance(String serviceId, Map<String, String> metadata) {
            return serviceInstance(serviceId, serviceId + ":instance:80", metadata);
        }

        private static ServiceInstance serviceInstance(String serviceId, String instanceId, Map<String, String> metadata) {
            ServiceInstance instance = mock(ServiceInstance.class);
            doReturn(serviceId).when(instance).getServiceId();
            doReturn(instanceId).when(instance).getInstanceId();
            doReturn(new HashMap<>(metadata)).when(instance).getMetadata();
            return instance;
        }

        private static String key(String serviceId, String gatewayUrl) {
            return serviceId + "@" + gatewayUrl;
        }

        private static int intArg(String value) {
            return ((value == null) || value.isBlank()) ? 0 : Integer.parseInt(value);
        }

        private boolean request(String serviceId, String gatewayUrl, String caller) {
            GatewayFilter filter = filters.get(key(serviceId, gatewayUrl));
            assertNotNull(filter, "Filter of service '" + serviceId + "' on route '" + gatewayUrl + "' is not registered");

            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/" + gatewayUrl + "/api/resource").header("X-Caller", caller).build()
            );
            GatewayFilterChain chain = mock(GatewayFilterChain.class);
            when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());

            filter.filter(exchange, chain).block();

            return exchange.getResponse().getStatusCode() != HttpStatus.TOO_MANY_REQUESTS;
        }

        private boolean isAllowed(String serviceId, String caller) {
            return request(serviceId, ROUTE, caller);
        }

        private void assertAllowance(String serviceId, String caller, int expectedAllowed) {
            for (int request = 1; request <= expectedAllowed; request++) {
                assertTrue(isAllowed(serviceId, caller),
                    "Request " + request + " of service '" + serviceId + "' should be allowed");
            }
            assertFalse(isAllowed(serviceId, caller),
                "Service '" + serviceId + "' should reject a request above the allowance of " + expectedAllowed);
        }

        /**
         * @return {@code true} when the allowance of the service was exhausted by the caller
         */
        private boolean exhaustAllowance(String serviceId, String caller) {
            int capacity = configuration(serviceId).capacity();
            for (int request = 1; request <= capacity; request++) {
                if (!isAllowed(serviceId, caller)) {
                    return true;
                }
            }
            return !isAllowed(serviceId, caller);
        }

        private RateLimitConfiguration configuration(String serviceId) {
            return rateLimiter.serviceConfiguration(serviceId);
        }

        private void advance(Duration duration) {
            timeMeter.advance(duration);
        }

        private int evictIdleBuckets() {
            return IdleBucketEviction.evictIdleBuckets(rateLimiter);
        }

    }

    private static final class ManualTimeMeter implements TimeMeter {

        private long nanos;

        @Override
        public long currentTimeNanos() {
            return nanos;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }

        private void advance(Duration duration) {
            nanos += duration.toNanos();
        }

    }

}
