/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class McpMockControllerTest {

    private static final String MCP_PATH = "/mcp";
    private static final String SESSION_HEADER = "Mcp-Session-Id";
    private static final String PROTOCOL_HEADER = "MCP-Protocol-Version";
    private static final String PROTOCOL_VERSION = "2025-11-25";
    private static final String INITIALIZE_BODY = """
        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"test-client","version":"1.0.0"}}}
        """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new McpMockController(new McpMockServer(objectMapper))).build();
    }

    private String initialize() throws Exception {
        MvcResult result = mockMvc.perform(post(MCP_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .content(INITIALIZE_BODY))
            .andExpect(status().isOk())
            .andExpect(header().exists(SESSION_HEADER))
            .andReturn();
        return result.getResponse().getHeader(SESSION_HEADER);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postRequest(String sessionId, String body) {
        var builder = post(MCP_PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
            .header(PROTOCOL_HEADER, PROTOCOL_VERSION)
            .content(body);
        if (sessionId != null) {
            builder.header(SESSION_HEADER, sessionId);
        }
        return builder;
    }

    @Nested
    class WhenInitializeRequested {

        @Test
        void givenInitializeRequest_thenSessionIdIsIssuedAndResultDescribesServer() throws Exception {
            mockMvc.perform(post(MCP_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                    .content(INITIALIZE_BODY))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().exists(SESSION_HEADER))
                .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.result.protocolVersion").value(PROTOCOL_VERSION))
                .andExpect(jsonPath("$.result.capabilities.tools").exists())
                .andExpect(jsonPath("$.result.capabilities.resources").exists())
                .andExpect(jsonPath("$.result.capabilities.prompts").exists())
                .andExpect(jsonPath("$.result.serverInfo.name").value("apiml-mock-mcp"))
                .andExpect(jsonPath("$.result.serverInfo.version").exists());
        }

        @Test
        void givenNewSessionFromInitialize_thenItCanBeUsedForAnotherRequest() throws Exception {
            String sessionId = initialize();

            assertThat(sessionId, notNullValue());
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").exists());
        }

        @Test
        void givenTwoInitializeRequests_thenEachIssuesItsOwnSession() throws Exception {
            String first = initialize();
            String second = initialize();

            assertThat(first, not(second));
        }

    }

    @Nested
    class WhenSessionRequired {

        @Test
        void givenRequestWithoutSessionId_thenAnswerIs400() throws Exception {
            mockMvc.perform(postRequest(null, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32600));
        }

        @Test
        void givenRequestWithUnknownSessionId_thenAnswerIs404() throws Exception {
            mockMvc.perform(postRequest("no-such-session", "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value(-32600));
        }

        @Test
        void givenInitializedNotification_thenAnswerIs202WithoutBody() throws Exception {
            String sessionId = initialize();

            MvcResult result = mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"))
                .andExpect(status().isAccepted())
                .andReturn();

            assertThat(result.getResponse().getContentAsString(), is(""));
        }

        @Test
        void givenDeleteWithKnownSession_thenSessionEnds() throws Exception {
            String sessionId = initialize();

            mockMvc.perform(delete(MCP_PATH).header(SESSION_HEADER, sessionId))
                .andExpect(status().isNoContent());

            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}"))
                .andExpect(status().isNotFound());
        }

        @Test
        void givenDeleteWithUnknownSession_thenAnswerIs404() throws Exception {
            mockMvc.perform(delete(MCP_PATH).header(SESSION_HEADER, "no-such-session"))
                .andExpect(status().isNotFound());
        }

        @Test
        void givenDeleteWithoutSession_thenAnswerIs400() throws Exception {
            mockMvc.perform(delete(MCP_PATH))
                .andExpect(status().isBadRequest());
        }

        @Test
        void givenDeleteTwice_thenSecondAnswerIs404() throws Exception {
            String sessionId = initialize();

            mockMvc.perform(delete(MCP_PATH).header(SESSION_HEADER, sessionId))
                .andExpect(status().isNoContent());
            mockMvc.perform(delete(MCP_PATH).header(SESSION_HEADER, sessionId))
                .andExpect(status().isNotFound());
        }

    }

    @Nested
    class WhenMethodCalled {

        private String sessionId;

        @BeforeEach
        void openSession() throws Exception {
            sessionId = initialize();
        }

        @Test
        void givenPing_thenEmptyResultIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":\"ping-1\",\"method\":\"ping\"}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                .andExpect(jsonPath("$.id").value("ping-1"))
                .andExpect(jsonPath("$.result").isMap())
                .andExpect(jsonPath("$.result").isEmpty());
        }

        @Test
        void givenToolsList_thenFourToolsWithInputSchemaAreReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools.length()").value(4))
                .andExpect(jsonPath("$.result.tools[*].name", containsInAnyOrder("echo", "whoami", "restricted_tool", "sse_echo")))
                .andExpect(jsonPath("$.result.tools[0].inputSchema.type").exists())
                .andExpect(jsonPath("$.result.tools[0].description").exists());
        }

        @Test
        void givenToolsCallEcho_thenTextIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"hello mcp\"}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(3))
                .andExpect(jsonPath("$.result.content[0].type").value("text"))
                .andExpect(jsonPath("$.result.content[0].text").value("hello mcp"));
        }

        @Test
        void givenToolsCallWhoami_thenHeaderNamesAndAgentIdValueAreReturned() throws Exception {
            MvcResult result = mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"whoami\",\"arguments\":{}}}")
                    .header("Authorization", "Bearer super-secret-token")
                    .header("X-Custom-Header", "custom-secret-value")
                    .header("X-Zowe-Agent-Id", "agent-42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content[0].type").value("text"))
                .andReturn();

            String response = result.getResponse().getContentAsString();
            assertThat(response, not(containsString("super-secret-token")));
            assertThat(response, not(containsString("custom-secret-value")));

            String whoami = objectMapper.readTree(response).at("/result/content/0/text").asText();
            JsonNode whoamiNode = objectMapper.readTree(whoami);
            assertThat(whoamiNode.get("xZoweAgentId").asText(), is("agent-42"));
            List<String> headerNames = new ArrayList<>();
            whoamiNode.get("headers").forEach(node -> headerNames.add(node.asText()));
            assertThat(headerNames, hasItems("authorization", "x-custom-header", "x-zowe-agent-id"));
        }

        @Test
        void givenToolsCallWhoamiWithoutAgentId_thenAgentIdIsNull() throws Exception {
            MvcResult result = mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"whoami\",\"arguments\":{}}}"))
                .andExpect(status().isOk())
                .andReturn();

            String whoami = objectMapper.readTree(result.getResponse().getContentAsString()).at("/result/content/0/text").asText();
            assertThat(objectMapper.readTree(whoami).get("xZoweAgentId").isNull(), is(true));
        }

        @Test
        void givenToolsCallRestrictedTool_thenResultIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"restricted_tool\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content[0].type").value("text"))
                .andExpect(jsonPath("$.result.content[0].text").exists());
        }

        @Test
        void givenToolsCallSseEcho_thenSingleEventStreamCarriesTheResponse() throws Exception {
            MvcResult result = mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"sse_echo\",\"arguments\":{\"text\":\"over sse\"}}}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn();

            String body = result.getResponse().getContentAsString();
            assertThat(body, containsString("event: message\n"));
            String[] lines = body.split("\n");
            assertThat(lines[1], containsString("data: "));
            JsonNode response = objectMapper.readTree(lines[1].substring("data: ".length()));
            assertThat(response.get("jsonrpc").asText(), is("2.0"));
            assertThat(response.get("id").asInt(), is(6));
            assertThat(response.at("/result/content/0/type").asText(), is("text"));
            assertThat(response.at("/result/content/0/text").asText(), is("over sse"));
        }

        @Test
        void givenToolsCallUnknownTool_thenInvalidParamsErrorIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"no_such_tool\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602))
                .andExpect(jsonPath("$.result").doesNotExist());
        }

        @Test
        void givenToolsCallWithoutName_thenInvalidParamsErrorIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602));
        }

        @Test
        void givenResourcesList_thenResourceIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"resources/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resources[0].uri").value(McpMockServer.WHOAMI_RESOURCE_URI))
                .andExpect(jsonPath("$.result.resources[0].name").exists())
                .andExpect(jsonPath("$.result.resources[0].mimeType").value("application/json"));
        }

        @Test
        void givenResourcesRead_thenContentWithHeaderNamesIsReturned() throws Exception {
            MvcResult result = mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"resources/read\",\"params\":{\"uri\":\"" + McpMockServer.WHOAMI_RESOURCE_URI + "\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.contents[0].uri").value(McpMockServer.WHOAMI_RESOURCE_URI))
                .andReturn();

            String text = objectMapper.readTree(result.getResponse().getContentAsString())
                .at("/result/contents/0/text").asText();
            assertThat(objectMapper.readTree(text).get("headers").isArray(), is(true));
        }

        @Test
        void givenResourcesReadUnknownUri_thenResourceNotFoundErrorIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"resources/read\",\"params\":{\"uri\":\"mcpmock://unknown\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32002));
        }

        @Test
        void givenPromptsList_thenPromptIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"prompts/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.prompts[0].name").value("greet"))
                .andExpect(jsonPath("$.result.prompts[0].arguments[0].name").value("name"));
        }

        @Test
        void givenPromptsGet_thenMessagesAreReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"prompts/get\",\"params\":{\"name\":\"greet\",\"arguments\":{\"name\":\"Jakub\"}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.messages[0].role").value("user"))
                .andExpect(jsonPath("$.result.messages[0].content.type").value("text"))
                .andExpect(jsonPath("$.result.messages[0].content.text").value("Hello, Jakub!"));
        }

        @Test
        void givenPromptsGetUnknownPrompt_thenInvalidParamsErrorIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId,
                    "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"prompts/get\",\"params\":{\"name\":\"no_such_prompt\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602));
        }

        @Test
        void givenUnknownMethod_thenMethodNotFoundErrorIsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"sampling/createMessage\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32601))
                .andExpect(jsonPath("$.id").value(12));
        }

        @Test
        void givenStringId_thenIdIsEchoedAsString() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"ping\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("abc"));
        }

        @Test
        void givenGetRequest_thenMethodIsNotAllowed() throws Exception {
            mockMvc.perform(get(MCP_PATH).accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isMethodNotAllowed());
        }

    }

    @Nested
    class WhenInvalidJsonRpcReceived {

        private String sessionId;

        @BeforeEach
        void openSession() throws Exception {
            sessionId = initialize();
        }

        @Test
        void givenMalformedJson_thenParseError400IsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":1,"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32700))
                .andExpect(content().string(containsString("\"id\":null")));
        }

        @Test
        void givenEmptyBody_thenParseError400IsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32700));
        }

        @Test
        void givenJsonArrayBatch_thenInvalidRequest400IsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32600));
        }

        @Test
        void givenWrongJsonRpcVersion_thenInvalidRequest400IsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"1.0\",\"id\":1,\"method\":\"ping\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32600));
        }

        @Test
        void givenMissingMethod_thenInvalidRequest400IsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32600));
        }

        @Test
        void givenNonScalarId_thenInvalidRequest400IsReturned() throws Exception {
            mockMvc.perform(postRequest(sessionId, "{\"jsonrpc\":\"2.0\",\"id\":{\"a\":1},\"method\":\"ping\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32600));
        }

        @Test
        void givenUnsupportedProtocolVersionHeader_thenRequestIsRejected() throws Exception {
            mockMvc.perform(post(MCP_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                    .header(SESSION_HEADER, sessionId)
                    .header(PROTOCOL_HEADER, "2000-01-01")
                    .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32600));
        }

    }

}
