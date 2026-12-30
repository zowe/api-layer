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

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.product.eureka.DomainAllowListMetadataException;
import org.zowe.apiml.registry.RegistrationRejectedException;
import org.zowe.apiml.registry.RegistryAccessDeniedException;
import org.zowe.apiml.registry.RegistryCapacityExceededException;
import org.zowe.apiml.registry.RegistryReplicationDeniedException;
import org.zowe.apiml.registry.RestrictedMetadataException;

/**
 * Turns registration failures into responses.
 * <p>
 * Replaces the JAX-RS {@code ExceptionMapper}s and the {@code JerseyExceptionMapperRegistrar} that had to inject
 * them into Jersey's {@code ResourceConfig} through a {@code BeanPostProcessor}. With the surface served by
 * Spring MVC this is just a {@code @RestControllerAdvice}.
 * <p>
 * Scoped to the registry controller so it cannot swallow exceptions from the rest of the application.
 */
// Scoped by package rather than by type so it covers the reactive adapter too, which lives in the same
// package but in the apiml module - naming that class here would drag reactor onto this module's classpath.
//
// Highest precedence on purpose: the modulith also registers ApimlExceptionHandler, whose
// @ExceptionHandler(Exception.class) catches everything. Spring resolves an exception with the FIRST advice that can
// handle it, not with the most specific one, so without this order every refused registry write came back as
// HTTP 500 ZWEAO500E in the modulith instead of the 400/403 ZWEAD message documented for the endpoint.
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "org.zowe.apiml.discovery.registry")
@RequiredArgsConstructor
@Slf4j
public class RegistryExceptionHandler {

    private final MessageService messageService;

    @ExceptionHandler(DomainAllowListMetadataException.class)
    public ResponseEntity<ApiMessageView> handleDisallowedDomain(DomainAllowListMetadataException exception) {
        log.debug("Metadata validation exception: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage("org.zowe.apiml.common.metadataNotAllowedInRegistration").mapToView());
    }

    @ExceptionHandler(RegistrationRejectedException.class)
    public ResponseEntity<ApiMessageView> handleRejectedRegistration(RegistrationRejectedException exception) {
        log.debug("Registration rejected: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage("org.zowe.apiml.common.metadataNotAllowedInRegistration").mapToView());
    }

    /**
     * The ownership policy refused a client write (R-2). 403: the caller is authenticated, but the
     * authenticated caller is not allowed to write this service's registration.
     */
    @ExceptionHandler(RegistryAccessDeniedException.class)
    public ResponseEntity<ApiMessageView> handleAccessDenied(RegistryAccessDeniedException exception) {
        log.debug("Registry write refused by the ownership policy for service '{}'", exception.serviceId());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage("org.zowe.apiml.discovery.registry.ownershipDenied",
                exception.principal(), exception.serviceId()).mapToView());
    }

    /**
     * The ownership policy refused a replication batch (R-2): the caller is authenticated, but it is not one
     * of the configured peers and the policy is enforcing. Nothing in the batch was applied.
     */
    @ExceptionHandler(RegistryReplicationDeniedException.class)
    public ResponseEntity<ApiMessageView> handleReplicationDenied(RegistryReplicationDeniedException exception) {
        log.debug("Replication batch refused: the caller is not a configured registry peer");
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage("org.zowe.apiml.discovery.registry.peerReplicationDenied",
                exception.principal()).mapToView());
    }

    /**
     * A registration or metadata update that would exceed a registry capacity limit (R-7). 400: the payload is
     * larger than this registry holds, so retrying it cannot succeed; the body names the limit. The registry has
     * not been changed.
     */
    @ExceptionHandler(RegistryCapacityExceededException.class)
    public ResponseEntity<ApiMessageView> handleCapacityExceeded(RegistryCapacityExceededException exception) {
        log.debug("Registry capacity limit refused a write: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage("org.zowe.apiml.discovery.registry.capacityExceeded",
                exception.getMessage()).mapToView());
    }

    /**
     * A metadata update tried to set or change a restricted key (R-2 / D6). 400 with the key names in the body;
     * the registry has not been changed.
     */
    @ExceptionHandler(RestrictedMetadataException.class)
    public ResponseEntity<ApiMessageView> handleRestrictedMetadata(RestrictedMetadataException exception) {
        String keys = String.join(", ", exception.keys());
        log.debug("Metadata update refused, restricted keys: {}", keys);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_JSON)
            .body(messageService.createMessage(
                "org.zowe.apiml.discovery.registry.metadataUpdateRestricted", keys).mapToView());
    }

    /**
     * A malformed registration body.
     * <p>
     * 400 rather than 500: the payload is the client's problem, and returning 500 would make an enabler retry a
     * request that can never succeed.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Void> handleMalformedPayload(IllegalArgumentException exception) {
        log.debug("Malformed registry payload: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
    }

}
