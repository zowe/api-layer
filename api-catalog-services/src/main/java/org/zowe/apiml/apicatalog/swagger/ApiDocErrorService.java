/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.swagger;

import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.validation.UnexpectedTypeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.zowe.apiml.apicatalog.exceptions.ApiDocErrorStatusException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocTransformationException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocUrlNotRegisteredException;
import org.zowe.apiml.apicatalog.model.ApiDocError;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;

import javax.net.ssl.SSLException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.PortUnreachableException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;

/**
 * Explains to the user why the API documentation of a service could not be retrieved.
 * <p>
 * Before this existed the API Catalog showed one generic sentence for every cause, and the only way to tell an
 * untrusted certificate from a service that was simply down was to turn on debug logging on the API Catalog. This
 * service maps the exception to one of the documented causes and returns the authored explanation for it.
 * <p>
 * The text of the exception never reaches the returned {@link ApiDocError}: it can contain internal host names and
 * file paths, and sending those to a browser would disclose information about the installation
 * (BC-004#no-sensitive-information-error-responses, CWE-209). It is written to the log instead, under the same
 * message instance id that the user sees, which is what ties the two together.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApiDocErrorService {

    static final String TLS_NOT_TRUSTED = "org.zowe.apiml.apicatalog.apiDocTlsNotTrusted";
    static final String SERVICE_UNREACHABLE = "org.zowe.apiml.apicatalog.apiDocServiceUnreachable";
    static final String ERROR_STATUS = "org.zowe.apiml.apicatalog.apiDocErrorStatus";
    static final String URL_NOT_REGISTERED = "org.zowe.apiml.apicatalog.apiDocUrlNotRegistered";
    static final String NOT_PROCESSABLE = "org.zowe.apiml.apicatalog.apiDocNotProcessable";
    static final String RETRIEVAL_FAILED = "org.zowe.apiml.apicatalog.apiDocRetrievalFailed";

    /**
     * A reactive failure arrives wrapped, so the cause that names the problem is rarely the exception that was
     * thrown. Walking further than this is pointless and a chain long enough to need it is a sign of a loop.
     */
    private static final int MAX_CAUSE_DEPTH = 20;

    private final MessageService messageService;

    /**
     * What is currently wrong with one service, and the id under which it was reported.
     */
    private record Incident(String messageKey, String instanceId) {
    }

    /**
     * The failure each service is currently in, so that a cause is reported once rather than once per request.
     * Bounded by the number of services that are failing, and an entry is dropped as soon as one succeeds.
     */
    private final Map<String, Incident> incidents = new ConcurrentHashMap<>();

    /**
     * Describes why the API documentation of the given service could not be retrieved, and logs the underlying error.
     *
     * @param serviceId the service whose API documentation was requested
     * @param error     the failure, as thrown; may be wrapped any number of times
     * @return the explanation to show to the user, never null
     */
    public ApiDocError describe(String serviceId, Throwable error) {
        var status = errorStatusOf(error);
        var key = classify(error);

        // The service id is the only insert, and the status where there is one. Both are already known to whoever
        // is looking at this service in the API Catalog, so neither tells a caller anything new about the system.
        Message message = status == null
            ? messageService.createMessage(key, serviceId)
            : messageService.createMessage(key, serviceId, status);

        var incident = report(serviceId, key, message, error);

        var apiMessage = message.mapToApiMessage();
        return new ApiDocError(
            apiMessage.getMessageNumber(),
            apiMessage.getMessageKey(),
            apiMessage.getMessageContent(),
            apiMessage.getMessageReason(),
            apiMessage.getMessageAction(),
            incident.instanceId()
        );
    }

    /**
     * Logs the underlying error the first time a service fails this way, and whenever the cause changes.
     * <p>
     * The API Catalog UI polls every thirty seconds and nothing on this path is cached, so logging each occurrence
     * would produce a warning and a stack trace twice a minute for every broken service on screen. Reporting once
     * per cause instead keeps the id meaningful: it stays the same while the problem lasts, so what the browser
     * shows matches exactly one entry in the log rather than one of the hundreds an hour would hold.
     *
     * @return the incident this service is in, whose id is the one to show
     */
    private Incident report(String serviceId, String key, Message message, Throwable error) {
        var fresh = new Incident(key, UUID.randomUUID().toString());
        var incident = incidents.compute(serviceId,
            (id, previous) -> previous != null && previous.messageKey().equals(key) ? previous : fresh);

        if (incident == fresh) {
            log.warn("API documentation for service '{}' was not retrieved [{}, messageInstanceId={}]",
                serviceId, message.getMessageTemplate().getNumber(), incident.instanceId(), error);
        } else {
            log.debug("API documentation for service '{}' is still not retrieved [messageInstanceId={}]",
                serviceId, incident.instanceId(), error);
        }
        return incident;
    }

    /**
     * Forgets the failure a service was in, so that the next one is reported again rather than treated as a repeat.
     * Call it whenever the API documentation of a service is retrieved successfully.
     *
     * @param serviceId the service that succeeded
     */
    public void clear(String serviceId) {
        incidents.remove(serviceId);
    }

    /**
     * Describes the failure and records it on the service, for both the structured field and the plain text field
     * that older clients of this API read.
     *
     * @param service the service to annotate
     * @param error   the failure, as thrown
     */
    public void describeOn(APIService service, Throwable error) {
        var apiDocError = describe(service.getServiceId(), error);
        service.setApiDocError(apiDocError);
        // Kept for clients written against the previous shape of this response. It now carries authored text rather
        // than the text of the exception, which is what used to leak out of here.
        service.setApiDocErrorMessage(apiDocError.getMessageContent());
    }

    /**
     * Picks the message key for the first cause in the chain that identifies the problem.
     */
    private String classify(Throwable error) {
        for (Throwable cause : causeChain(error)) {
            String key = keyFor(cause);
            if (key != null) {
                return key;
            }
        }
        return RETRIEVAL_FAILED;
    }

    private String keyFor(Throwable cause) {
        // The two typed causes come first: they are raised by the API Catalog itself and say exactly what is wrong,
        // whereas the ones below are inferred from what the transport threw.
        if (cause instanceof ApiDocUrlNotRegisteredException) {
            return URL_NOT_REGISTERED;
        }
        if (cause instanceof ApiDocErrorStatusException) {
            return ERROR_STATUS;
        }
        // SSLException covers the handshake failures; GeneralSecurityException covers certificate path validation,
        // which is reported separately from the handshake depending on where the connection fails.
        if (cause instanceof SSLException || cause instanceof GeneralSecurityException) {
            return TLS_NOT_TRUSTED;
        }
        if (cause instanceof ConnectException
            || cause instanceof UnknownHostException
            || cause instanceof NoRouteToHostException
            || cause instanceof PortUnreachableException
            || cause instanceof SocketTimeoutException
            || cause instanceof TimeoutException) {
            return SERVICE_UNREACHABLE;
        }
        // UnexpectedTypeException is the one that actually fires on a malformed document: the parser could not
        // build a Swagger or OpenAPI model out of what the service returned. ApiDocTransformationException covers
        // the rarer opposite end, where a parsed model could not be written back out, and JsonProcessingException
        // the same failure during local retrieval, where it arrives wrapped.
        if (cause instanceof UnexpectedTypeException
            || cause instanceof ApiDocTransformationException
            || cause instanceof JsonProcessingException) {
            return NOT_PROCESSABLE;
        }
        return null;
    }

    /**
     * @return the status a service answered with, or null where the failure was not a status
     */
    private Integer errorStatusOf(Throwable error) {
        for (Throwable cause : causeChain(error)) {
            if (cause instanceof ApiDocErrorStatusException statusException) {
                return statusException.getStatus();
            }
        }
        return null;
    }

    /**
     * The exception and its causes, outermost first. A self-referencing or circular chain terminates rather than
     * spinning, which {@link Throwable#getCause()} alone does not guarantee for an arbitrary exception.
     */
    private List<Throwable> causeChain(Throwable error) {
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        List<Throwable> chain = new ArrayList<>();
        Throwable current = error;
        while (current != null && chain.size() < MAX_CAUSE_DEPTH && seen.put(current, Boolean.TRUE) == null) {
            chain.add(current);
            current = current.getCause();
        }
        return chain;
    }

}
