/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.controllers.handlers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.server.ServerWebExchange;
import org.zowe.apiml.apicatalog.controllers.api.ApiDocController;
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.exceptions.ServiceNotFoundException;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import reactor.core.publisher.Mono;

import static org.springframework.http.MediaType.APPLICATION_JSON;

/**
 * This class creates responses for exceptional behavior of the CatalogApiDocController
 * <p>
 * What these answers say about a failure is the request that failed, never the text of the exception: an exception
 * raised while reaching a service carries the address it was reaching, and returning that to a browser discloses the
 * internal topology of the installation (BC-004#no-sensitive-information-error-responses, CWE-209). The exception is
 * logged here instead. These handlers are the safety net; a failure of the retrieval itself is explained in
 * {@link ApiDocController} through {@code ApiDocErrorService}, which names the cause and what to do about it.
 */
@Slf4j
@Order(0)
@ControllerAdvice(assignableTypes = {ApiDocController.class})
@RequiredArgsConstructor
public class CatalogApiDocControllerExceptionHandler {

    private final MessageService messageService;

    /**
     * The request did not name a document that exists: no such service is registered, or the service declares no
     * such API.
     * <p>
     * Logged at debug rather than warn. The service id and the API id are path segments, so any caller can produce
     * this at will and as often as it likes; nothing is wrong with this installation, and a warning per request
     * would be a line written on demand by whoever is calling.
     *
     * @param exception the failure
     * @param exchange  the request that failed, which is what the answer names
     * @return 404 and the message 'API Documentation not retrieved...'
     */
    @ExceptionHandler(ApiDocNotFoundException.class)
    public Mono<ResponseEntity<ApiMessageView>> handleApiDocNotFoundException(ApiDocNotFoundException exception, ServerWebExchange exchange) {
        String path = exchange.getRequest().getPath().value();
        log.debug("Request '{}' did not name an API document that exists", path, exception);
        return Mono.just(notFound("org.zowe.apiml.apicatalog.apiDocNotFound", path));
    }

    /**
     * Could not retrieve the API Documentation as the Gateway was not available
     *
     * @param exception the failure
     * @param exchange  the request that failed, which is what the answer names
     * @return 404 and the message 'Service not located...'
     */
    @ExceptionHandler(ServiceNotFoundException.class)
    public Mono<ResponseEntity<ApiMessageView>> handleServiceNotFoundException(ServiceNotFoundException exception, ServerWebExchange exchange) {
        String path = exchange.getRequest().getPath().value();
        log.warn("Request '{}' was not answered with an API document", path, exception);
        return Mono.just(notFound("org.zowe.apiml.apicatalog.serviceNotFound", path));
    }

    private ResponseEntity<ApiMessageView> notFound(String messageKey, String path) {
        Message message = messageService.createMessage(messageKey, path);
        return ResponseEntity
            .status(HttpStatus.NOT_FOUND)
            .contentType(APPLICATION_JSON)
            .body(message.mapToView());
    }

}
