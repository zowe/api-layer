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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.auth.Authentication;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.gateway.mcp.McpAuthenticationPolicy;
import org.zowe.apiml.gateway.mcp.McpLimitsProperties;
import org.zowe.apiml.gateway.mcp.McpWorkloadLimiter;
import org.zowe.apiml.gateway.service.routing.RouteDefinitionProducer;
import org.zowe.apiml.gateway.service.scheme.SchemeHandler;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.routing.RoutedService;
import reactor.core.publisher.Flux;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.*;

class RouteLocatorTest {

    private final ServiceInstance MOCK_SERVICE = createServiceInstance("mockService");

    private static final FilterDefinition[] COMMON_FILTERS = {
        new FilterDefinition(), new FilterDefinition()
    };
    private static final SchemeHandler[] SCHEME_HANDLER_FILTERS = {
        createSchemeHandler(AuthenticationScheme.BYPASS), createSchemeHandler(AuthenticationScheme.ZOWE_JWT)
    };
    private static final RouteDefinitionProducer[] PRODUCERS = {
        createRouteDefinitionProducer(5, "id5"),
        createRouteDefinitionProducer(0, "id0"),
        createRouteDefinitionProducer(10, "id10")
    };

    private static final McpAuthenticationPolicy MCP_AUTHENTICATION_POLICY =
        new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), new McpFeatureProperties(true));
    private static final McpWorkloadLimiter MCP_WORKLOAD_LIMITER =
        new McpWorkloadLimiter(McpLimitsProperties.defaults(), new YamlMessageService("/gateway-log-messages.yml"));

    private McpAuthenticationPolicy mcpAuthenticationPolicy;

    private ReactiveDiscoveryClient discoveryClient = mock(ReactiveDiscoveryClient.class);

    private RouteLocator routeLocator;

    @BeforeEach
    void init() {
        mcpAuthenticationPolicy = new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), new McpFeatureProperties(true));
        routeLocator = spy(new RouteLocator(
            discoveryClient,
            Arrays.asList(COMMON_FILTERS),
            Arrays.asList(COMMON_FILTERS),
            Arrays.asList(PRODUCERS),
            Arrays.asList(SCHEME_HANDLER_FILTERS),
            mcpAuthenticationPolicy,
            MCP_WORKLOAD_LIMITER
        ));
        routeLocator.otelDisabled = true;
        routeLocator.servicesToLimitRequestRateProperty = Collections.emptyList();
        routeLocator.servicesToDisableRetryProperty = Collections.emptyList();
        routeLocator.afterPropertiesSet();
    }

    private ServiceInstance createServiceInstance(String serviceId, String...routes) {
        ServiceInstance serviceInstance = mock(ServiceInstance.class);
        doReturn(serviceId).when(serviceInstance).getServiceId();

        Map<String, String> metadata = new HashMap<>();
        int i = 1;
        for (String route : routes) {
            metadata.put("apiml.routes.api-v" + i + ".gatewayUrl", route);
            metadata.put("apiml.routes.api-v" + i + ".serviceUrl", route);
            i++;
        }
        doReturn(metadata).when(serviceInstance).getMetadata();

        return serviceInstance;
    }

    private static SchemeHandler createSchemeHandler(AuthenticationScheme type) {
        SchemeHandler out = mock(SchemeHandler.class);
        doReturn(type).when(out).getAuthenticationScheme();
        return out;
    }

    private static RouteDefinitionProducer createRouteDefinitionProducer(int order, String id) {
        RouteDefinitionProducer rdp = mock(RouteDefinitionProducer.class);
        doReturn(order).when(rdp).getOrder();
        doAnswer(answer -> {
            ServiceInstance serviceInstance = answer.getArgument(0);
            RoutedService routedService = answer.getArgument(1);

            RouteDefinition routeDefinition = new RouteDefinition();
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("serviceId", serviceInstance.getServiceId());
            metadata.put("gatewayUrl", routedService.getGatewayUrl());
            metadata.put("producerId", id);
            routeDefinition.setMetadata(metadata);

            return routeDefinition;
        }).when(rdp).get(any(), any());
        return rdp;
    }

    @Nested
    class CommonMethods {

        @Test
        void givenDiscoveryClient_whenGetServiceInstances_thenReturnAllServiceInstances() {
            when(discoveryClient.getServices()).thenReturn(Flux.fromArray(new String[] {"service1", "service2"}));
            ServiceInstance serviceInstance1 = mock(ServiceInstance.class);
            ServiceInstance serviceInstance2 = mock(ServiceInstance.class);
            doReturn(Flux.just(serviceInstance1)).when(discoveryClient).getInstances("service1");
            doReturn(Flux.just(serviceInstance2)).when(discoveryClient).getInstances("service2");

            doCallRealMethod().when(routeLocator).getServiceInstances();
            assertArrayEquals(
                new Object[] {Collections.singletonList(serviceInstance1), Collections.singletonList(serviceInstance2)},
                routeLocator.getServiceInstances().toStream().toArray()
            );
        }

        @Test
        void givenIgnoredServices_whenGetServiceInstances_thenFilteredOut() {
            ReflectionTestUtils.setField(routeLocator, "ignoredServices", new String[]{"discovery"} );
            when(discoveryClient.getServices()).thenReturn(Flux.fromArray(new String[] {"service", "discovery"}));
            ServiceInstance serviceInstance = mock(ServiceInstance.class);
            ServiceInstance discoveryInstance = mock(ServiceInstance.class);
            doReturn(Flux.just(serviceInstance)).when(discoveryClient).getInstances("service");
            doReturn(Flux.just(discoveryInstance)).when(discoveryClient).getInstances("discovery");

            doCallRealMethod().when(routeLocator).getServiceInstances();
            assertArrayEquals(new Object[] {Collections.singletonList(serviceInstance)}, routeLocator.getServiceInstances().toStream().toArray());
        }

        @Test
        void givenNoAuthentication_whenSetAuth_thenDoNothing() {
            assertDoesNotThrow(() -> routeLocator.setAuth(MOCK_SERVICE,null, null));
        }

        @Test
        void givenNoAuthenticationScheme_whenSetAuth_thenDoNothing() {
            assertDoesNotThrow(() -> routeLocator.setAuth(MOCK_SERVICE, null, new Authentication()));
        }

        @Test
        void givenAuthenticationSchemeWithoutFilter_whenSetAuth_thenDoNothing() {
            assertDoesNotThrow(() -> routeLocator.setAuth(MOCK_SERVICE, null, new Authentication(AuthenticationScheme.X509, null)));
        }

        @Test
        void givenExistingAuthenticationScheme_whenSetAuth_thenCallApply() {
            RouteDefinition routeDefinition = mock(RouteDefinition.class);
            Authentication authentication = new Authentication(AuthenticationScheme.BYPASS, null);

            routeLocator.setAuth(MOCK_SERVICE, routeDefinition, authentication);

            verify(SCHEME_HANDLER_FILTERS[0]).apply(MOCK_SERVICE, routeDefinition, authentication);
        }

        @Test
        void givenNonGatewayService_whenGetRoutedService_thenReturnRoutingFromMetadata() {
            ServiceInstance s = createServiceInstance("myservice", "api/v1", "ui/v1");
            List<RoutedService> rs = routeLocator.getRoutedService(s).toList();
            assertEquals(2, rs.size());
        }

        @Nested
        class JoinLists {

            @Test
            void givenSecondOneEmpty_whenJoin_thenReturnFirstInstance() {
                List<Integer> a = Collections.singletonList(1);
                List<Integer> b = Collections.emptyList();
                assertSame(a, RouteLocator.join(a, b));
            }

            @Test
            void givenNonEmptyLists_whenJoin_thenCreateNewOneWithAllValues() {
                List<Integer> a = Arrays.asList(1, 2, 3);
                List<Integer> b = Arrays.asList(3, 4, 5);
                assertIterableEquals(Arrays.asList(1, 2, 3, 3, 4, 5), RouteLocator.join(a, b));
            }

        }

    }

    @Nested
    class Generating {

        @Test
        void givenRouteLocator_whenGetRouteDefinitions_thenGenerateAll() {
            doReturn(Flux.fromIterable(Arrays.asList(
                Arrays.asList(
                    createServiceInstance("service1", "/", "/a/b"),
                    createServiceInstance("service2", "/a/b", "/")
                )
            ))).when(routeLocator).getServiceInstances();

            RouteDefinition[] rds = routeLocator.getRouteDefinitions().toStream().toArray(RouteDefinition[]::new);

            int index = 0;
            for (String serviceId : new String[] {"service1", "service2"}) {
                for (String gatewayUrl : new String[] {"a/b", ""}) {
                    for (String producerId : new String[] {"id0", "id5", "id10"}) {
                        assertEquals(index, rds[index].getOrder());
                        assertEquals(serviceId, rds[index].getMetadata().get("serviceId"));
                        assertEquals(gatewayUrl, rds[index].getMetadata().get("gatewayUrl"));
                        assertEquals(producerId, rds[index].getMetadata().get("producerId"));
                        index++;
                    }
                }
            }
        }

        @Test
        void givenInstancesOfOneServiceWithDifferentRateLimitSettings_whenRouteDefinitionsAreGenerated_thenAllRoutesShareTheResolvedSettings() {
            ServiceInstance firstInstance = createRateLimitedInstance("service1", "service1:instance:1", "50", "50", "2", "/", "/a/b");
            ServiceInstance secondInstance = createRateLimitedInstance("service1", "service1:instance:2", "10", "10", "1", "/", "/a/b");

            doReturn(Flux.just(Arrays.asList(firstInstance, secondInstance))).when(routeLocator).getServiceInstances();
            List<Map<String, String>> forwardArguments = rateLimiterArguments(routeLocator.getRouteDefinitions().toStream().toList());
            doReturn(Flux.just(Arrays.asList(secondInstance, firstInstance))).when(routeLocator).getServiceInstances();
            List<Map<String, String>> reversedArguments = rateLimiterArguments(routeLocator.getRouteDefinitions().toStream().toList());

            Map<String, String> expected = Map.of(
                "serviceId", "service1",
                "capacity", "50",
                "tokens", "50",
                "refillDuration", "2"
            );
            assertEquals(12, forwardArguments.size());
            forwardArguments.forEach(arguments -> assertEquals(expected, arguments));
            assertEquals(forwardArguments, reversedArguments, "The instance order must not change the resolved settings");
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenAddMcpFiltersAroundAuthScheme() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertTrue(names.contains("McpCredentialFilterFactory"), names.toString());
                assertEquals(0, names.indexOf("McpCredentialFilterFactory"),
                    "The credential guard must run before route filters rewriting the request path: " + names);
                assertTrue(names.contains("McpAuthFailureFilterFactory"), names.toString());
                assertTrue(names.indexOf("McpCredentialFilterFactory") < names.indexOf("McpAuthFailureFilterFactory"));
                assertEquals(names.size() - 1, names.indexOf("McpAuthFailureFilterFactory"),
                    "The failure filter must be the last route filter: " + names);
            }
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenParseAndAllowListAfterCredentialGuard() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertEquals("McpCredentialFilterFactory", names.get(0), names.toString());
                assertEquals("McpMessageFilterFactory", names.get(1), names.toString());
                assertEquals("McpMethodAllowListFilterFactory", names.get(2), names.toString());
            }
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenAddToolRegistryFilterWithServiceId() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                FilterDefinition registryFilter = route.getFilters().stream()
                    .filter(filter -> "McpToolRegistryFilterFactory".equals(filter.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError(
                        "McpToolRegistryFilterFactory missing: " + names));
                assertEquals(Map.of("serviceId", "service1"), registryFilter.getArgs(), names.toString());
                assertTrue(names.indexOf("McpMethodAllowListFilterFactory")
                        < names.indexOf("McpToolRegistryFilterFactory"),
                    "The response inspection must follow the request validation: " + names);
            }
        }

        @Test
        void givenNonMcpInstance_whenGetRouteDefinitions_thenDoNotAddToolRegistryFilter() {
            doReturn(Flux.just(List.of(createServiceInstance("service1", "/"))))
                .when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            routes.forEach(route -> {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertFalse(names.contains("McpToolRegistryFilterFactory"), names.toString());
            });
        }

        @Test
        void givenMcpEnabledInstance_whenSchemeAddsFilter_thenMcpMessageFiltersPrecedeTheScheme() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            SchemeHandler schemeHandler = mock(SchemeHandler.class);
            doReturn(AuthenticationScheme.ZOWE_JWT).when(schemeHandler).getAuthenticationScheme();
            doAnswer(answer -> {
                RouteDefinition routeDefinition = answer.getArgument(1);
                FilterDefinition schemeFilter = new FilterDefinition();
                schemeFilter.setName("SchemeFilter");
                routeDefinition.getFilters().add(schemeFilter);
                return null;
            }).when(schemeHandler).apply(any(), any(), any());
            RouteLocator locator = spy(new RouteLocator(
                discoveryClient,
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(PRODUCERS),
                List.of(schemeHandler),
                MCP_AUTHENTICATION_POLICY,
                MCP_WORKLOAD_LIMITER
            ));
            locator.otelDisabled = true;
            locator.servicesToLimitRequestRateProperty = Collections.emptyList();
            locator.servicesToDisableRetryProperty = Collections.emptyList();
            locator.afterPropertiesSet();
            doReturn(Flux.just(List.of(instance))).when(locator).getServiceInstances();

            List<RouteDefinition> routes = locator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                int scheme = names.indexOf("SchemeFilter");
                assertTrue(scheme > 0, names.toString());
                assertTrue(names.indexOf("McpMessageFilterFactory") < scheme, names.toString());
                assertTrue(names.indexOf("McpMethodAllowListFilterFactory") < scheme, names.toString());
            }
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenAddAuthorizationFilterAfterAuthScheme() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            SchemeHandler schemeHandler = mock(SchemeHandler.class);
            doReturn(AuthenticationScheme.ZOWE_JWT).when(schemeHandler).getAuthenticationScheme();
            doAnswer(answer -> {
                RouteDefinition routeDefinition = answer.getArgument(1);
                FilterDefinition schemeFilter = new FilterDefinition();
                schemeFilter.setName("SchemeFilter");
                routeDefinition.getFilters().add(schemeFilter);
                return null;
            }).when(schemeHandler).apply(any(), any(), any());
            RouteLocator locator = spy(new RouteLocator(
                discoveryClient,
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(PRODUCERS),
                List.of(schemeHandler),
                MCP_AUTHENTICATION_POLICY,
                MCP_WORKLOAD_LIMITER
            ));
            locator.otelDisabled = true;
            locator.servicesToLimitRequestRateProperty = Collections.emptyList();
            locator.servicesToDisableRetryProperty = Collections.emptyList();
            locator.afterPropertiesSet();
            doReturn(Flux.just(List.of(instance))).when(locator).getServiceInstances();

            List<RouteDefinition> routes = locator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                int scheme = names.indexOf("SchemeFilter");
                int authorization = names.indexOf("McpAuthorizationFilterFactory");
                int limits = names.indexOf("McpLimitsFilterFactory");
                int identity = names.indexOf("McpAgentIdentityFilterFactory");
                assertTrue(scheme >= 0, names.toString());
                assertTrue(authorization > scheme,
                    "Authorization must run after the authentication scheme: " + names);
                assertTrue(authorization < limits,
                    "The workload limits must run after the SAF authorization: " + names);
                assertTrue(limits < identity,
                    "The workload limits must run before the agent identity header is added: " + names);
                FilterDefinition authorizationFilter = route.getFilters().stream()
                    .filter(filter -> "McpAuthorizationFilterFactory".equals(filter.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("McpAuthorizationFilterFactory missing: " + names));
                assertEquals(Map.of("serviceId", "service1"), authorizationFilter.getArgs(), names.toString());
                FilterDefinition limitsFilter = route.getFilters().stream()
                    .filter(filter -> "McpLimitsFilterFactory".equals(filter.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("McpLimitsFilterFactory missing: " + names));
                assertEquals(Map.of("serviceId", "service1"), limitsFilter.getArgs(), names.toString());
            }
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenAddPinningFilterBetweenAuthorizationAndLimits() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            RouteLocator locator = spy(new RouteLocator(
                discoveryClient,
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(PRODUCERS),
                Collections.emptyList(),
                new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), new McpFeatureProperties(true)),
                MCP_WORKLOAD_LIMITER
            ));
            locator.otelDisabled = true;
            locator.servicesToLimitRequestRateProperty = Collections.emptyList();
            locator.servicesToDisableRetryProperty = Collections.emptyList();
            locator.afterPropertiesSet();
            doReturn(Flux.just(List.of(instance))).when(locator).getServiceInstances();

            List<RouteDefinition> routes = locator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                int authorization = names.indexOf("McpAuthorizationFilterFactory");
                int pinning = names.indexOf("McpPinningFilterFactory");
                int limits = names.indexOf("McpLimitsFilterFactory");
                assertTrue(authorization >= 0, names.toString());
                assertTrue(pinning > authorization,
                    "The pinning of the tool definitions must run after the SAF authorization: " + names);
                assertTrue(pinning < limits,
                    "The pinning of the tool definitions must run before the workload limits: " + names);
                FilterDefinition pinningFilter = route.getFilters().stream()
                    .filter(filter -> "McpPinningFilterFactory".equals(filter.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("McpPinningFilterFactory missing: " + names));
                assertEquals(Map.of("serviceId", "service1"), pinningFilter.getArgs(), names.toString());
            }
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenAddPolicyFilterBetweenPinningAndLimits() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            RouteLocator locator = spy(new RouteLocator(
                discoveryClient,
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(PRODUCERS),
                Collections.emptyList(),
                new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), new McpFeatureProperties(true)),
                MCP_WORKLOAD_LIMITER
            ));
            locator.otelDisabled = true;
            locator.servicesToLimitRequestRateProperty = Collections.emptyList();
            locator.servicesToDisableRetryProperty = Collections.emptyList();
            locator.afterPropertiesSet();
            doReturn(Flux.just(List.of(instance))).when(locator).getServiceInstances();

            List<RouteDefinition> routes = locator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                int authorization = names.indexOf("McpAuthorizationFilterFactory");
                int pinning = names.indexOf("McpPinningFilterFactory");
                int policy = names.indexOf("McpPolicyFilterFactory");
                int limits = names.indexOf("McpLimitsFilterFactory");
                assertTrue(authorization >= 0, names.toString());
                assertTrue(policy > authorization,
                    "The policy must run after the SAF authorization: " + names);
                assertTrue(policy > pinning,
                    "The policy must run after the pinning of the tool definitions: " + names);
                assertTrue(policy < limits,
                    "The policy must run before the workload limits: " + names);
                FilterDefinition policyFilter = route.getFilters().stream()
                    .filter(filter -> "McpPolicyFilterFactory".equals(filter.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("McpPolicyFilterFactory missing: " + names));
                assertEquals(Map.of("serviceId", "service1"), policyFilter.getArgs(), names.toString());
            }
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenAddAuditFilterAfterEveryControl() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            RouteLocator locator = spy(new RouteLocator(
                discoveryClient,
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(COMMON_FILTERS),
                Arrays.asList(PRODUCERS),
                Collections.emptyList(),
                new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), new McpFeatureProperties(true)),
                MCP_WORKLOAD_LIMITER
            ));
            locator.otelDisabled = true;
            locator.servicesToLimitRequestRateProperty = Collections.emptyList();
            locator.servicesToDisableRetryProperty = Collections.emptyList();
            locator.afterPropertiesSet();
            doReturn(Flux.just(List.of(instance))).when(locator).getServiceInstances();

            List<RouteDefinition> routes = locator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                int authorization = names.indexOf("McpAuthorizationFilterFactory");
                int pinning = names.indexOf("McpPinningFilterFactory");
                int limits = names.indexOf("McpLimitsFilterFactory");
                int audit = names.indexOf("McpAuditFilterFactory");
                int identity = names.indexOf("McpAgentIdentityFilterFactory");
                assertTrue(audit > limits,
                    "The audit of the tool calls must run after the workload limits: " + names);
                assertTrue(audit > pinning,
                    "The audit of the tool calls must run after the pinning: " + names);
                assertTrue(audit > authorization,
                    "The audit of the tool calls must run after the SAF authorization: " + names);
                assertTrue(audit < identity,
                    "The audit of the tool calls must run before the agent identity header is added: " + names);
                FilterDefinition auditFilter = route.getFilters().stream()
                    .filter(filter -> "McpAuditFilterFactory".equals(filter.getName()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("McpAuditFilterFactory missing: " + names));
                assertEquals(Map.of("serviceId", "service1"), auditFilter.getArgs(), names.toString());
            }
        }

        @Test
        void givenNonMcpInstance_whenGetRouteDefinitions_thenDoNotAddMcpFilters() {
            doReturn(Flux.just(List.of(createServiceInstance("service1", "/"))))
                .when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            routes.forEach(route -> {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertFalse(names.contains("McpCredentialFilterFactory"), names.toString());
                assertFalse(names.contains("McpAuthFailureFilterFactory"), names.toString());
                assertFalse(names.contains("McpAgentIdentityFilterFactory"), names.toString());
                assertFalse(names.contains("McpMessageFilterFactory"), names.toString());
                assertFalse(names.contains("McpMethodAllowListFilterFactory"), names.toString());
                assertFalse(names.contains("McpToolRegistryFilterFactory"), names.toString());
                assertFalse(names.contains("McpAuthorizationFilterFactory"), names.toString());
                assertFalse(names.contains("McpLimitsFilterFactory"), names.toString());
                assertFalse(names.contains("McpAuditFilterFactory"), names.toString());
            });
        }

        @Test
        void givenNonMcpInstance_whenGetRouteDefinitions_thenMcpMethodAllowListFilterIsAbsent() {
            doReturn(Flux.just(List.of(createServiceInstance("service1", "/"))))
                .when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            routes.forEach(route -> {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertFalse(names.contains("McpMethodAllowListFilterFactory"), names.toString());
            });
        }

        @Test
        void givenNonMcpInstance_whenGetRouteDefinitions_thenNoResourceOrPromptListIsInspectedOrAuthorized() {
            doReturn(Flux.just(List.of(createServiceInstance("service1", "/"))))
                .when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            routes.forEach(route -> {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertFalse(names.contains("McpToolRegistryFilterFactory"), names.toString());
                assertFalse(names.contains("McpAuthorizationFilterFactory"), names.toString());
                assertTrue(names.stream().noneMatch(name -> (name != null) && name.startsWith("Mcp")),
                    "a non-MCP route must not get any MCP filter: " + names);
            });
        }

        @Test
        void givenMcpEnabledInstance_whenGetRouteDefinitions_thenForwardAgentIdentityAfterAuthScheme() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            for (RouteDefinition route : routes) {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                int identity = names.indexOf("McpAgentIdentityFilterFactory");
                int failure = names.indexOf("McpAuthFailureFilterFactory");
                assertEquals(failure - 1, identity,
                    "The agent identity filter must run after the authentication scheme and before the failure filter: " + names);
            }
        }

        private ServiceInstance nativeOidcInstance() {
            ServiceInstance instance = createMcpServiceInstance("service1", "bypass");
            instance.getMetadata().put(McpServiceMetadata.MCP_AUTHENTICATION, "oidc");
            return instance;
        }

        @Test
        void givenNativeOidc_thenOnlyUseBearerAuthentication() {
            var first = nativeOidcInstance();
            first.getMetadata().put(SERVICE_SUPPORTING_CLIENT_CERT_FORWARDING, "true");
            doReturn(Flux.just(List.of(first, nativeOidcInstance()))).when(routeLocator).getServiceInstances();
            clearInvocations(SCHEME_HANDLER_FILTERS);

            var routes = routeLocator.getRouteDefinitions().toStream().toList();
            assertEquals(6, routes.size());
            for (var route : routes) {
                var names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertEquals("McpOidcFilterFactory", names.get(0));
                assertFalse(names.contains("ForwardClientCertFilterFactory"));
                assertFalse(names.contains("McpAgentIdentityFilterFactory"));
                assertFalse(names.contains("McpAuthFailureFilterFactory"));
            }
            verify(SCHEME_HANDLER_FILTERS[0], never()).apply(any(), any(), any());
        }

        @Test
        void givenMixedAuthenticationModes_thenRejectAllRoutesRegardlessOfInstanceOrder() {
            var nativeInstance = nativeOidcInstance();
            for (var other : List.of(createServiceInstance("service1", "/"),
                createMcpServiceInstance("service1", "zoweJwt"), createMcpServiceInstance("service1", "bypass"))) {
                for (var instances : List.of(List.of(nativeInstance, other), List.of(other, nativeInstance))) {
                    doReturn(Flux.just(instances)).when(routeLocator).getServiceInstances();
                    var routes = routeLocator.getRouteDefinitions().toStream().toList();
                    assertEquals(6, routes.size());
                    routes.forEach(route -> assertEquals("McpUnsupportedSchemeFilterFactory", route.getFilters().get(0).getName()));
                }
            }
        }

        @Test
        void givenConflictingOrUnknownMcpAuthentication_thenReject() {
            var conflicting = createMcpServiceInstance("service1", "zoweJwt");
            conflicting.getMetadata().put(McpServiceMetadata.MCP_AUTHENTICATION, "oidc");
            var unknown = nativeOidcInstance();
            unknown.getMetadata().put(McpServiceMetadata.MCP_AUTHENTICATION, "typo");
            for (var instance : List.of(conflicting, unknown)) {
                doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();
                var routes = routeLocator.getRouteDefinitions().toStream().toList();
                assertEquals(3, routes.size());
                routes.forEach(route -> assertEquals("McpUnsupportedSchemeFilterFactory", route.getFilters().get(0).getName()));
            }
        }

        @Test
        void givenMcpEnabledInstanceWithBypassScheme_whenGetRouteDefinitions_thenRejectEveryRequest() {
            ServiceInstance instance = createMcpServiceInstance("service1", "bypass");
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();
            clearInvocations(SCHEME_HANDLER_FILTERS);

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            routes.forEach(route -> {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertEquals("McpUnsupportedSchemeFilterFactory", names.get(0),
                    "The bypass route must be rejected before any filter inspects credentials: " + names);
                assertEquals(1, names.stream().filter("McpUnsupportedSchemeFilterFactory"::equals).count(), names.toString());
                assertFalse(names.contains("McpCredentialFilterFactory"), names.toString());
                assertFalse(names.contains("McpAuthFailureFilterFactory"), names.toString());
                assertFalse(names.contains("McpAuthorizationFilterFactory"), names.toString());
            });
            verify(SCHEME_HANDLER_FILTERS[0], never()).apply(any(), any(), any());
        }

        @Test
        void givenMcpEnabledInstanceWithoutScheme_whenGetRouteDefinitions_thenRejectEveryRequest() {
            ServiceInstance instance = createMcpServiceInstance("service1", null);
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            routes.forEach(route -> {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertEquals("McpUnsupportedSchemeFilterFactory", names.get(0),
                    "A service without an authentication scheme must be rejected: " + names);
                assertFalse(names.contains("McpCredentialFilterFactory"), names.toString());
            });
        }

        @Test
        void givenNonMcpInstanceWithBypassScheme_whenGetRouteDefinitions_thenKeepBypassUnchanged() {
            ServiceInstance instance = createServiceInstance("service1", "/");
            instance.getMetadata().put(AUTHENTICATION_SCHEME, AuthenticationScheme.BYPASS.getScheme());
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();
            clearInvocations(SCHEME_HANDLER_FILTERS);

            List<RouteDefinition> routes = routeLocator.getRouteDefinitions().toStream().toList();

            assertEquals(3, routes.size());
            routes.forEach(route -> {
                List<String> names = route.getFilters().stream().map(FilterDefinition::getName).toList();
                assertFalse(names.contains("McpUnsupportedSchemeFilterFactory"), names.toString());
                assertFalse(names.contains("McpCredentialFilterFactory"), names.toString());
                assertFalse(names.contains("McpAuthFailureFilterFactory"), names.toString());
            });
            verify(SCHEME_HANDLER_FILTERS[0], times(3)).apply(eq(instance), any(), any());
        }

        private ServiceInstance createMcpServiceInstance(String serviceId, String scheme) {
            ServiceInstance instance = createServiceInstance(serviceId, "/");
            instance.getMetadata().put(McpServiceMetadata.MCP_ENABLED, "true");
            if (scheme != null) {
                instance.getMetadata().put(AUTHENTICATION_SCHEME, scheme);
            }
            return instance;
        }

        @Test
        void givenMcpEnabledServiceWithInvalidPath_whenGetRouteDefinitions_thenWarnOnceWithMessageKey() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            instance.getMetadata().put(McpServiceMetadata.MCP_PATH, "/other/api/v1/mcp");
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();

            List<ILoggingEvent> warnings = routeBuildWarnings(() -> {
                routeLocator.getRouteDefinitions().toStream().toList();
                routeLocator.getRouteDefinitions().toStream().toList();
            });

            List<ILoggingEvent> pathWarnings = warnings.stream()
                .filter(event -> event.getFormattedMessage().contains("ZWEAG733W"))
                .toList();
            assertEquals(1, pathWarnings.size(), warnings.toString());
            String message = pathWarnings.get(0).getFormattedMessage();
            assertTrue(message.contains("'service1'"), message);
            assertTrue(message.contains("/other/api/v1/mcp"), message);
        }

        @Test
        void givenMcpEnabledServiceWithValidPath_whenGetRouteDefinitions_thenDoNotWarnAboutPath() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            instance.getMetadata().put(McpServiceMetadata.MCP_PATH, "/service1/api/v1/mcp");
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();

            List<ILoggingEvent> warnings = routeBuildWarnings(() ->
                routeLocator.getRouteDefinitions().toStream().toList());

            assertTrue(warnings.stream().noneMatch(event -> event.getFormattedMessage().contains("ZWEAG733W")),
                warnings.toString());
        }

        @Test
        void givenMcpEnabledServiceWithLimitAboveGateway_whenGetRouteDefinitions_thenTheLimitIsIgnoredWithOneWarning() {
            ServiceInstance instance = createMcpServiceInstance("service1", AuthenticationScheme.ZOWE_JWT.getScheme());
            instance.getMetadata().put("apiml.mcp.limits.tools.weather.callsPerMinute", "500");
            doReturn(Flux.just(List.of(instance))).when(routeLocator).getServiceInstances();
            McpWorkloadLimiter limiter = new McpWorkloadLimiter(new McpLimitsProperties(true, 5, 2),
                new YamlMessageService("/gateway-log-messages.yml"));
            ReflectionTestUtils.setField(routeLocator, "mcpWorkloadLimiter", limiter);

            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            ch.qos.logback.classic.Logger logger = context.getLogger(McpWorkloadLimiter.class);
            Level previousLevel = logger.getLevel();
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.setContext(context);
            appender.start();
            logger.setLevel(Level.WARN);
            logger.addAppender(appender);
            try {
                routeLocator.getRouteDefinitions().toStream().toList();
                routeLocator.getRouteDefinitions().toStream().toList();
            } finally {
                logger.detachAppender(appender);
                logger.setLevel(previousLevel);
            }

            List<ILoggingEvent> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .toList();
            assertEquals(1, warnings.size(), appender.list.toString());
            String message = warnings.get(0).getFormattedMessage();
            assertTrue(message.contains("ZWEAG736W"), message);
            assertTrue(message.contains("'service1'"), message);
            assertTrue(message.contains("above the Gateway limit 5"), message);
        }

        private List<ILoggingEvent> routeBuildWarnings(Runnable action) {
            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            ch.qos.logback.classic.Logger logger = context.getLogger(McpAuthenticationPolicy.class);
            Level previousLevel = logger.getLevel();
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.setContext(context);
            appender.start();
            logger.setLevel(Level.WARN);
            logger.addAppender(appender);
            try {
                action.run();
            } finally {
                logger.detachAppender(appender);
                logger.setLevel(previousLevel);
            }
            return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .toList();
        }

        private ServiceInstance createRateLimitedInstance(
            String serviceId,
            String instanceId,
            String capacity,
            String tokens,
            String refillDuration,
            String... routes
        ) {
            ServiceInstance serviceInstance = createServiceInstance(serviceId, routes);
            doReturn(instanceId).when(serviceInstance).getInstanceId();
            Map<String, String> metadata = serviceInstance.getMetadata();
            metadata.put(APPLY_RATE_LIMITER_FILTER, "true");
            metadata.put(RATE_LIMITER_CAPACITY, capacity);
            metadata.put(RATE_LIMITER_TOKENS, tokens);
            metadata.put(RATE_LIMITER_REFILL_DURATION, refillDuration);
            return serviceInstance;
        }

        private List<Map<String, String>> rateLimiterArguments(List<RouteDefinition> routeDefinitions) {
            return routeDefinitions.stream()
                .flatMap(routeDefinition -> routeDefinition.getFilters().stream())
                .filter(filter -> "InMemoryRateLimiterFilterFactory".equals(filter.getName()))
                .map(FilterDefinition::getArgs)
                .toList();
        }

        @Nested
        class PostRoutingFilterDefinition {

            private static final List<FilterDefinition> COMMON_FILTERS = Collections.singletonList(mock(FilterDefinition.class));
            private static final RouteLocator routeLocator = new RouteLocator(null, COMMON_FILTERS, COMMON_FILTERS, Collections.emptyList(), Collections.emptyList(), MCP_AUTHENTICATION_POLICY, MCP_WORKLOAD_LIMITER);
            private final RoutedService routedService = new RoutedService("test", "api/v1", "/service1");

            @BeforeAll
            static void init() {
                routeLocator.servicesToLimitRequestRateProperty = Collections.emptyList();
                routeLocator.servicesToDisableRetryProperty = Collections.emptyList();
                routeLocator.afterPropertiesSet();
            }

            @BeforeEach
            void setUp() {
                routeLocator.otelDisabled = true;
            }

            private ServiceInstance createServiceInstance(Boolean forwardingEnabled, Boolean encodedCharactersEnabled, Boolean rateLimiterEnabled) {
                Map<String, String> metadata = new HashMap<>();
                if (forwardingEnabled != null) {
                    metadata.put(SERVICE_SUPPORTING_CLIENT_CERT_FORWARDING, String.valueOf(forwardingEnabled));
                }
                if (encodedCharactersEnabled != null) {
                    metadata.put(ENABLE_URL_ENCODED_CHARACTERS, String.valueOf(encodedCharactersEnabled));
                }
                if (rateLimiterEnabled != null) {
                    metadata.put(APPLY_RATE_LIMITER_FILTER, String.valueOf(rateLimiterEnabled));
                }
                ServiceInstance serviceInstance = mock(ServiceInstance.class);
                doReturn(metadata).when(serviceInstance).getMetadata();
                doReturn("dummy").when(serviceInstance).getServiceId();
                doReturn("dummy:instance:80").when(serviceInstance).getInstanceId();
                return serviceInstance;
            }

            @Nested
            class EnabledForwarding {

                @BeforeEach
                void enableForwarding() {
                    ReflectionTestUtils.setField(routeLocator, "forwardingClientCertEnabled", true);
                }

                @Test
                void givenServiceAllowingCertForwarding_whenGetPostRoutingFilters_thenAddClientCertFilterFactory() {
                    ServiceInstance serviceInstance = createServiceInstance(Boolean.TRUE, null, null);

                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertEquals(3, filterDefinitions.size()); // common filters + PageRedirectionFilterFactory
                    assertEquals("ForwardClientCertFilterFactory", filterDefinitions.get(1).getName());
                }

                @Test
                void givenServiceNotAllowingCertForwarding_whenGetPostRoutingFilters_thenReturnJustCommon() {
                    ServiceInstance serviceInstance = createServiceInstance(Boolean.FALSE, null, null);

                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertTrue(filterDefinitions.containsAll(COMMON_FILTERS), "Not all common filters are defined");
                    assertEquals(2, filterDefinitions.size());
                    assertTrue(filterDefinitions.stream().noneMatch(filter -> "ForwardClientCertFilterFactory".equals(filter.getName())));
                }


                @Test
                void givenServiceWithoutCertForwardingConfig_whenGetPostRoutingFilters_thenReturnJustCommon() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, null);

                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertTrue(filterDefinitions.containsAll(COMMON_FILTERS), "Not all common filters are defined");
                    assertEquals(2, filterDefinitions.size());
                    assertTrue(filterDefinitions.stream().noneMatch(filter -> "ForwardClientCertFilterFactory".equals(filter.getName())));
                }

            }

            @Nested
            class DisabledForwarding {

                @BeforeEach
                void disableForwarding() {
                    ReflectionTestUtils.setField(routeLocator, "forwardingClientCertEnabled", false);
                }

                @Test
                void givenAnyService_whenGetPostRoutingFilters_thenReturnJustCommon() {
                    ServiceInstance serviceInstance = createServiceInstance(Boolean.TRUE, null, null);

                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertTrue(filterDefinitions.containsAll(COMMON_FILTERS), "Not all common filters are defined");
                    assertEquals(2, filterDefinitions.size());
                    assertTrue(filterDefinitions.stream().noneMatch(filter -> "ForwardClientCertFilterFactory".equals(filter.getName())));
                }

            }

            @Nested
            class EncodedCharacters {

                @Test
                void givenServiceAllowingEncodedCharacters_whenGetPostRoutingFilters_thenReturnJustCommon() {
                    ServiceInstance serviceInstance = createServiceInstance(null, Boolean.TRUE, null);
                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertTrue(filterDefinitions.containsAll(COMMON_FILTERS), "Not all common filters are defined");
                    assertEquals(2, filterDefinitions.size());
                    assertTrue(filterDefinitions.stream().noneMatch(filter -> "ForbidEncodedCharactersFilterFactory".equals(filter.getName())));
                }

                @Test
                void givenServiceNotAllowingEncodedCharacters_whenGetPostRoutingFilters_thenAddEncodedCharacterFilterFactory() {
                    ServiceInstance serviceInstance = createServiceInstance(null, Boolean.FALSE, null);
                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertEquals(3, filterDefinitions.size());
                    assertEquals("ForbidEncodedCharactersFilterFactory", filterDefinitions.get(1).getName());
                }

                @Test
                void givenServiceWithoutAllowingEncodedCharacters_whenGetPostRoutingFilters_thenAddEncodedCharacterFilterFactory() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, null);
                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertTrue(filterDefinitions.containsAll(COMMON_FILTERS), "Not all common filters are defined");
                    assertEquals(2, filterDefinitions.size());
                    assertTrue(filterDefinitions.stream().noneMatch(filter -> "ForbidEncodedCharactersFilterFactory".equals(filter.getName())));
                }

            }

            @Nested
            class RateLimiter {

                @Test
                void givenServiceNotAllowingRateLimiter_whenGetPostRoutingFilters_thenReturnJustCommon() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, Boolean.FALSE);
                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertTrue(filterDefinitions.containsAll(COMMON_FILTERS), "Not all common filters are defined");
                    assertEquals(2, filterDefinitions.size());
                    assertTrue(filterDefinitions.stream().noneMatch(filter -> "InMemoryRateLimiterFilterFactory".equals(filter.getName())));
                }

                @Test
                void givenServiceAllowingRateLimiter_whenGetPostRoutingFilters_thenAddInMemoryRateLimiterFilterFactory() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, Boolean.TRUE);
                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertEquals(3, filterDefinitions.size());
                    assertEquals("InMemoryRateLimiterFilterFactory", filterDefinitions.get(1).getName());
                }

                @Test
                void givenServiceWithRateLimiterOverrides_whenGetPostRoutingFilters_thenServiceIdAndOverridesArePassed() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, Boolean.TRUE);
                    Map<String, String> metadata = serviceInstance.getMetadata();
                    metadata.put("apiml.gateway.rateLimiterCapacity", "50");
                    metadata.put("apiml.gateway.rateLimiterTokens", "50");
                    metadata.put("apiml.gateway.rateLimiterRefillDuration", "2");

                    Map<String, String> args = routeLocator.getPostRoutingFilters(serviceInstance, routedService).get(1).getArgs();

                    assertEquals("dummy", args.get("serviceId"));
                    assertEquals("50", args.get("capacity"));
                    assertEquals("50", args.get("tokens"));
                    assertEquals("2", args.get("refillDuration"));
                }

                @Test
                void givenServiceWithPartialRateLimiterOverrides_whenGetPostRoutingFilters_thenOnlyProvidedOverridesArePassed() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, Boolean.TRUE);
                    serviceInstance.getMetadata().put("apiml.gateway.rateLimiterCapacity", "10");

                    Map<String, String> args = routeLocator.getPostRoutingFilters(serviceInstance, routedService).get(1).getArgs();

                    assertEquals("dummy", args.get("serviceId"));
                    assertEquals("10", args.get("capacity"));
                    assertFalse(args.containsKey("tokens"));
                    assertFalse(args.containsKey("refillDuration"));
                }

                @Test
                void givenServiceEnabledByServiceList_whenGetPostRoutingFilters_thenOnlyServiceIdIsPassed() {
                    RouteLocator locator = new RouteLocator(null, COMMON_FILTERS, COMMON_FILTERS, Collections.emptyList(), Collections.emptyList(), MCP_AUTHENTICATION_POLICY, MCP_WORKLOAD_LIMITER);
                    locator.otelDisabled = true;
                    locator.servicesToLimitRequestRateProperty = Collections.singletonList("dummy");
                    locator.servicesToDisableRetryProperty = Collections.emptyList();
                    locator.afterPropertiesSet();
                    ServiceInstance serviceInstance = createServiceInstance(null, null, null);

                    FilterDefinition filterDefinition = locator.getPostRoutingFilters(serviceInstance, routedService).get(1);

                    assertEquals("InMemoryRateLimiterFilterFactory", filterDefinition.getName());
                    assertEquals(Collections.singletonMap("serviceId", "dummy"), filterDefinition.getArgs());
                }

                @Test
                void givenServiceWithoutAllowingRateLimiter_whenGetPostRoutingFilters_thenDoNotAddInMemoryRateLimiterFilterFactory() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, null);
                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertTrue(filterDefinitions.containsAll(COMMON_FILTERS), "Not all common filters are defined");
                    assertEquals(2, filterDefinitions.size());
                    assertTrue(filterDefinitions.stream().noneMatch(filter -> "InMemoryRateLimiterFilterFactory".equals(filter.getName())));
                }

                @Test
                void givenInstancesWithDifferentSettings_whenSettingsAreResolvedInAnyOrder_thenTheRepresentativeSettingsAreUsed() {
                    ServiceInstance first = createServiceInstanceWithSettings("dummy:instance:1", "50", "50", "2");
                    ServiceInstance second = createServiceInstanceWithSettings("dummy:instance:2", "10", "10", "1");

                    RouteLocator.RateLimiterSettings forward = routeLocator.resolveRateLimiterSettings("dummy", List.of(first, second)).orElseThrow();
                    RouteLocator.RateLimiterSettings reversed = routeLocator.resolveRateLimiterSettings("dummy", List.of(second, first)).orElseThrow();

                    assertEquals(forward, reversed);
                    assertEquals(new RouteLocator.RateLimiterSettings("dummy", "50", "50", "2"), forward);
                }

                @Test
                void givenOneInstanceEnablingRateLimiter_whenSettingsAreResolved_thenTheWholeServiceIsLimited() {
                    ServiceInstance plain = createServiceInstance(null, null, null);
                    ServiceInstance enabled = createServiceInstanceWithSettings("dummy:instance:2", "10", null, null);

                    RouteLocator.RateLimiterSettings settings = routeLocator.resolveRateLimiterSettings("dummy", List.of(plain, enabled)).orElseThrow();

                    assertEquals(new RouteLocator.RateLimiterSettings("dummy", "10", null, null), settings);
                }

                @Test
                void givenServiceEnabledByServiceList_whenAnInstanceCarriesOverridesWithoutTheFlag_thenTheOverridesAreIgnored() {
                    RouteLocator locator = new RouteLocator(null, COMMON_FILTERS, COMMON_FILTERS, Collections.emptyList(), Collections.emptyList(), MCP_AUTHENTICATION_POLICY, MCP_WORKLOAD_LIMITER);
                    locator.otelDisabled = true;
                    locator.servicesToLimitRequestRateProperty = Collections.singletonList("dummy");
                    locator.servicesToDisableRetryProperty = Collections.emptyList();
                    locator.afterPropertiesSet();
                    ServiceInstance instance = createServiceInstance(null, null, null);
                    instance.getMetadata().put(RATE_LIMITER_CAPACITY, "10");

                    RouteLocator.RateLimiterSettings settings = locator.resolveRateLimiterSettings("dummy", List.of(instance)).orElseThrow();

                    assertEquals(new RouteLocator.RateLimiterSettings("dummy", null, null, null), settings);
                }

                private ServiceInstance createServiceInstanceWithSettings(
                    String instanceId,
                    String capacity,
                    String tokens,
                    String refillDuration
                ) {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, Boolean.TRUE);
                    doReturn(instanceId).when(serviceInstance).getInstanceId();
                    Map<String, String> metadata = serviceInstance.getMetadata();
                    metadata.put(RATE_LIMITER_CAPACITY, capacity);
                    if (tokens != null) {
                        metadata.put(RATE_LIMITER_TOKENS, tokens);
                    }
                    if (refillDuration != null) {
                        metadata.put(RATE_LIMITER_REFILL_DURATION, refillDuration);
                    }
                    return serviceInstance;
                }

            }

            @Nested
            class OtelEnabled {

                @BeforeEach
                void setUp() {
                    routeLocator.otelDisabled = false;
                }

                @Test
                void givenEnabledOtel_whenGetPostRoutingFilters_thenOtelServiceFilterFactoryIsCreated() {
                    ServiceInstance serviceInstance = createServiceInstance(null, null, Boolean.TRUE);
                    List<FilterDefinition> filterDefinitions = routeLocator.getPostRoutingFilters(serviceInstance, routedService);
                    assertEquals(4, filterDefinitions.size());

                    var filter = filterDefinitions.get(3);
                    assertEquals("OtelServiceFilterFactory", filter.getName());
                    assertEquals("dummy", filter.getArgs().get("serviceId"));
                    assertEquals("dummy:instance:80", filter.getArgs().get("instanceId"));
                }

            }

        }

    }

}
