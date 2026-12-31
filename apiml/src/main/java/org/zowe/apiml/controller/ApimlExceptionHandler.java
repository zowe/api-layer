/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.i18n.LocaleContextResolver;
import org.zowe.apiml.cache.StorageException;
import org.zowe.apiml.gateway.controllers.GatewayExceptionHandler;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.passticket.IRRPassTicketGenerationException;
import org.zowe.apiml.passticket.PassTicketException;
import org.zowe.apiml.passticket.UsernameNotProvidedException;
import org.zowe.apiml.product.eureka.DomainAllowListMetadataException;
import org.zowe.apiml.product.logging.annotations.InjectApimlLogger;
import org.zowe.apiml.security.common.error.AccessTokenInvalidBodyException;
import org.zowe.apiml.security.common.error.AccessTokenInvalidExpirationException;
import org.zowe.apiml.security.common.error.AccessTokenMissingBodyException;
import org.zowe.apiml.security.common.error.AccessTokenTooManyScopesException;
import org.zowe.apiml.security.common.error.ErrorType;
import org.zowe.apiml.security.common.error.ZosAuthenticationException;
import org.zowe.apiml.zaas.cache.CachingServiceClientException;
import reactor.core.publisher.Mono;

import java.util.Optional;

import static jakarta.servlet.http.HttpServletResponse.SC_BAD_REQUEST;
import static jakarta.servlet.http.HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
import static jakarta.servlet.http.HttpServletResponse.SC_SERVICE_UNAVAILABLE;
import static jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED;

@Slf4j
@RestControllerAdvice
public class ApimlExceptionHandler extends GatewayExceptionHandler {

    private static final String GENERATE_FAILED_MESSAGE_KEY = "org.zowe.apiml.security.ticket.generateFailed";

    @InjectApimlLogger
    private final ApimlLogger apimlLog = ApimlLogger.empty();

    public ApimlExceptionHandler(ObjectMapper mapper, MessageService messageService,
                                 LocaleContextResolver localeContextResolver) {
        super(mapper, messageService, localeContextResolver);
    }

    @ExceptionHandler(AccessTokenInvalidExpirationException.class)
    public Mono<Void> handleAccessTokenInvalidExpirationException(ServerWebExchange exchange, AccessTokenInvalidExpirationException
        ex) {
        log.debug("Invalid AccessToken expiration value, status: {}, message: {}", SC_BAD_REQUEST, ex.getMessage());
        return setBodyResponse(exchange, SC_BAD_REQUEST, "org.zowe.apiml.security.token.accessTokenInvalidExpiration", ex.getExpirationTime());
    }

    @ExceptionHandler(AccessTokenInvalidBodyException.class)
    public Mono<Void> handleAccessTokenBodyNotValidException(ServerWebExchange exchange, AccessTokenInvalidBodyException ex) {
        log.debug("Invalid AccessToken body format, status: {}, message: {}", SC_BAD_REQUEST, ex.getMessage());
        return setBodyResponse(exchange, SC_BAD_REQUEST, ErrorType.BAD_ACCESS_TOKEN_BODY.getErrorMessageKey());
    }

    @ExceptionHandler(AccessTokenMissingBodyException.class)
    public Mono<Void> handleAccessTokenMissingBodyException(ServerWebExchange exchange, AccessTokenMissingBodyException ex) {
        log.debug("Missing AccessToken body, status: {}, message: {}", SC_BAD_REQUEST, ex.getMessage());
        return setBodyResponse(exchange, SC_BAD_REQUEST, "org.zowe.apiml.security.token.accessTokenBodyMissingScopes");
    }

    @ExceptionHandler(AccessTokenTooManyScopesException.class)
    public Mono<Void> handleAccessTokenTooManyScopesException(ServerWebExchange exchange, AccessTokenTooManyScopesException ex) {
        log.debug("Too many scopes requested for an AccessToken, status: {}, message: {}", SC_BAD_REQUEST, ex.getMessage());
        return setBodyResponse(exchange, SC_BAD_REQUEST, "org.zowe.apiml.security.token.accessTokenTooManyScopes", ex.getLimit());
    }

    @ExceptionHandler(CachingServiceClientException.class)
    public Mono<Void> handleCachingServiceClientException(ServerWebExchange exchange, CachingServiceClientException ex) {
        log.debug("The caching service could not be reached. Status: {}, message: {}", SC_SERVICE_UNAVAILABLE,  ex.getMessage());
        return setBodyResponse(exchange, SC_SERVICE_UNAVAILABLE, "org.zowe.apiml.zaas.pat.cachingServiceUnavailable", ex.getMessage());
    }

    @ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
    public Mono<Void> handleAuthenticationCredentialsNotFoundException(ServerWebExchange exchange, AuthenticationCredentialsNotFoundException e) {
        log.debug("Authentication credentials not found in request, status: {}, message: {}", SC_BAD_REQUEST, e.getMessage());
        return setBodyResponse(exchange, SC_BAD_REQUEST, ErrorType.AUTH_CREDENTIALS_NOT_FOUND.getErrorMessageKey(), exchange.getRequest().getURI());
    }

    @ExceptionHandler(InvalidWebFingerConfigurationException.class)
    public Mono<Void> handleInvalidWebFingerConfigurationException(ServerWebExchange exchange, InvalidWebFingerConfigurationException ex) {
        log.debug("Error while reading webfinger configuration from source.", ex);
        return setBodyResponse(exchange, SC_INTERNAL_SERVER_ERROR, "org.zowe.apiml.security.oidc.invalidWebfingerConfiguration");
    }

    @ExceptionHandler(IncorrectPassTicketRequestBodyException.class)
    public Mono<Void> handleIncorrectPassTicketRequestBodyException(ServerWebExchange exchange, IncorrectPassTicketRequestBodyException ex) {
        log.debug("Incorrect passticket request body received: {}", ex.getMessage());
        return setBodyResponse(exchange, SC_BAD_REQUEST, "org.zowe.apiml.security.ticket.invalidApplicationName");
    }

    @ExceptionHandler(SafAccessDeniedException.class)
    public Mono<Void> handleSafAccessDeniedException(ServerWebExchange exchange, SafAccessDeniedException ex) {
        log.debug("Access denied: {}", ex.getMessage());
        return setBodyResponse(exchange, SC_UNAUTHORIZED, "org.zowe.apiml.security.unauthorized", String.valueOf(ex.getPrincipal()));
    }

    @ExceptionHandler(UsernameNotProvidedException.class)
    public Mono<Void> handleUsernameNotProvidedException(ServerWebExchange exchange, UsernameNotProvidedException ex) {
        log.debug("Username not provided in PassTicket generation: {}", ex.getMessage());
        return setBodyResponse(exchange, SC_INTERNAL_SERVER_ERROR, GENERATE_FAILED_MESSAGE_KEY);
    }

    @ExceptionHandler(PassTicketException.class)
    public Mono<Void> handlePassTicketException(ServerWebExchange exchange, PassTicketException ex) {
        log.debug("PassTicket generation exception: {}", ex.getMessage());
        if (ex.getCause() instanceof IRRPassTicketGenerationException irrEx && irrEx.getCause() != null) {
            var reason = irrEx.getCause().getMessage();
            return setBodyResponse(exchange, SC_INTERNAL_SERVER_ERROR, GENERATE_FAILED_MESSAGE_KEY, reason);
        }
        return setBodyResponse(exchange, SC_INTERNAL_SERVER_ERROR, GENERATE_FAILED_MESSAGE_KEY, ex.getMessage());
    }

    @ExceptionHandler(BadCredentialsException.class)
    public Mono<Void> handleBadCredentialsException(ServerWebExchange exchange, BadCredentialsException ex) {
        log.debug("Bad credentials: {}", ex.getMessage());
        return setBodyResponse(exchange, SC_UNAUTHORIZED, "org.zowe.apiml.security.login.invalidCredentials", String.valueOf(exchange.getRequest().getPath()));
    }

    @ExceptionHandler(StorageException.class)
    public Mono<Void> handleStorageException(ServerWebExchange exchange, StorageException ex) {
        log.debug("Incompatible storage option: {}", ex.getMessage());
        return setBodyResponse(exchange, ex.getStatus().value(), ex.getKey(), (Object[]) ex.getParameters());
    }

    @ExceptionHandler(ZosAuthenticationException.class)
    public Mono<Void> handleZosAuthenticationException(ServerWebExchange exchange, ZosAuthenticationException ex) {
        log.debug("Zos Authentication Exception: {}", ex.getMessage());
        return setBodyResponse(exchange, ex.getPlatformError().responseCode.value(), Optional.ofNullable(ex.getPlatformError()).map(e -> e.errorMessage).orElse(null), ex.getMessage());
    }

    @ExceptionHandler(DomainAllowListMetadataException.class)
    public Mono<Void> handleDomainAllowListMetadataException(ServerWebExchange exchange, DomainAllowListMetadataException ex) {
        log.debug("Domain Allow List Metadata Exception: {}", ex.getMessage());
        return setBodyResponse(exchange, SC_BAD_REQUEST, "org.zowe.apiml.common.metadataNotAllowedInRegistration");
    }

}
