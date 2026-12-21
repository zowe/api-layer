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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.DependsOn;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.zowe.apiml.registry.codec.RegistryJacksonModule;
import org.zowe.apiml.product.discovery.StaticRegistrationResult;
import org.zowe.apiml.discovery.staticdef.StaticServicesRegistrationService;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Serves the static definitions registered in the registry.
 * <p>
 * The response bodies nest {@link org.zowe.apiml.registry.model.ServiceInstance}, whose accessors are
 * record-style and deliberately carry no Jackson annotations. The application's reactive JSON codec uses a
 * different mapper, so this controller serialises its own bodies with a controller-scoped mapper that has
 * {@link RegistryJacksonModule} registered. This keeps the registry wire format (and the legacy field names
 * such as {@code app}) without changing the global codec configuration for every other API.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping(StaticDefinitionsRefreshRestController.STATIC_API_PATH)
@DependsOn("apimlConfig")
@Slf4j
public class StaticDefinitionsRefreshRestController {

    static final String STATIC_API_PATH = "/discovery/api/v1/staticApi";

    private static final ObjectMapper MAPPER = JsonMapper.builder()
        .addModule(new RegistryJacksonModule())
        .build();

    private final StaticServicesRegistrationService registrationService;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<String>> list() {
        return Mono.just(ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .body(serialize(registrationService.getStaticInstances())));
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<String>> reload() {
        return Mono.just(ResponseEntity.ok())
            .publishOn(Schedulers.boundedElastic())
            .map(x -> x.contentType(MediaType.APPLICATION_JSON)
                .body(serialize(registrationService.reloadServices())));
    }

    private static String serialize(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize static definitions response", e);
        }
    }

}
