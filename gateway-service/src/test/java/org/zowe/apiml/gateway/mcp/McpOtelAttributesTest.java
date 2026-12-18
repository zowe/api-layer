/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.zowe.apiml.gateway.filters.McpMessageFilterFactory;
import org.zowe.apiml.product.opentelemetry.OtelRequestContext;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpOtelAttributesTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private GatewayFilter messageFilter() {
        return new McpMessageFilterFactory(
            new McpMessageProperties(1048576, ""),
            objectMapper
        ).apply(new McpMessageFilterFactory.Config());
    }

    private static MockServerWebExchange post(String body) {
        return MockServerWebExchange.from(MockServerHttpRequest.post("/mcpservice/mcp")
            .contentType(MediaType.APPLICATION_JSON)
            .header(McpMessage.SESSION_ID_HEADER, "session-1")
            .header(McpMessage.PROTOCOL_VERSION_HEADER, "2025-11-25")
            .body(body));
    }

    private void run(MockServerWebExchange exchange) {
        messageFilter().filter(exchange, ex -> Mono.empty()).block();
    }

    private JsonNode attributes(MockServerWebExchange exchange) {
        OtelRequestContext context =
            (OtelRequestContext) exchange.getAttributes().get(OtelRequestContext.OTEL_CONTEXT);
        assertTrue(context != null, "the MCP OTel context must be created");
        try {
            return objectMapper.readTree(context.toString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void givenToolsCallRequest_whenParsed_thenAllOtelAttributesAreRecorded() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
            + "\"params\":{\"name\":\"weather\",\"arguments\":{\"city\":\"Prague\"}}}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("tools/call", attributes.get("mcp.method.name").asText());
        assertEquals("session-1", attributes.get("mcp.session.id").asText());
        assertEquals("2025-11-25", attributes.get("mcp.protocol.version").asText());
        assertEquals("7", attributes.get("jsonrpc.request.id").asText());
        assertEquals("weather", attributes.get("gen_ai.tool.name").asText());
        assertFalse(attributes.toString().contains("Prague"),
            "tool arguments must never be recorded in OTel attributes");
        assertFalse(attributes.toString().contains("arguments"),
            "tool arguments must never be recorded in OTel attributes");
    }

    @Test
    void givenToolsCallWithStringId_whenParsed_thenRequestIdIsStoredUnquoted() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":\"call-1\","
            + "\"method\":\"tools/call\",\"params\":{\"name\":\"weather\"}}");

        run(exchange);

        assertEquals("call-1", attributes(exchange).get("jsonrpc.request.id").asText());
    }

    @Test
    void givenNonToolsCallRequest_whenParsed_thenToolNameAttributeIsAbsent() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":\"req-9\","
            + "\"method\":\"tools/list\"}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("tools/list", attributes.get("mcp.method.name").asText());
        assertEquals("req-9", attributes.get("jsonrpc.request.id").asText());
        assertEquals("session-1", attributes.get("mcp.session.id").asText());
        assertEquals("2025-11-25", attributes.get("mcp.protocol.version").asText());
        assertFalse(attributes.has("gen_ai.tool.name"),
            "gen_ai.tool.name is only recorded for tools/call: " + attributes);
    }

    @Test
    void givenToolsCallWithoutToolName_whenParsed_thenToolNameAttributeIsAbsent() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":3,"
            + "\"method\":\"tools/call\",\"params\":{}}");

        run(exchange);

        assertFalse(attributes(exchange).has("gen_ai.tool.name"));
    }

    @Test
    void givenNotification_whenParsed_thenMethodIsRecordedWithoutRequestId() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("notifications/initialized", attributes.get("mcp.method.name").asText());
        assertFalse(attributes.has("jsonrpc.request.id"));
        assertFalse(attributes.has("gen_ai.tool.name"));
    }

    @Test
    void givenNonMcpRequest_whenFilterRuns_thenNoMcpOtelAttributesAreRecorded() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.method(HttpMethod.GET, "/mcpservice/mcp").build());

        run(exchange);

        assertNull(exchange.getAttributes().get(OtelRequestContext.OTEL_CONTEXT),
            "a request the MCP filter does not parse must not set MCP OTel attributes");
    }

    @Test
    void givenResourcesReadRequest_whenParsed_thenResourceUriIsRecorded() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"resources/read\","
            + "\"params\":{\"uri\":\"file:///a/b.txt\"}}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("resources/read", attributes.get("mcp.method.name").asText());
        assertEquals("11", attributes.get("jsonrpc.request.id").asText());
        assertEquals("file:///a/b.txt", attributes.get("mcp.resource.uri").asText());
        assertFalse(attributes.has("gen_ai.prompt.name"), attributes.toString());
        assertFalse(attributes.has("gen_ai.tool.name"), attributes.toString());
    }

    @Test
    void givenResourcesSubscribeRequest_whenParsed_thenResourceUriIsRecorded() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"resources/subscribe\","
            + "\"params\":{\"uri\":\"zos://dataset/USER.JCL(MEMBER)\"}}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("resources/subscribe", attributes.get("mcp.method.name").asText());
        assertEquals("zos://dataset/USER.JCL(MEMBER)", attributes.get("mcp.resource.uri").asText());
        assertFalse(attributes.has("gen_ai.prompt.name"), attributes.toString());
    }

    @Test
    void givenResourcesReadWithoutUri_whenParsed_thenResourceUriAttributeIsAbsent() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"resources/read\","
            + "\"params\":{}}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("resources/read", attributes.get("mcp.method.name").asText());
        assertFalse(attributes.has("mcp.resource.uri"), attributes.toString());
    }

    @Test
    void givenPromptsGetRequest_whenParsed_thenPromptNameIsRecorded() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":14,\"method\":\"prompts/get\","
            + "\"params\":{\"name\":\"greeting\",\"arguments\":{\"who\":\"Prague\"}}}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("prompts/get", attributes.get("mcp.method.name").asText());
        assertEquals("14", attributes.get("jsonrpc.request.id").asText());
        assertEquals("greeting", attributes.get("gen_ai.prompt.name").asText());
        assertFalse(attributes.has("mcp.resource.uri"), attributes.toString());
        assertFalse(attributes.toString().contains("Prague"),
            "prompt arguments must never be recorded in OTel attributes");
    }

    @Test
    void givenPromptsGetWithoutName_whenParsed_thenPromptNameAttributeIsAbsent() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":15,\"method\":\"prompts/get\","
            + "\"params\":{}}");

        run(exchange);

        assertFalse(attributes(exchange).has("gen_ai.prompt.name"));
    }

    @Test
    void givenCompletionWithPromptRef_whenParsed_thenNoResourceOrPromptAttributeIsRecorded() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":16,\"method\":\"completion/complete\","
            + "\"params\":{\"ref\":{\"type\":\"ref/prompt\",\"name\":\"greeting\"},"
            + "\"argument\":{\"name\":\"who\",\"value\":\"x\"}}}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("completion/complete", attributes.get("mcp.method.name").asText());
        assertFalse(attributes.has("gen_ai.prompt.name"), attributes.toString());
        assertFalse(attributes.has("mcp.resource.uri"), attributes.toString());
    }

    @Test
    void givenToolsCallRequest_whenParsed_thenNoResourceOrPromptAttributeIsRecorded() {
        MockServerWebExchange exchange = post("{\"jsonrpc\":\"2.0\",\"id\":17,\"method\":\"tools/call\","
            + "\"params\":{\"name\":\"weather\"}}");

        run(exchange);

        JsonNode attributes = attributes(exchange);
        assertEquals("weather", attributes.get("gen_ai.tool.name").asText());
        assertFalse(attributes.has("mcp.resource.uri"), attributes.toString());
        assertFalse(attributes.has("gen_ai.prompt.name"), attributes.toString());
    }

}
