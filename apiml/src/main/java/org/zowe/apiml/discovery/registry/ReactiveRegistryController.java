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

import jakarta.annotation.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.zowe.apiml.registry.ServiceRegistry;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.spi.RegistryCaller;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Reactive adapter for the {@code /eureka} surface, for the modulith. All behaviour lives in
 * {@link RegistryEndpoints}.
 * <p>
 * This is what {@code EurekaRestController} was, at a tenth of the size. That class had to build a JAX-RS
 * {@code UriInfo} out of a {@code ServerWebExchange}, hand-convert JAX-RS {@code Response} objects back into
 * {@code ResponseEntity}, and restate every status-code decision - all so Netflix's servlet-shaped resource
 * classes could be invoked from a reactive stack. With the surface implemented framework-free there is nothing to
 * bridge.
 * <p>
 * The registry is in-memory and its operations do not block, so wrapping in {@link Mono#just} is honest rather
 * than a hidden blocking call on an event-loop thread.
 */
@RestController
@RequestMapping("/eureka")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class ReactiveRegistryController {

    private static final String EUREKA_ACCEPT = RegistryRepresentation.EUREKA_ACCEPT_HEADER;

    private final RegistryEndpoints endpoints;

    public ReactiveRegistryController(ServiceRegistry registry, RegistryCodec codec) {
        this.endpoints = new RegistryEndpoints(registry, codec);
    }

    private static Mono<ResponseEntity<String>> toResponse(RegistryEndpoints.Result result) {
        var builder = ResponseEntity.status(result.status());
        if (result.contentType() != null) {
            builder = builder.contentType(MediaType.parseMediaType(result.contentType()));
        }
        return Mono.just(result.body() == null ? builder.build() : builder.body(result.body()));
    }

    /**
     * Who is calling, for the ownership policy. The reactive security context carries the authenticated caller -
     * a trusted client certificate or, in the DISABLED certificate mode, the basic-auth user. A request without
     * an authentication in its context (a direct controller call in a test) is unidentified, not trusted.
     */
    private static Mono<RegistryCaller> caller() {
        return ReactiveSecurityContextHolder.getContext()
            .map(SecurityContext::getAuthentication)
            .map(RegistryCallers::fromAuthentication)
            .defaultIfEmpty(RegistryCaller.UNIDENTIFIED);
    }

    @GetMapping({"/apps", "/apps/"})
    public Mono<ResponseEntity<String>> applications(
        @Nullable @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
        @Nullable @RequestHeader(value = EUREKA_ACCEPT, required = false) String eurekaAccept,
        @Nullable @RequestParam(value = "regions", required = false) String regions
    ) {
        return toResponse(endpoints.applications(accept, eurekaAccept));
    }

    @GetMapping("/apps/delta")
    public Mono<ResponseEntity<String>> delta(
        @Nullable @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
        @Nullable @RequestHeader(value = EUREKA_ACCEPT, required = false) String eurekaAccept,
        @Nullable @RequestParam(value = "regions", required = false) String regions
    ) {
        return toResponse(endpoints.delta(accept, eurekaAccept));
    }

    @GetMapping("/apps/{appId}")
    public Mono<ResponseEntity<String>> application(
        @PathVariable String appId,
        @Nullable @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
        @Nullable @RequestHeader(value = EUREKA_ACCEPT, required = false) String eurekaAccept
    ) {
        return toResponse(endpoints.application(appId, accept, eurekaAccept));
    }

    @GetMapping("/apps/{appId}/{instanceId}")
    public Mono<ResponseEntity<String>> instance(
        @PathVariable String appId,
        @PathVariable String instanceId,
        @Nullable @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
        @Nullable @RequestHeader(value = EUREKA_ACCEPT, required = false) String eurekaAccept
    ) {
        return toResponse(endpoints.instance(appId, instanceId, accept, eurekaAccept));
    }

    @GetMapping("/instances/{instanceId}")
    public Mono<ResponseEntity<String>> instanceById(
        @PathVariable String instanceId,
        @Nullable @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
        @Nullable @RequestHeader(value = EUREKA_ACCEPT, required = false) String eurekaAccept
    ) {
        return toResponse(endpoints.instanceById(instanceId, accept, eurekaAccept));
    }

    @GetMapping("/vips/{vipAddress}")
    public Mono<ResponseEntity<String>> vip(
        @PathVariable String vipAddress,
        @Nullable @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
        @Nullable @RequestHeader(value = EUREKA_ACCEPT, required = false) String eurekaAccept
    ) {
        return toResponse(endpoints.vip(vipAddress, accept, eurekaAccept));
    }

    @GetMapping("/svips/{svipAddress}")
    public Mono<ResponseEntity<String>> secureVip(
        @PathVariable String svipAddress,
        @Nullable @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
        @Nullable @RequestHeader(value = EUREKA_ACCEPT, required = false) String eurekaAccept
    ) {
        return toResponse(endpoints.secureVip(svipAddress, accept, eurekaAccept));
    }

    @PostMapping("/apps/{appId}")
    public Mono<ResponseEntity<String>> register(
        @PathVariable String appId,
        @RequestBody String payload
    ) {
        return caller().flatMap(c -> toResponse(endpoints.register(appId, payload, c)));
    }

    @PutMapping("/apps/{appId}/{instanceId}")
    public Mono<ResponseEntity<String>> renew(
        @PathVariable String appId,
        @PathVariable String instanceId
    ) {
        return caller().flatMap(c -> toResponse(endpoints.renew(appId, instanceId, c)));
    }

    @DeleteMapping("/apps/{appId}/{instanceId}")
    public Mono<ResponseEntity<String>> cancel(
        @PathVariable String appId,
        @PathVariable String instanceId
    ) {
        return caller().flatMap(c -> toResponse(endpoints.cancel(appId, instanceId, c)));
    }

    @PutMapping("/apps/{appId}/{instanceId}/status")
    public Mono<ResponseEntity<String>> overrideStatus(
        @PathVariable String appId,
        @PathVariable String instanceId,
        @RequestParam("value") String value,
        @Nullable @RequestParam(value = "lastDirtyTimestamp", required = false) Long lastDirtyTimestamp
    ) {
        return caller().flatMap(c ->
            toResponse(endpoints.overrideStatus(appId, instanceId, value, lastDirtyTimestamp, c)));
    }

    @DeleteMapping("/apps/{appId}/{instanceId}/status")
    public Mono<ResponseEntity<String>> clearStatusOverride(
        @PathVariable String appId,
        @PathVariable String instanceId,
        @Nullable @RequestParam(value = "value", required = false) String value
    ) {
        return caller().flatMap(c -> toResponse(endpoints.clearStatusOverride(appId, instanceId, value, c)));
    }

    @PutMapping("/apps/{appId}/{instanceId}/metadata")
    public Mono<ResponseEntity<String>> updateMetadata(
        @PathVariable String appId,
        @PathVariable String instanceId,
        @RequestParam Map<String, String> metadata
    ) {
        return caller().flatMap(c -> toResponse(endpoints.updateMetadata(appId, instanceId, metadata, c)));
    }

    @GetMapping({"/status", "/lastn"})
    public Mono<ResponseEntity<String>> status() {
        return toResponse(endpoints.status(System.currentTimeMillis()));
    }

    @PostMapping({"/peerreplication/batch", "/peerreplication/batch/"})
    public Mono<ResponseEntity<String>> replicate(@RequestBody String payload) {
        return caller().flatMap(c -> toResponse(endpoints.replicate(payload, c)));
    }

}
