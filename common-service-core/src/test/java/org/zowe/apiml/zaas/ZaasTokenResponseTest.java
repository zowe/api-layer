/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Both directions of the backward compatibility of the optional agent identity of the ZAAS
 * scheme response: a gateway without the field ignores it, a gateway with the field tolerates
 * a response of a ZAAS that does not send it.
 */
class ZaasTokenResponseTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void givenResponseWithoutAgentId_whenSerialized_thenAgentIdIsAbsent() throws JsonProcessingException {
        String json = MAPPER.writeValueAsString(ZaasTokenResponse.builder().cookieName("apimlAuthenticationToken").token("token").build());

        assertFalse(json.contains("agentId"), json);
        assertTrue(json.contains("\"token\":\"token\""), json);
    }

    @Test
    void givenResponseWithAgentId_whenSerializedAndDeserialized_thenAgentIdIsKept() throws JsonProcessingException {
        String json = MAPPER.writeValueAsString(ZaasTokenResponse.builder().token("token").agentId("agent-client").build());

        assertTrue(json.contains("\"agentId\":\"agent-client\""), json);
        assertEquals("agent-client", MAPPER.readValue(json, ZaasTokenResponse.class).getAgentId());
    }

    @Test
    void givenResponseOfOlderZaas_whenDeserialized_thenAgentIdIsNull() throws JsonProcessingException {
        ZaasTokenResponse response = MAPPER.readValue("{\"cookieName\":\"apimlAuthenticationToken\",\"token\":\"token\"}", ZaasTokenResponse.class);

        assertEquals("token", response.getToken());
        assertNull(response.getAgentId());
    }

    @Test
    void givenResponseWithUnknownField_whenDeserialized_thenUnknownFieldIsIgnored() throws JsonProcessingException {
        ZaasTokenResponse response = MAPPER.readValue(
            "{\"token\":\"token\",\"agentId\":\"agent-client\",\"futureField\":\"value\"}", ZaasTokenResponse.class);

        assertEquals("token", response.getToken());
        assertEquals("agent-client", response.getAgentId());
    }

    @Test
    void givenResponseWithUserId_whenSerialized_thenUserIdIsIncluded() throws JsonProcessingException {
        String json = MAPPER.writeValueAsString(
            ZaasTokenResponse.builder().cookieName("apimlAuthenticationToken").token("token").userId("USER1").build());

        assertTrue(json.contains("\"userId\":\"USER1\""), json);
    }

    @Test
    void givenResponseWithoutUserId_whenSerialized_thenUserIdIsAbsent() throws JsonProcessingException {
        String json = MAPPER.writeValueAsString(ZaasTokenResponse.builder().token("token").build());

        assertFalse(json.contains("userId"), json);
    }

    @Test
    void givenResponseOfOlderZaasWithoutUserId_whenDeserialized_thenUserIdIsNull() throws JsonProcessingException {
        ZaasTokenResponse response = MAPPER.readValue(
            "{\"cookieName\":\"apimlAuthenticationToken\",\"token\":\"token\"}", ZaasTokenResponse.class);

        assertEquals("token", response.getToken());
        assertNull(response.getUserId());
    }

    @Test
    void givenResponseWithUserId_whenDeserialized_thenUserIdIsKept() throws JsonProcessingException {
        ZaasTokenResponse response = MAPPER.readValue(
            "{\"cookieName\":\"apimlAuthenticationToken\",\"token\":\"token\",\"userId\":\"USER1\"}",
            ZaasTokenResponse.class);

        assertEquals("token", response.getToken());
        assertEquals("USER1", response.getUserId());
    }

    @Test
    void givenResponseWithUserId_whenReadByGatewayWithoutUserIdField_thenFieldIsIgnored() throws JsonProcessingException {
        ObjectMapper legacyMapper = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        LegacyZaasTokenResponse response = legacyMapper.readValue(
            "{\"cookieName\":\"apimlAuthenticationToken\",\"token\":\"token\","
                + "\"agentId\":\"agent-client\",\"userId\":\"USER1\"}",
            LegacyZaasTokenResponse.class);

        assertEquals("token", response.token);
        assertEquals("agent-client", response.agentId);
    }

    /**
     * Response of a ZAAS scheme endpoint as an older Gateway without the optional user id
     * field reads it.
     */
    static class LegacyZaasTokenResponse {

        public String cookieName;
        public String headerName;
        public String token;
        public String agentId;

    }

}
