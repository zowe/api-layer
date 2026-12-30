/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security.common.error;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.zowe.apiml.message.api.ApiMessage;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.PlatformReturned;
import org.zowe.apiml.security.common.token.InvalidTokenTypeException;
import org.zowe.apiml.security.common.token.NoMainframeIdentityException;
import org.zowe.apiml.security.common.token.TokenFormatNotValidException;
import org.zowe.apiml.security.common.token.TokenNotProvidedException;
import org.zowe.apiml.security.common.token.TokenNotValidException;

import java.io.IOException;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(SpringExtension.class)
class AuthExceptionHandlerTest {

    @Autowired
    private MessageService messageService;

    @Mock
    private ObjectMapper objectMapper;

    private AuthExceptionHandler authExceptionHandler;
    private MockHttpServletRequest httpServletRequest;
    private final BiConsumer function = mock(BiConsumer.class);
    private final BiConsumer addHeader = mock(BiConsumer.class);

    @BeforeEach
    void setup() {
        authExceptionHandler = new AuthExceptionHandler(messageService, objectMapper);
        httpServletRequest = new MockHttpServletRequest();
        httpServletRequest.setRequestURI("URI");

    }

    @Test
    void testAuthenticationFailure_whenExceptionIsInsufficientAuthenticationException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(), function, addHeader,
            new InsufficientAuthenticationException("ERROR"));

        Message message = messageService.createMessage(ErrorType.AUTH_REQUIRED.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.UNAUTHORIZED);
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsBadCredentialsException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new BadCredentialsException("ERROR"));

        Message message = messageService.createMessage(ErrorType.BAD_CREDENTIALS.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.UNAUTHORIZED);
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsAuthenticationCredentialsNotFoundException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new AuthenticationCredentialsNotFoundException("ERROR"));

        Message message = messageService.createMessage(ErrorType.AUTH_CREDENTIALS_NOT_FOUND.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.BAD_REQUEST);
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsAuthMethodNotSupportedException() throws ServletException {
        AuthMethodNotSupportedException authMethodNotSupportedException = new AuthMethodNotSupportedException("SECRET-method");
        authExceptionHandler.handleException(httpServletRequest.getRequestURI(),
            function, addHeader, authMethodNotSupportedException);

        Message message = messageService.createMessage(ErrorType.METHOD_NOT_ALLOWED.getErrorMessageKey());

        verify(function).accept(message.mapToView(), HttpStatus.METHOD_NOT_ALLOWED);
        ApiMessage apiMessage = acceptedMessage();
        assertEquals("The request method has been disabled and cannot be used for the requested resource.", apiMessage.getMessageContent());
        assertFalse(apiMessage.getMessageContent().contains("SECRET-method"));
        assertFalse(apiMessage.getMessageContent().contains(AuthMethodNotSupportedException.class.getSimpleName()));
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsTokenNotValidException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new TokenNotValidException("ERROR"));

        Message message = messageService.createMessage(ErrorType.TOKEN_NOT_VALID.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.UNAUTHORIZED);
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsNoMainframeIdException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new NoMainframeIdentityException("ERROR"));

        Message message = messageService.createMessage(ErrorType.IDENTITY_MAPPING_FAILED.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.UNAUTHORIZED);
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsTokenNotProvidedException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new TokenNotProvidedException("ERROR"));

        Message message = messageService.createMessage(ErrorType.TOKEN_NOT_PROVIDED.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.UNAUTHORIZED);
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsTokenFormatNotValidException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new TokenFormatNotValidException("ERROR"));

        Message message = messageService.createMessage(ErrorType.TOKEN_NOT_VALID.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.BAD_REQUEST);
    }


    @Test
    void testAuthenticationFailure_whenExceptionIsAuthenticationException() throws ServletException {
        AuthenticationServiceException serviceException = new AuthenticationServiceException("SECRET-authentication-detail");
        authExceptionHandler.handleException(httpServletRequest.getRequestURI(),
            function, addHeader, serviceException);

        Message message = messageService.createMessage(ErrorType.AUTH_GENERAL.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.INTERNAL_SERVER_ERROR);
        assertEquals("Authentication exception for URL 'URI'", acceptedMessage().getMessageContent());
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsNotAHandledType() throws ServletException {
        authExceptionHandler.handleException(httpServletRequest.getRequestURI(),
            function, addHeader, new IOException("SECRET-unhandled-detail"));

        Message message = messageService.createMessage(ErrorType.AUTH_GENERAL.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.INTERNAL_SERVER_ERROR);
        ApiMessage apiMessage = acceptedMessage();
        assertEquals("Authentication exception for URL 'URI'", apiMessage.getMessageContent());
        assertFalse(apiMessage.getMessageContent().contains("SECRET-unhandled-detail"));
        assertFalse(apiMessage.getMessageContent().contains(IOException.class.getSimpleName()));
    }

    @Test
    void testInvalidCertificateException() throws ServletException {
        authExceptionHandler.handleException(httpServletRequest.getRequestURI(),
            function, addHeader, new InvalidCertificateException("method"));

        verify(function).accept(any(), eq(HttpStatus.FORBIDDEN));
    }

    @Test
    void testZosAuthenticationExceptionException() throws ServletException {
        PlatformReturned platformReturned = PlatformReturned.builder().success(false).errno(PlatformPwdErrno.EACCES.errno).build();
        authExceptionHandler.handleException(httpServletRequest.getRequestURI(),
            function, addHeader, new ZosAuthenticationException(platformReturned));

        verify(function).accept(any(), eq(HttpStatus.UNAUTHORIZED));
        ApiMessage apiMessage = acceptedMessage();
        assertEquals("ZWEAT410E", apiMessage.getMessageNumber());
        assertEquals("The platform returned error: EACCES: Permission is denied; the specified password is incorrect",
            apiMessage.getMessageContent());
        assertFalse(apiMessage.getMessageContent().contains(ZosAuthenticationException.class.getSimpleName()));
    }

    @Test
    void testTokenNotInResponseException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new InvalidTokenTypeException("ERROR"));

        Message message = messageService.createMessage(ErrorType.INVALID_TOKEN_TYPE.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.UNAUTHORIZED);
    }

    @Test
    void testAuthenticationFailure_whenOccurUnexpectedException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new RuntimeException("unexpectedException"));

        Message message = messageService.createMessage(
            "org.zowe.apiml.common.internalRequestError", httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void testAuthServiceUnavailable() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(),
            function, addHeader,
            new ServiceNotAccessibleException("SECRET-service-detail"));

        Message message = messageService.createMessage(ErrorType.SERVICE_UNAVAILABLE.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.SERVICE_UNAVAILABLE);
        ApiMessage apiMessage = acceptedMessage();
        assertEquals("ZWEAS104E", apiMessage.getMessageNumber());
        assertEquals("Authentication service is not available", apiMessage.getMessageContent());
        assertFalse(apiMessage.getMessageContent().contains("SECRET-service-detail"));
        assertFalse(apiMessage.getMessageContent().contains(ServiceNotAccessibleException.class.getSimpleName()));
    }

    @Test
    void testAccessDeniedException() throws ServletException {
        authExceptionHandler.handleException(httpServletRequest.getRequestURI(),
            function, addHeader, new AccessDeniedException("method"));

        verify(function).accept(any(), eq(HttpStatus.FORBIDDEN));
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsAccessTokenTooManyScopesException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(), function, addHeader,
            new AccessTokenTooManyScopesException("too many", 64));

        Message message = messageService.createMessage("org.zowe.apiml.security.token.accessTokenTooManyScopes", 64);

        verify(function).accept(message.mapToView(), HttpStatus.BAD_REQUEST);
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsAccessTokenInvalidBodyException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(), function, addHeader,
            new AccessTokenInvalidBodyException("Format of the request body is invalid."));

        Message message = messageService.createMessage(ErrorType.BAD_ACCESS_TOKEN_BODY.getErrorMessageKey(), httpServletRequest.getRequestURI());

        verify(function).accept(message.mapToView(), HttpStatus.BAD_REQUEST);

        ArgumentCaptor<ApiMessageView> captor = ArgumentCaptor.forClass(ApiMessageView.class);
        verify(function).accept(captor.capture(), eq(HttpStatus.BAD_REQUEST));
        ApiMessage apiMessage = captor.getValue().getMessages().get(0);
        assertEquals("ZWEAT605E", apiMessage.getMessageNumber());
    }

    @Test
    void testAuthenticationFailure_whenExceptionIsAccessTokenInvalidExpirationException() throws ServletException {
        authExceptionHandler.handleException(
            httpServletRequest.getRequestURI(), function, addHeader,
            new AccessTokenInvalidExpirationException("The expiration time must be greater than zero. Supplied value was -1", -1));

        Message message = messageService.createMessage("org.zowe.apiml.security.token.accessTokenInvalidExpiration", -1);

        verify(function).accept(message.mapToView(), HttpStatus.BAD_REQUEST);

        ArgumentCaptor<ApiMessageView> captor = ArgumentCaptor.forClass(ApiMessageView.class);
        verify(function).accept(captor.capture(), eq(HttpStatus.BAD_REQUEST));
        ApiMessage apiMessage = captor.getValue().getMessages().get(0);
        assertEquals("ZWEAT613E", apiMessage.getMessageNumber());
        assertTrue(apiMessage.getMessageContent().contains("-1"), apiMessage.getMessageContent());
        assertFalse(apiMessage.getMessageContent().contains(httpServletRequest.getRequestURI()), apiMessage.getMessageContent());
    }

    private ApiMessage acceptedMessage() {
        ArgumentCaptor<ApiMessageView> captor = ArgumentCaptor.forClass(ApiMessageView.class);
        verify(function).accept(captor.capture(), any());
        return captor.getValue().getMessages().get(0);
    }

    @TestConfiguration
    static class ContextConfiguration {

        @Bean
        MessageService messageService() {
            return new YamlMessageService("/security-service-messages.yml");
        }

    }

}
