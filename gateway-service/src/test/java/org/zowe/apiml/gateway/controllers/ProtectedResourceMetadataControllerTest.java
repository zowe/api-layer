/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.controllers;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.gateway.mcp.McpAggregationController;
import org.zowe.apiml.gateway.mcp.McpAggregationProperties;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.gateway.mcp.ProtectedResourceMetadata;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.yaml.YamlMessageService;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProtectedResourceMetadataControllerTest {

    private static final String ISSUER = "https://idp.example.com/realms/zowe";
    private static final String EXTERNAL_URL = "https://gateway.example.com:7554";
    private static final String SERVICE_ID = "mcp-service";
    private static final String METADATA_PATH = "/.well-known/oauth-protected-resource/" + SERVICE_ID;

    private ReactiveDiscoveryClient discoveryClient;
    private YamlMessageService messageService;

    @BeforeEach
    void setUp() {
        discoveryClient = mock(ReactiveDiscoveryClient.class);
        messageService = new YamlMessageService();
        messageService.loadMessages("/gateway-log-messages.yml");
    }

    private static ServiceInstance instance(String serviceId, String mcpEnabled, String title) {
        Map<String, String> metadata = new HashMap<>();
        if (mcpEnabled != null) {
            metadata.put(McpServiceMetadata.MCP_ENABLED, mcpEnabled);
        }
        if (title != null) {
            metadata.put(EurekaMetadataDefinition.SERVICE_TITLE, title);
        }
        return new DefaultServiceInstance("instance", serviceId, "localhost", 1234, true, metadata);
    }

    private ResponseEntity<ProtectedResourceMetadata> call(ProtectedResourceMetadataController controller, String path) {
        String serviceId = path.substring(path.indexOf("/.well-known/oauth-protected-resource/")
            + "/.well-known/oauth-protected-resource/".length()).split("/")[0];
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
        return controller.getProtectedResourceMetadata(serviceId, exchange).block();
    }

    private ProtectedResourceMetadataController controller(String issuer, String externalUrl) {
        return controller(issuer, externalUrl, McpAggregationProperties.defaults());
    }

    private ProtectedResourceMetadataController controller(
        String issuer, String externalUrl, McpAggregationProperties aggregationProperties
    ) {
        return new ProtectedResourceMetadataController(
            discoveryClient, new McpProperties(issuer, externalUrl), aggregationProperties, messageService);
    }

    private static McpAggregationProperties aggregation(boolean enabled) {
        return new McpAggregationProperties(enabled, Duration.ofMinutes(30), 1000, "__", Duration.ofSeconds(10));
    }

    private static final String AGGREGATED_METADATA_PATH =
        "/.well-known/oauth-protected-resource" + McpAggregationController.MCP_URL;

    @Nested
    class WhenServiceIsMcpEnabled {

        @BeforeEach
        void setUp() {
            when(discoveryClient.getInstances(SERVICE_ID))
                .thenReturn(Flux.just(instance(SERVICE_ID, "true", "MCP Tools")));
        }

        @Test
        void givenIssuerConfiguredAndNestedPath_whenGetMetadata_thenReturnExactBody() {
            ResponseEntity<ProtectedResourceMetadata> response =
                call(controller(ISSUER, EXTERNAL_URL), METADATA_PATH + "/api/v1/tools");

            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertEquals(MediaType.APPLICATION_JSON, response.getHeaders().getContentType());
            ProtectedResourceMetadata body = response.getBody();
            assertNotNull(body);
            assertEquals(EXTERNAL_URL + "/" + SERVICE_ID + "/api/v1/tools", body.resource());
            assertEquals(List.of(ISSUER), body.authorizationServers());
            assertEquals(List.of("header"), body.bearerMethodsSupported());
            assertEquals("MCP Tools", body.resourceName());
        }

        @Test
        void givenNoSubPath_whenGetMetadata_thenResourceIsServiceRootAndNameFallsBackToServiceId() {
            when(discoveryClient.getInstances(SERVICE_ID))
                .thenReturn(Flux.just(instance(SERVICE_ID, "true", null)));

            ResponseEntity<ProtectedResourceMetadata> response = call(controller(ISSUER, EXTERNAL_URL), METADATA_PATH);

            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertNotNull(response.getBody());
            assertEquals(EXTERNAL_URL + "/" + SERVICE_ID, response.getBody().resource());
            assertEquals(SERVICE_ID, response.getBody().resourceName());
        }

        @Test
        void givenExternalUrlWithTrailingSlash_whenGetMetadata_thenResourceHasNoDoubleSlash() {
            ResponseEntity<ProtectedResourceMetadata> response =
                call(controller(ISSUER, EXTERNAL_URL + "/"), METADATA_PATH + "/api/v1/tools");

            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertEquals(EXTERNAL_URL + "/" + SERVICE_ID + "/api/v1/tools", response.getBody().resource());
        }

        @Test
        void givenIssuerNotConfigured_whenGetMetadata_thenReturn404AndWarnWithMessageKey() {
            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            ch.qos.logback.classic.Logger logger = context.getLogger(ProtectedResourceMetadataController.class);
            Level previousLevel = logger.getLevel();
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.setContext(context);
            appender.start();
            logger.setLevel(Level.WARN);
            logger.addAppender(appender);
            try {
                ResponseEntity<ProtectedResourceMetadata> response =
                    call(controller("", EXTERNAL_URL), METADATA_PATH + "/api/v1/tools");

                assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
                assertNull(response.getBody());
            } finally {
                logger.detachAppender(appender);
                logger.setLevel(previousLevel);
            }

            List<ILoggingEvent> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .toList();
            assertEquals(1, warnings.size(), appender.list.toString());
            String message = warnings.get(0).getFormattedMessage();
            assertTrue(message.contains("ZWEAG725W"), message);
            assertTrue(message.contains(SERVICE_ID), message);
        }

    }

    @Nested
    class WhenServiceIsNotEligible {

        @Test
        void givenUnknownService_whenGetMetadata_thenReturn404() {
            when(discoveryClient.getInstances("unknown")).thenReturn(Flux.empty());

            ResponseEntity<ProtectedResourceMetadata> response =
                call(controller(ISSUER, EXTERNAL_URL), "/.well-known/oauth-protected-resource/unknown/api/v1");

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertNull(response.getBody());
        }

        @Test
        void givenNonMcpService_whenGetMetadata_thenReturn404() {
            when(discoveryClient.getInstances(SERVICE_ID))
                .thenReturn(Flux.just(instance(SERVICE_ID, "false", "Ordinary Service")));

            ResponseEntity<ProtectedResourceMetadata> response =
                call(controller(ISSUER, EXTERNAL_URL), METADATA_PATH + "/api/v1");

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertNull(response.getBody());
        }

        @Test
        void givenServiceWithoutMcpMetadata_whenGetMetadata_thenReturn404() {
            when(discoveryClient.getInstances(SERVICE_ID))
                .thenReturn(Flux.just(instance(SERVICE_ID, null, null)));

            ResponseEntity<ProtectedResourceMetadata> response =
                call(controller(ISSUER, EXTERNAL_URL), METADATA_PATH);

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertNull(response.getBody());
        }

    }

    @Nested
    class WhenAggregationIsConfigured {

        @Test
        void givenAggregationEnabled_whenGetAggregatedMetadata_thenReturnExactDocument() {
            ResponseEntity<ProtectedResourceMetadata> response = call(
                controller(ISSUER, EXTERNAL_URL, aggregation(true)), AGGREGATED_METADATA_PATH);

            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertEquals(MediaType.APPLICATION_JSON, response.getHeaders().getContentType());
            ProtectedResourceMetadata body = response.getBody();
            assertNotNull(body);
            assertEquals(EXTERNAL_URL + McpAggregationController.MCP_URL, body.resource());
            assertEquals(List.of(ISSUER), body.authorizationServers());
            assertEquals(List.of("header"), body.bearerMethodsSupported());
            assertEquals(ProtectedResourceMetadataController.AGGREGATED_RESOURCE_NAME, body.resourceName());
            verifyNoInteractions(discoveryClient);
        }

        @Test
        void givenAggregationDisabled_whenGetAggregatedMetadata_thenReturn404() {
            when(discoveryClient.getInstances("gateway")).thenReturn(Flux.empty());

            ResponseEntity<ProtectedResourceMetadata> response = call(
                controller(ISSUER, EXTERNAL_URL, aggregation(false)), AGGREGATED_METADATA_PATH);

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertNull(response.getBody());
        }

        @Test
        void givenAggregationEnabledAndIssuerNotConfigured_whenGetAggregatedMetadata_thenReturn404() {
            ResponseEntity<ProtectedResourceMetadata> response = call(
                controller("", EXTERNAL_URL, aggregation(true)), AGGREGATED_METADATA_PATH);

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertNull(response.getBody());
        }

        @Test
        void givenAggregationEnabled_whenGetMetadataOfASubPath_thenServiceDiscoveryIsUsed() {
            when(discoveryClient.getInstances("gateway")).thenReturn(Flux.empty());
            ProtectedResourceMetadataController metadataController =
                controller(ISSUER, EXTERNAL_URL, aggregation(true));

            ResponseEntity<ProtectedResourceMetadata> response = call(
                metadataController, "/.well-known/oauth-protected-resource/gateway/api/v1/mcp/extra");

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        }

    }

}
