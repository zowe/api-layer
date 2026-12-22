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

import com.fasterxml.jackson.core.JsonParseException;
import jakarta.validation.UnexpectedTypeException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.apicatalog.exceptions.ApiDocErrorStatusException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocNotFoundException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocTransformationException;
import org.zowe.apiml.apicatalog.exceptions.ApiDocUrlNotRegisteredException;
import org.zowe.apiml.apicatalog.model.APIService;
import org.zowe.apiml.apicatalog.model.ApiDocError;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;

import javax.net.ssl.SSLHandshakeException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.security.cert.CertPathBuilderException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiDocErrorServiceTest {

    private static final String SERVICE_ID = "discoverableclient";

    /**
     * The real message catalog, so that these tests also prove the authored entries parse and that every key the
     * classifier can return is defined. A mocked MessageService would let a typo in a key reach production.
     */
    private final MessageService messageService = new YamlMessageService("/apicatalog-log-messages.yml");

    private final ApiDocErrorService underTest = new ApiDocErrorService(messageService);

    @Nested
    class GivenATlsFailure {

        @Test
        void whenHandshakeFailed_thenReportItAsNotTrusted() {
            ApiDocError error = underTest.describe(SERVICE_ID, new SSLHandshakeException("PKIX path building failed"));

            assertEquals("ZWEAC107W", error.getMessageNumber());
            assertEquals(ApiDocErrorService.TLS_NOT_TRUSTED, error.getMessageKey());
            assertTrue(error.getMessageAction().contains("truststore"));
        }

        @Test
        void whenTheCertificatePathIsRejected_thenReportItAsNotTrusted() {
            ApiDocError error = underTest.describe(SERVICE_ID, new CertPathBuilderException("no trust anchor"));

            assertEquals("ZWEAC107W", error.getMessageNumber());
        }

        @Test
        void whenTheFailureIsWrapped_thenReportTheCauseThatNamesIt() {
            var wrapped = new IllegalStateException("could not complete the request",
                new RuntimeException("connection closed", new SSLHandshakeException("bad certificate")));

            ApiDocError error = underTest.describe(SERVICE_ID, wrapped);

            assertEquals("ZWEAC107W", error.getMessageNumber());
        }

    }

    @Nested
    class GivenTheServiceCannotBeReached {

        @Test
        void whenTheConnectionIsRefused_thenReportItAsUnreachable() {
            ApiDocError error = underTest.describe(SERVICE_ID, new ConnectException("Connection refused"));

            assertEquals("ZWEAC108W", error.getMessageNumber());
            assertEquals(ApiDocErrorService.SERVICE_UNREACHABLE, error.getMessageKey());
        }

        @Test
        void whenTheHostIsUnknown_thenReportItAsUnreachable() {
            ApiDocError error = underTest.describe(SERVICE_ID, new UnknownHostException("nowhere"));

            assertEquals("ZWEAC108W", error.getMessageNumber());
        }

        @Test
        void whenTheRequestTimesOut_thenReportItAsUnreachable() {
            ApiDocError error = underTest.describe(SERVICE_ID, new TimeoutException("took too long"));

            assertEquals("ZWEAC108W", error.getMessageNumber());
        }

    }

    @Nested
    class GivenTheServiceAnsweredWithAnError {

        @Test
        void whenTheStatusIsNotOk_thenReportTheStatus() {
            ApiDocError error = underTest.describe(SERVICE_ID, new ApiDocErrorStatusException("server error", 503));

            assertEquals("ZWEAC109W", error.getMessageNumber());
            assertTrue(error.getMessageContent().contains("503"),
                "the status is the one insert that tells the user which service answered how: "
                    + error.getMessageContent());
        }

        @Test
        void whenTheStatusIsWrapped_thenStillReportTheStatus() {
            var wrapped = new IllegalStateException("retrieve failed",
                new ApiDocErrorStatusException("server error", 401));

            ApiDocError error = underTest.describe(SERVICE_ID, wrapped);

            assertEquals("ZWEAC109W", error.getMessageNumber());
            assertTrue(error.getMessageContent().contains("401"));
        }

    }

    @Nested
    class GivenTheDocumentUrlIsNotAccepted {

        @Test
        void whenTheUrlIsNotRegistered_thenNameTheSettingsThatControlIt() {
            ApiDocError error = underTest.describe(SERVICE_ID,
                new ApiDocUrlNotRegisteredException("Swagger URL validation failed"));

            assertEquals("ZWEAC110W", error.getMessageNumber());
            assertAll(
                () -> assertTrue(error.getMessageAction().contains("apiml.service.apiInfo.swaggerUrl")),
                () -> assertTrue(error.getMessageAction().contains("allowAnyApiDocUrl"))
            );
        }

    }

    @Nested
    class GivenTheDocumentCannotBeProcessed {

        /**
         * This, not ApiDocTransformationException, is what a malformed document actually raises: both
         * TransformApiDocService and the version specific services throw it when the parser cannot build a model
         * out of the response. Classifying only the transformation exception sent the common case to the generic
         * fallback, which is the unhelpful answer this whole change exists to remove.
         */
        @Test
        void whenTheResponseIsNotAnOpenApiDocument_thenReportItAsNotProcessable() {
            var cause = new UnexpectedTypeException("Response is not a Swagger or OpenAPI type object.");

            ApiDocError error = underTest.describe(SERVICE_ID, cause);

            assertEquals("ZWEAC111W", error.getMessageNumber());
            assertEquals(ApiDocErrorService.NOT_PROCESSABLE, error.getMessageKey());
        }

        @Test
        void whenTheDocumentCannotBeTransformed_thenReportItAsNotProcessable() {
            ApiDocError error = underTest.describe(SERVICE_ID,
                new ApiDocTransformationException("Could not convert Swagger to JSON"));

            assertEquals("ZWEAC111W", error.getMessageNumber());
            assertEquals(ApiDocErrorService.NOT_PROCESSABLE, error.getMessageKey());
        }

        /**
         * Local retrieval wraps the parse failure in ApiDocNotFoundException, so only the cause identifies it.
         */
        @Test
        void whenALocalDocumentCannotBeParsed_thenReportItAsNotProcessable() {
            var cause = new ApiDocNotFoundException("Cannot obtain API doc for " + SERVICE_ID,
                new JsonParseException(null, "unexpected character"));

            ApiDocError error = underTest.describe(SERVICE_ID, cause);

            assertEquals("ZWEAC111W", error.getMessageNumber());
        }

    }

    @Nested
    class GivenAnUnrecognisedFailure {

        @Test
        void thenFallBackToTheGenericCause() {
            ApiDocError error = underTest.describe(SERVICE_ID, new ApiDocNotFoundException("something else entirely"));

            assertEquals("ZWEAC112W", error.getMessageNumber());
            assertEquals(ApiDocErrorService.RETRIEVAL_FAILED, error.getMessageKey());
        }

        @Test
        void whenTheCauseChainIsCircular_thenTerminate() {
            var first = new IllegalStateException("first");
            var second = new IllegalStateException("second", first);
            first.initCause(second);

            ApiDocError error = underTest.describe(SERVICE_ID, first);

            assertEquals("ZWEAC112W", error.getMessageNumber());
        }

    }

    @Nested
    class GivenAnyFailure {

        /**
         * The whole point of the authored messages: whatever the exception says never reaches the browser, because
         * it can name internal hosts and paths (BC-004#no-sensitive-information-error-responses, CWE-209).
         */
        @Test
        void thenTheTextOfTheExceptionIsNotDisclosed() {
            var secret = "https://internal-lpar-07.corp.example.com:14080/zowe/apiDoc";
            var cause = new ConnectException("Connection refused to " + secret);

            ApiDocError error = underTest.describe(SERVICE_ID, cause);

            assertAll(
                () -> assertFalse(error.getMessageContent().contains(secret)),
                () -> assertFalse(error.getMessageReason().contains(secret)),
                () -> assertFalse(error.getMessageAction().contains(secret))
            );
        }

        @Test
        void thenCarryAnInstanceIdThatCorrelatesWithTheLog() {
            ApiDocError error = underTest.describe(SERVICE_ID, new ConnectException("refused"));

            assertNotNull(error.getMessageInstanceId(),
                "without it the authored text cannot be tied to the exception in the log");
        }

        @Test
        void thenNameTheServiceAndGiveAReasonAndAnAction() {
            ApiDocError error = underTest.describe(SERVICE_ID, new ConnectException("refused"));

            assertAll(
                () -> assertTrue(error.getMessageContent().contains(SERVICE_ID)),
                () -> assertNotNull(error.getMessageReason()),
                () -> assertNotNull(error.getMessageAction())
            );
        }

    }

    /**
     * The API Catalog UI polls every thirty seconds and nothing on this path is cached, so a failure reported on
     * every call would write a warning and a stack trace twice a minute for each broken service on screen. The
     * instance id is what makes the difference observable: it names the incident, so it stays the same while the
     * problem lasts and only a genuinely new report mints a new one.
     */
    @Nested
    class GivenTheSameFailureRepeats {

        @Test
        void thenKeepTheSameInstanceId() {
            ApiDocError first = underTest.describe(SERVICE_ID, new ConnectException("refused"));
            ApiDocError second = underTest.describe(SERVICE_ID, new ConnectException("refused"));
            ApiDocError third = underTest.describe(SERVICE_ID, new ConnectException("refused"));

            assertAll(
                () -> assertEquals(first.getMessageInstanceId(), second.getMessageInstanceId()),
                () -> assertEquals(first.getMessageInstanceId(), third.getMessageInstanceId())
            );
        }

        @Test
        void whenTheCauseChanges_thenReportItUnderANewId() {
            ApiDocError connect = underTest.describe(SERVICE_ID, new ConnectException("refused"));
            ApiDocError tls = underTest.describe(SERVICE_ID, new SSLHandshakeException("bad certificate"));

            assertNotEquals(connect.getMessageInstanceId(), tls.getMessageInstanceId());
        }

        @Test
        void whenAnotherServiceFails_thenItGetsItsOwnId() {
            ApiDocError one = underTest.describe(SERVICE_ID, new ConnectException("refused"));
            ApiDocError other = underTest.describe("another-service", new ConnectException("refused"));

            assertNotEquals(one.getMessageInstanceId(), other.getMessageInstanceId());
        }

        @Test
        void whenTheServiceRecoversAndFailsAgain_thenReportItUnderANewId() {
            ApiDocError before = underTest.describe(SERVICE_ID, new ConnectException("refused"));
            underTest.clear(SERVICE_ID);
            ApiDocError after = underTest.describe(SERVICE_ID, new ConnectException("refused"));

            assertNotEquals(before.getMessageInstanceId(), after.getMessageInstanceId(),
                "a failure that comes back after a success is a new incident, not a repeat");
        }

    }

    /**
     * The default document of a service is polled for every service on screen, while a version is fetched only when
     * the user selects it. They are separate documents and fail separately, so neither may take over or wipe the
     * incident of the other: that would mint a new id, and a new warning in the log, on every poll.
     */
    @Nested
    class GivenTwoDocumentsOfOneService {

        @Test
        void thenEachFailureKeepsItsOwnIncident() {
            ApiDocError defaultDoc = underTest.describe(SERVICE_ID, null, new ConnectException("refused"));
            ApiDocError version = underTest.describe(SERVICE_ID, "v2", new SSLHandshakeException("bad certificate"));
            ApiDocError defaultAgain = underTest.describe(SERVICE_ID, null, new ConnectException("refused"));

            assertAll(
                () -> assertNotEquals(defaultDoc.getMessageInstanceId(), version.getMessageInstanceId()),
                () -> assertEquals(defaultDoc.getMessageInstanceId(), defaultAgain.getMessageInstanceId(),
                    "the other document failing is not a change of cause for this one")
            );
        }

        @Test
        void whenOneSucceeds_thenTheIncidentOfTheOtherStands() {
            ApiDocError version = underTest.describe(SERVICE_ID, "v2", new ConnectException("refused"));
            underTest.clear(SERVICE_ID, null);
            ApiDocError versionAgain = underTest.describe(SERVICE_ID, "v2", new ConnectException("refused"));

            assertEquals(version.getMessageInstanceId(), versionAgain.getMessageInstanceId(),
                "the default document being retrieved says nothing about the version that is not");
        }

    }

    /**
     * A service id reaching the /apidoc endpoints is a path segment the caller wrote, while a lookup accepts it
     * however it is spelled: in a modulith deployment the registry is read with the id upper cased. One document
     * must stay one incident, or a caller could hold the same service in as many failures as there are ways to
     * write its name, each with its own id and its own warning.
     */
    @Nested
    class GivenTheServiceIsNamedInAnotherCase {

        @Test
        void thenItIsTheSameIncident() {
            ApiDocError lower = underTest.describe(SERVICE_ID, new ConnectException("refused"));
            ApiDocError upper = underTest.describe(SERVICE_ID.toUpperCase(), new ConnectException("refused"));

            assertEquals(lower.getMessageInstanceId(), upper.getMessageInstanceId());
        }

        @Test
        void thenARetrievalClearsItWhicheverCaseItNames() {
            ApiDocError before = underTest.describe(SERVICE_ID, new ConnectException("refused"));
            underTest.clear(SERVICE_ID.toUpperCase());
            ApiDocError after = underTest.describe(SERVICE_ID, new ConnectException("refused"));

            assertNotEquals(before.getMessageInstanceId(), after.getMessageInstanceId());
        }

    }

    @Nested
    class GivenAFailureToAnswerARequestWith {

        @Test
        void thenTheMessageViewCarriesTheCauseAndTheInstanceId() {
            var view = underTest.describeAsView(SERVICE_ID, "v2", new ConnectException("refused"));

            var message = view.getMessages().get(0);
            assertAll(
                () -> assertEquals("ZWEAC108W", message.getMessageNumber()),
                () -> assertNotNull(message.getMessageInstanceId()),
                () -> assertTrue(message.getMessageContent().contains(SERVICE_ID)),
                () -> assertFalse(message.getMessageContent().contains("refused"),
                    "the text of the exception belongs in the log, not in a response")
            );
        }

        @Test
        void thenOnlyAMissingDocumentIsANotFound() {
            assertAll(
                () -> assertTrue(underTest.isNotFound(new ApiDocNotFoundException("no doc"))),
                () -> assertTrue(underTest.isNotFound(new ApiDocUrlNotRegisteredException("not allowed"))),
                () -> assertTrue(underTest.isNotFound(new IllegalStateException("wrapped", new ApiDocNotFoundException("no doc")))),
                () -> assertFalse(underTest.isNotFound(new ConnectException("refused")))
            );
        }

    }

    @Nested
    class GivenAServiceToAnnotate {

        @Test
        void thenSetBothTheStructuredAndThePlainTextField() {
            var service = new APIService.Builder(SERVICE_ID).build();

            underTest.describeOn(service, new ApiDocUrlNotRegisteredException("Swagger URL validation failed"));

            assertAll(
                () -> assertNotNull(service.getApiDocError()),
                () -> assertEquals("ZWEAC110W", service.getApiDocError().getMessageNumber()),
                () -> assertEquals(service.getApiDocError().getMessageContent(), service.getApiDocErrorMessage(),
                    "the legacy field has to carry the authored text, not the text of the exception")
            );
        }

    }

}
