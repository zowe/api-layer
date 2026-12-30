/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.product.eureka.DomainAllowListMetadataException;
import org.zowe.apiml.registry.RegistrationRejectedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The registration failures as HTTP responses.
 * <p>
 * Both the domain allow-list refusal and an interceptor's explicit rejection have to answer 400 with the shared
 * message rendered as JSON - enablers switch on the status and show the message, and returning 500 would make them
 * retry a request that can never succeed. A malformed payload is a 400 with no body.
 */
class RegistryExceptionHandlerTest {

    private static final String MESSAGE_KEY = "org.zowe.apiml.common.metadataNotAllowedInRegistration";

    private MessageService messageService;
    private MockMvc mvc;

    @RestController
    static class ThrowingController {

        @GetMapping("/throw/domain")
        String domain() {
            throw new DomainAllowListMetadataException("https://evil.example not in the allowed domains");
        }

        @GetMapping("/throw/rejected")
        String rejected() {
            throw new RegistrationRejectedException("registration refused by interceptor");
        }

        @GetMapping("/throw/illegal")
        String illegal() {
            throw new IllegalArgumentException("instanceId is missing");
        }

    }

    @BeforeEach
    void setUp() {
        messageService = YamlMessageServiceInstance.getInstance();
        messageService.loadMessages("/core-log-messages.yml");
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
            .setControllerAdvice(new RegistryExceptionHandler(messageService))
            .build();
    }

    @Test
    @DisplayName("a disallowed metadata domain answers 400 with the metadata message as JSON")
    void disallowedDomainRendersTheMetadataMessage() throws Exception {
        String body = mvc.perform(get("/throw/domain"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(1, json.get("messages").size());
        assertEquals(MESSAGE_KEY, json.get("messages").get(0).get("messageKey").asText());
        assertEquals("WARNING", json.get("messages").get(0).get("messageType").asText());
    }

    @Test
    @DisplayName("a registration rejected by an interceptor answers 400 with the same message as JSON")
    void rejectedRegistrationRendersTheMetadataMessage() throws Exception {
        String body = mvc.perform(get("/throw/rejected"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(1, json.get("messages").size());
        assertEquals(MESSAGE_KEY, json.get("messages").get(0).get("messageKey").asText());
    }

    @Test
    @DisplayName("a malformed payload answers 400 with no body, so the enabler does not retry")
    void malformedPayloadAnswersAnEmptyBadRequest() throws Exception {
        String body = mvc.perform(get("/throw/illegal"))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString();

        assertEquals("", body);
    }

    @Test
    @DisplayName("the handler methods themselves answer 400 and a JSON content type")
    void handlerMethodsAnswerBadRequestWithJson() {
        RegistryExceptionHandler handler = new RegistryExceptionHandler(messageService);

        ResponseEntity<ApiMessageView> domain =
            handler.handleDisallowedDomain(new DomainAllowListMetadataException("nope"));
        assertEquals(HttpStatus.BAD_REQUEST, domain.getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, domain.getHeaders().getContentType());
        assertNotNull(domain.getBody());
        assertEquals(MESSAGE_KEY, domain.getBody().getMessages().get(0).getMessageKey());

        ResponseEntity<ApiMessageView> rejected =
            handler.handleRejectedRegistration(new RegistrationRejectedException("nope"));
        assertEquals(HttpStatus.BAD_REQUEST, rejected.getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, rejected.getHeaders().getContentType());
        assertNotNull(rejected.getBody());
        assertEquals(MESSAGE_KEY, rejected.getBody().getMessages().get(0).getMessageKey());

        ResponseEntity<Void> malformed = handler.handleMalformedPayload(new IllegalArgumentException("bad"));
        assertEquals(HttpStatus.BAD_REQUEST, malformed.getStatusCode());
        assertNull(malformed.getBody());
    }

}
