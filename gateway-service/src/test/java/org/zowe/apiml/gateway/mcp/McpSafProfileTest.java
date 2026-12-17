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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zowe.apiml.gateway.mcp.McpSafProfile.Kind;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpSafProfileTest {

    private static final String PREFIX = "APIML.";

    @ParameterizedTest
    @CsvSource({
        "mcpservice, weather, APIML.MCP.MCPSERVICE.WEATHER",
        "MCPService, Weather, APIML.MCP.MCPSERVICE.WEATHER",
        "mcp.service/one, com.example/weather.get, APIML.MCP.MCP_SERVICE_ONE.COM_EXAMPLE_WEATHER_GET",
        "svc, tool@1#2$3_4-5, APIML.MCP.SVC.TOOL@1#2$3_4-5",
        "svc, tool with spaces, APIML.MCP.SVC.TOOL_WITH_SPACES",
        "svc, resource, APIML.MCP.SVC.RESOURCE"
    })
    void givenToolTarget_whenNameBuilt_thenUpperCaseAndMappedToSafeCharacters(
        String serviceId,
        String tool,
        String expected
    ) {
        assertEquals(Optional.of(expected), McpSafProfile.name(PREFIX, serviceId, Kind.TOOL, tool));
    }

    @Test
    void givenUnicodeToolName_whenNameBuilt_thenNonAsciiCharactersAreMapped() {
        assertEquals(Optional.of("APIML.MCP.SVC.WETTER-_BER"),
            McpSafProfile.name(PREFIX, "svc", Kind.TOOL, "wetter-\u00fcber"));
        assertEquals(Optional.of("APIML.MCP.SVC.STRASSE"),
            McpSafProfile.name(PREFIX, "svc", Kind.TOOL, "stra\u00dfe"));
        assertEquals(Optional.of("APIML.MCP.SVC.EMOJI__TOOL"),
            McpSafProfile.name(PREFIX, "svc", Kind.TOOL, "emoji\uD83D\uDE00tool"));
    }

    @Test
    void givenConfiguredPrefix_whenNameBuilt_thenPrefixIsKept() {
        assertEquals(Optional.of("ZOS.MCP.SVC.WEATHER"),
            McpSafProfile.name("ZOS.", "svc", Kind.TOOL, "weather"));
        assertEquals(Optional.of("MCP.SVC.WEATHER"),
            McpSafProfile.name(null, "svc", Kind.TOOL, "weather"));
    }

    @Test
    void givenResourceTarget_whenNameBuilt_thenResourceSegmentAndMappedUriAreUsed() {
        assertEquals(Optional.of("APIML.MCP.SVC.RESOURCE.ZOSMF_RESTFILES_DS_X_1"),
            McpSafProfile.name(PREFIX, "svc", Kind.RESOURCE, "zosmf/restfiles/ds?x=1"));
    }

    @Test
    void givenPromptTarget_whenNameBuilt_thenPromptSegmentAndMappedNameAreUsed() {
        assertEquals(Optional.of("APIML.MCP.SVC.PROMPT.MY-PROMPT_1"),
            McpSafProfile.name(PREFIX, "svc", Kind.PROMPT, "my-prompt/1"));
    }

    @Test
    void givenProfileWithMaximumLength_whenNameBuilt_thenItIsAccepted() {
        String tool = "a".repeat(232);

        Optional<String> name = McpSafProfile.name(PREFIX, "svc", Kind.TOOL, tool);

        assertEquals(246, name.orElseThrow().length());
        assertTrue(name.get().startsWith("APIML.MCP.SVC."));
    }

    @Test
    void givenProfileLongerThanMaximumLength_whenNameBuilt_thenItIsDenied() {
        String tool = "a".repeat(233);

        assertTrue(McpSafProfile.name(PREFIX, "svc", Kind.TOOL, tool).isEmpty());
    }

    @Test
    void givenResourceProfileLongerThanMaximumLength_whenNameBuilt_thenItIsDenied() {
        String uri = "a".repeat(224);

        assertTrue(McpSafProfile.name(PREFIX, "svc", Kind.RESOURCE, uri).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "svc, file:///a/b.txt, APIML.MCP.SVC.RESOURCE.FILE____A_B_TXT",
        "svc, zos://dataset/USER.JCL(MEMBER), APIML.MCP.SVC.RESOURCE.ZOS___DATASET_USER_JCL_MEMBER_",
        "MCPService, file:///a/b.txt, APIML.MCP.MCPSERVICE.RESOURCE.FILE____A_B_TXT"
    })
    void givenResourceUri_whenNameBuilt_thenResourceSegmentAndMappedUriAreUsed(
        String serviceId,
        String uri,
        String expected
    ) {
        assertEquals(Optional.of(expected), McpSafProfile.name(PREFIX, serviceId, Kind.RESOURCE, uri));
    }

    @ParameterizedTest
    @CsvSource({
        "svc, greeting, APIML.MCP.SVC.PROMPT.GREETING",
        "MCPService, Admin-Prompt, APIML.MCP.MCPSERVICE.PROMPT.ADMIN-PROMPT",
        "svc, prompt@1#2$3_4-5, APIML.MCP.SVC.PROMPT.PROMPT@1#2$3_4-5",
        "svc, greet with spaces, APIML.MCP.SVC.PROMPT.GREET_WITH_SPACES"
    })
    void givenPromptName_whenNameBuilt_thenPromptSegmentAndMappedNameAreUsed(
        String serviceId,
        String prompt,
        String expected
    ) {
        assertEquals(Optional.of(expected), McpSafProfile.name(PREFIX, serviceId, Kind.PROMPT, prompt));
    }

    @Test
    void givenUnicodeResourceUri_whenNameBuilt_thenNonAsciiCharactersAreMapped() {
        assertEquals(Optional.of("APIML.MCP.SVC.RESOURCE.ZOS___DATASET__N_CODE"),
            McpSafProfile.name(PREFIX, "svc", Kind.RESOURCE, "zos://dataset/\u00dcn\u00efcode"));
    }

    @Test
    void givenUnicodePromptName_whenNameBuilt_thenNonAsciiCharactersAreMapped() {
        assertEquals(Optional.of("APIML.MCP.SVC.PROMPT.P__LI___LU_OU_K_"),
            McpSafProfile.name(PREFIX, "svc", Kind.PROMPT, "P\u0159\u00edli\u0161 \u017elu\u0165ou\u010dk\u00fd"));
    }

    @Test
    void givenResourceProfileAtMaximumLength_whenNameBuilt_thenItIsAcceptedAndLongerIsDenied() {
        assertEquals(Optional.of("APIML.MCP.SVC.RESOURCE." + "A".repeat(223)),
            McpSafProfile.name(PREFIX, "svc", Kind.RESOURCE, "a".repeat(223)));
        assertTrue(McpSafProfile.name(PREFIX, "svc", Kind.RESOURCE, "a".repeat(224)).isEmpty());
    }

    @Test
    void givenPromptProfileAtMaximumLength_whenNameBuilt_thenItIsAcceptedAndLongerIsDenied() {
        assertEquals(Optional.of("APIML.MCP.SVC.PROMPT." + "A".repeat(225)),
            McpSafProfile.name(PREFIX, "svc", Kind.PROMPT, "a".repeat(225)));
        assertTrue(McpSafProfile.name(PREFIX, "svc", Kind.PROMPT, "a".repeat(226)).isEmpty());
    }

    @Test
    void givenLongResourceUri_whenNameBuilt_thenItIsDenied() {
        assertTrue(McpSafProfile.name(PREFIX, "svc", Kind.RESOURCE,
            "zos://dataset/" + "A".repeat(240) + "/member").isEmpty());
    }

    @Test
    void givenMissingTargetParts_whenNameBuilt_thenItIsDenied() {
        assertTrue(McpSafProfile.name(PREFIX, "svc", Kind.TOOL, null).isEmpty());
        assertTrue(McpSafProfile.name(PREFIX, "svc", Kind.TOOL, "   ").isEmpty());
        assertTrue(McpSafProfile.name(PREFIX, null, Kind.TOOL, "weather").isEmpty());
        assertTrue(McpSafProfile.name(PREFIX, " ", Kind.TOOL, "weather").isEmpty());
        assertTrue(McpSafProfile.name(PREFIX, "svc", null, "weather").isEmpty());
    }

}
