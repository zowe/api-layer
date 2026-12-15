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
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.zowe.apiml.apicatalog.exceptions.ApiDocErrorStatusException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocTransformationException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocUrlNotRegisteredException;
import org.zowe.apiml.apicatalog.model.ApiDocError;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.message.api.ApiMessageView;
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
     * What is currently wrong with one document, and the id under which it was reported.
     */
    private record Incident(String messageKey, String instanceId) {
    }

    /**
     * Which document of a service failed: its default document, or one named version of it.
     * <p>
     * The default document is polled for every service on screen, while a version is fetched only when the user
     * selects it. Keying an incident by service alone would let those two overwrite each other, so a document that
     * keeps failing would be reported again and again under a new id.
     */
    private record DocId(String serviceId, String apiId) {

        /**
         * The service id is lowered because that is how a service is registered, while the one reaching the
         * /apidoc endpoints is a path segment the caller wrote: a lookup accepts 'SERVICE' for 'service', in a
         * modulith deployment by upper casing it before reading the registry. Keeping both spellings apart would
         * let one document be in several failures at once, each with its own id and its own warning.
         * <p>
         * The secondary registration of a gateway is looked up by an exact match on its apiml id, so two of them
         * differing only in case would share one incident here. That is the other side of this trade, and the
         * cheaper one: it needs two registrations named alike on purpose, while the spelling of a path segment
         * is free to whoever calls.
         */
        private DocId {
            serviceId = StringUtils.lowerCase(serviceId);
        }

        @Override
        public String toString() {
            return apiId == null ? serviceId : serviceId + " " + apiId;
        }

    }

    /**
     * The failure each document is currently in, so that a cause is reported once rather than once per request.
     * Bounded by the number of documents that are failing, and an entry is dropped as soon as one succeeds.
     */
    private final Map<DocId, Incident> incidents = new ConcurrentHashMap<>();

    /**
     * Describes why the default API documentation of the given service could not be retrieved.
     *
     * @param serviceId the service whose API documentation was requested
     * @param error     the failure, as thrown; may be wrapped any number of times
     * @return the explanation to show to the user, never null
     */
    public ApiDocError describe(String serviceId, Throwable error) {
        return describe(serviceId, null, error);
    }

    /**
     * Describes why the API documentation of the given service could not be retrieved, and logs the underlying error.
     *
     * @param serviceId the service whose API documentation was requested
     * @param apiId     the version that was requested, or null for the default document
     * @param error     the failure, as thrown; may be wrapped any number of times
     * @return the explanation to show to the user, never null
     */
    public ApiDocError describe(String serviceId, String apiId, Throwable error) {
        var described = explain(serviceId, apiId, error);

        var apiMessage = described.message().mapToApiMessage();
        return new ApiDocError(
            apiMessage.getMessageNumber(),
            apiMessage.getMessageKey(),
            apiMessage.getMessageContent(),
            apiMessage.getMessageReason(),
            apiMessage.getMessageAction(),
            described.incident().instanceId()
        );
    }

    /**
     * Describes the failure as the message body that the rest of the API Catalog API returns, so that a client of
     * the /apidoc endpoints reads a failure in the same shape, and under the same message number, as the service
     * page returns for the same cause.
     *
     * @param serviceId the service whose API documentation was requested
     * @param apiId     the version that was requested, or null for the default document
     * @param error     the failure, as thrown
     * @return the message to return to the caller, never null and never carrying the text of the exception
     */
    public ApiMessageView describeAsView(String serviceId, String apiId, Throwable error) {
        var described = explain(serviceId, apiId, error);

        var apiMessage = described.message().mapToApiMessage();
        apiMessage.setMessageInstanceId(described.incident().instanceId());
        return new ApiMessageView(List.of(apiMessage));
    }

    /**
     * Whether the failure means that there is no document to return, which the /apidoc endpoints answer with a 404.
     * Any other cause is a failure of the API Catalog or of the service, not a request for something that is absent.
     *
     * @param error the failure, as thrown; may be wrapped any number of times
     * @return true where the document was not found
     */
    public boolean isNotFound(Throwable error) {
        return causeChain(error).stream().anyMatch(ApiDocNotFoundException.class::isInstance);
    }

    /**
     * The authored message for this failure, and the incident it belongs to.
     */
    private record Described(Message message, Incident incident) {
    }

    private Described explain(String serviceId, String apiId, Throwable error) {
        var status = errorStatusOf(error);
        var key = classify(error);

        // The service id is the only insert, and the status where there is one. Both are already known to whoever
        // is looking at this service in the API Catalog, so neither tells a caller anything new about the system.
        Message message = status == null
            ? messageService.createMessage(key, serviceId)
            : messageService.createMessage(key, serviceId, status);

        return new Described(message, report(new DocId(serviceId, apiId), key, message, error));
    }

    /**
     * Logs the underlying error the first time a service fails this way, and whenever the cause changes.
     * <p>
     * The API Catalog UI polls every thirty seconds and nothing on this path is cached, so logging each occurrence
     * would produce a warning and a stack trace twice a minute for every broken service on screen. Reporting once
     * per cause instead keeps the id meaningful: it stays the same while the problem lasts, so what the browser
     * shows matches exactly one entry in the log rather than one of the hundreds an hour would hold.
     *
     * @return the incident this document is in, whose id is the one to show
     */
    private Incident report(DocId docId, String key, Message message, Throwable error) {
        var fresh = new Incident(key, UUID.randomUUID().toString());
        var incident = incidents.compute(docId,
            (id, previous) -> previous != null && previous.messageKey().equals(key) ? previous : fresh);

        if (incident == fresh) {
            log.warn("API documentation '{}' was not retrieved [{}, messageInstanceId={}]",
                docId, message.getMessageTemplate().getNumber(), incident.instanceId(), error);
        } else {
            log.debug("API documentation '{}' is still not retrieved [messageInstanceId={}]",
                docId, incident.instanceId(), error);
        }
        return incident;
    }

    /**
     * Forgets the failure the default document of a service was in.
     *
     * @param serviceId the service that succeeded
     */
    public void clear(String serviceId) {
        clear(serviceId, null);
    }

    /**
     * Forgets the failure a document was in, so that the next one is reported again rather than treated as a repeat.
     * Call it whenever the API documentation of a service is retrieved successfully.
     *
     * @param serviceId the service that succeeded
     * @param apiId     the version that was retrieved, or null for the default document
     */
    public void clear(String serviceId, String apiId) {
        incidents.remove(new DocId(serviceId, apiId));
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
