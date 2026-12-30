/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatusCode;
import org.zowe.apiml.product.discovery.StaticRegistrationResult;
import org.zowe.apiml.discovery.staticdef.StaticServicesRegistrationService;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.ServiceInstance;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class StaticDefinitionsRefreshRestControllerTest {

    private static final ObjectMapper PLAIN_MAPPER = new ObjectMapper();

    @Mock
    private StaticServicesRegistrationService service;

    @InjectMocks
    private StaticDefinitionsRefreshRestController controller;

    @Nested
    class GivenRegistry {

        @Test
        void whenList_thenComplete() {
            when(service.getStaticInstances()).thenReturn(List.of(instance()));

            StepVerifier.create(controller.list())
                .expectNextMatches(entity -> {
                    if (!entity.getStatusCode().isSameCodeAs(HttpStatusCode.valueOf(200))) {
                        return false;
                    }
                    try {
                        JsonNode body = PLAIN_MAPPER.readTree(entity.getBody());
                        return body.isArray()
                            && body.size() == 1
                            && "STATIC-localhost:g5staticclient:19999".equals(body.get(0).get("instanceId").asText())
                            && "G5STATICCLIENT".equals(body.get(0).get("app").asText())
                            && "UP".equals(body.get(0).get("status").asText())
                            && "g5staticclient".equals(body.get(0).get("vipAddress").asText());
                    } catch (Exception e) {
                        return false;
                    }
                })
                .expectComplete()
                .verify();
        }

        @Test
        void whenRefresh_thenComplete() {
            var result = new StaticRegistrationResult();
            result.getInstances().add(instance());
            when(service.reloadServices()).thenReturn(result);

            StepVerifier.create(controller.reload())
                .assertNext(entity -> {
                    assertEquals(HttpStatusCode.valueOf(200), entity.getStatusCode());
                    try {
                        JsonNode body = PLAIN_MAPPER.readTree(entity.getBody());
                        assertEquals(0, body.get("errors").size());
                        assertEquals(0, body.get("registeredServices").size());
                        assertEquals("G5STATICCLIENT", body.get("instances").get(0).get("app").asText());
                    } catch (Exception e) {
                        throw new AssertionError("Response body is not valid JSON", e);
                    }
                })
                .expectComplete()
                .verify();
        }

    }

    @Test
    void whenTheBodyCannotBeSerialized_thenAnIllegalStateExceptionNamesTheResponse() {
        java.util.Map<String, Object> cyclic = new java.util.HashMap<>();
        cyclic.put("self", cyclic);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
            () -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(controller, "serialize", cyclic));

        assertEquals("Cannot serialize static definitions response", thrown.getMessage());
        assertNotNull(thrown.getCause());
    }

    private static ServiceInstance instance() {
        return ServiceInstance.builder()
            .instanceId("STATIC-localhost:g5staticclient:19999")
            .appName("g5staticclient")
            .hostName("localhost")
            .port(19999, true)
            .vipAddress("g5staticclient")
            .status(InstanceStatus.UP)
            .build();
    }

}
