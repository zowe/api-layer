/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.ticket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Both directions of the backward compatibility of the optional agent identity of the PassTicket
 * scheme response.
 */
class TicketResponseTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void givenResponseWithoutAgentId_whenSerialized_thenAgentIdIsAbsent() throws JsonProcessingException {
        String json = MAPPER.writeValueAsString(TicketResponse.builder().userId("USER").ticket("ticket").build());

        assertFalse(json.contains("agentId"), json);
    }

    @Test
    void givenResponseWithAgentId_whenSerializedAndDeserialized_thenAgentIdIsKept() throws JsonProcessingException {
        String json = MAPPER.writeValueAsString(TicketResponse.builder().ticket("ticket").agentId("agent-client").build());

        assertTrue(json.contains("\"agentId\":\"agent-client\""), json);
        assertEquals("agent-client", MAPPER.readValue(json, TicketResponse.class).getAgentId());
    }

    @Test
    void givenResponseOfOlderZaas_whenDeserialized_thenAgentIdIsNull() throws JsonProcessingException {
        TicketResponse response = MAPPER.readValue("{\"userId\":\"USER\",\"ticket\":\"ticket\"}", TicketResponse.class);

        assertEquals("ticket", response.getTicket());
        assertNull(response.getAgentId());
    }

    @Test
    void givenResponseWithUnknownField_whenDeserialized_thenUnknownFieldIsIgnored() throws JsonProcessingException {
        TicketResponse response = MAPPER.readValue(
            "{\"ticket\":\"ticket\",\"agentId\":\"agent-client\",\"futureField\":\"value\"}", TicketResponse.class);

        assertEquals("agent-client", response.getAgentId());
    }

}
