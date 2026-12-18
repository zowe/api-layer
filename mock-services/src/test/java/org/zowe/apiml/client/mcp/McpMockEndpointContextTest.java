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

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.zowe.apiml.MockServicesApplication;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Boots the real mock-services application context (the main application class and its own
 * configuration), so that every bean the MCP endpoint needs, including
 * {@link McpMockServer}, must be satisfiable by Spring Boot's auto-configuration.
 */
@SpringBootTest(classes = MockServicesApplication.class)
@AutoConfigureMockMvc
class McpMockEndpointContextTest {

    private static final String INITIALIZE_BODY = """
        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"context-test","version":"1.0.0"}}}
        """;
    private static final String TOOLS_LIST_BODY = """
        {"jsonrpc":"2.0","id":2,"method":"tools/list"}
        """;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void givenRealApplicationContext_whenMcpEndpointInitializedAndToolsListed_thenItAnswers() throws Exception {
        MvcResult initialize = mockMvc.perform(post(McpMockController.MCP_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .content(INITIALIZE_BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.jsonrpc").value("2.0"))
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.result.protocolVersion").value(McpMockServer.PROTOCOL_VERSION))
            .andReturn();

        String sessionId = initialize.getResponse().getHeader(McpMockServer.SESSION_ID_HEADER);
        assertThat(sessionId, notNullValue());

        mockMvc.perform(post(McpMockController.MCP_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .header(McpMockServer.SESSION_ID_HEADER, sessionId)
                .header(McpMockServer.PROTOCOL_VERSION_HEADER, McpMockServer.PROTOCOL_VERSION)
                .content(TOOLS_LIST_BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(2))
            .andExpect(jsonPath("$.result.tools[*].name", hasItems("echo", "whoami", "restricted_tool", "sse_echo")));
    }

}
