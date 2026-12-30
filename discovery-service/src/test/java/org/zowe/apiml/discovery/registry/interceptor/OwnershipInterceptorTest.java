/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry.interceptor;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.turbo.DuplicateMessageFilter;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.registry.RegistryAccessDeniedException;
import org.zowe.apiml.registry.RegistryReplicationDeniedException;
import org.zowe.apiml.registry.spi.RegistryCaller;
import org.zowe.apiml.registry.spi.RegistryOperation;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-2 (A4) / Q6: the ownership policy's modes, mapping format and warn-once behaviour.
 */
class OwnershipInterceptorTest {

    private static final String GATEWAY_SUBJECT = "CN=gateway,OU=api,O=Zowe";
    private static final String ZOSMF_SUBJECT = "CN=zosmf,OU=api,O=Zowe";
    private static final RegistryCaller GATEWAY = RegistryCaller.ofCertificate(GATEWAY_SUBJECT);
    private static final RegistryCaller ZOSMF = RegistryCaller.ofCertificate(ZOSMF_SUBJECT);

    private static final String MAPPING = GATEWAY_SUBJECT + "=>gateway; " + ZOSMF_SUBJECT + " => zosmf, zosmf-alt";

    private final Logger logger = (Logger) LoggerFactory.getLogger(OwnershipInterceptor.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private List<DuplicateMessageFilter> removedDuplicateFilters = List.of();

    @BeforeAll
    static void loadMessages() {
        YamlMessageServiceInstance.getInstance().loadMessages("/discovery-log-messages.yml");
    }

    @BeforeEach
    void attachAppender() {
        // A Spring Boot test in the same JVM initialises logging from logback-spring.xml, whose
        // ApimlDuplicateMessagesFilter (AllowedRepetitions=0) drops a ZWEAD708W line identical to one logged by an
        // earlier test. Detach it for the duration of the test so the captured log does not depend on test
        // order; tearDown restores it.
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        removedDuplicateFilters = context.getTurboFilterList().stream()
            .filter(DuplicateMessageFilter.class::isInstance)
            .map(DuplicateMessageFilter.class::cast)
            .toList();
        removedDuplicateFilters.forEach(context.getTurboFilterList()::remove);
        appender.list.clear();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        appender.stop();
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        removedDuplicateFilters.forEach(context.getTurboFilterList()::add);
        removedDuplicateFilters = List.of();
    }

    private OwnershipInterceptor interceptor(OwnershipInterceptor.Mode mode, String mapping) {
        return new OwnershipInterceptor(mode, mapping);
    }

    private OwnershipInterceptor interceptor(OwnershipInterceptor.Mode mode, String mapping, String peers) {
        return new OwnershipInterceptor(mode, mapping, peers);
    }

    @Nested
    class Mapping {

        @Test
        @DisplayName("parses principal => serviceId[,serviceId] entries separated by semicolons")
        void parsesMapping() {
            Map<String, Set<String>> parsed = OwnershipInterceptor.parseMapping(MAPPING);

            assertEquals(Set.of("gateway"), parsed.get(GATEWAY_SUBJECT));
            assertEquals(Set.of("zosmf", "zosmf-alt"), parsed.get(ZOSMF_SUBJECT));
            assertEquals(2, parsed.size());
        }

        @Test
        void blankMappingIsEmpty() {
            assertTrue(OwnershipInterceptor.parseMapping(null).isEmpty());
            assertTrue(OwnershipInterceptor.parseMapping("   ").isEmpty());
            assertTrue(OwnershipInterceptor.parseMapping("").isEmpty());
        }

        @Test
        @DisplayName("a malformed entry fails at construction instead of silently allowing traffic")
        void malformedMappingIsRejected() {
            assertThrows(IllegalArgumentException.class, () -> OwnershipInterceptor.parseMapping("CN=a=gateway"));
            assertThrows(IllegalArgumentException.class, () -> OwnershipInterceptor.parseMapping("CN=a=>"));
            assertThrows(IllegalArgumentException.class, () -> OwnershipInterceptor.parseMapping("=>gateway"));
        }

        @Test
        void modeParsingIsCaseInsensitiveAndRejectsUnknownValues() {
            assertEquals(OwnershipInterceptor.Mode.OFF, OwnershipInterceptor.Mode.parse("OFF"));
            assertEquals(OwnershipInterceptor.Mode.WARN, OwnershipInterceptor.Mode.parse(" warn "));
            assertEquals(OwnershipInterceptor.Mode.ENFORCE, OwnershipInterceptor.Mode.parse("Enforce"));
            assertEquals(OwnershipInterceptor.Mode.WARN, OwnershipInterceptor.Mode.parse(null));
            assertEquals(OwnershipInterceptor.Mode.WARN, OwnershipInterceptor.Mode.parse(""));
            assertThrows(IllegalArgumentException.class, () -> OwnershipInterceptor.Mode.parse("block"));
        }

    }

    @Nested
    class Off {

        @Test
        @DisplayName("off allows every write and logs nothing")
        void offIsANoOp() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.OFF, MAPPING);

            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.UPDATE_METADATA, "zosmf", "localhost:zosmf:10010", GATEWAY));
            assertTrue(appender.list.isEmpty());
        }

    }

    @Nested
    class EmptyMapping {

        @Test
        @DisplayName("with no mapping configured the policy is a no-op in every mode (Q6)")
        void emptyMappingIsANoOpEvenWhenEnforcing() {
            for (OwnershipInterceptor.Mode mode : OwnershipInterceptor.Mode.values()) {
                OwnershipInterceptor interceptor = interceptor(mode, "");

                assertDoesNotThrow(() -> interceptor.authorize(
                    RegistryOperation.REGISTER, "anything", "localhost:anything:10010", GATEWAY));
                assertDoesNotThrow(() -> interceptor.authorize(
                    RegistryOperation.CANCEL, "anything", "localhost:anything:10010", RegistryCaller.UNIDENTIFIED));
            }
            assertTrue(appender.list.isEmpty());
        }

    }

    @Nested
    class Warn {

        @Test
        @DisplayName("warn allows the write and logs one ZWEAD708W line per principal and serviceId")
        void warnsOncePerPrincipalAndService() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.WARN, MAPPING);

            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.REGISTER, "zosmf", "localhost:zosmf:10010", GATEWAY));
            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.UPDATE_METADATA, "zosmf", "localhost:zosmf:10010", GATEWAY));
            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.UPDATE_METADATA, "zosmf", "localhost:zosmf:10011", GATEWAY));
            assertEquals(1, appender.list.size(), "one line for the pair, not one per request");

            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.CANCEL, "gateway", "localhost:gateway:10010", ZOSMF));
            assertEquals(2, appender.list.size(), "a different pair gets its own line");

            String message = appender.list.get(0).getFormattedMessage();
            assertTrue(message.contains("ZWEAD708W"), message);
            assertTrue(message.contains(GATEWAY_SUBJECT), message);
            assertTrue(message.contains("zosmf"), message);
        }

        @Test
        void anOwnedServiceIsNotReported() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.WARN, MAPPING);

            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.UPDATE_METADATA, "ZOSMF", "localhost:zosmf:10010", ZOSMF));

            assertTrue(appender.list.isEmpty(), "serviceIds are matched case-insensitively");
        }

    }

    @Nested
    class Enforce {

        @Test
        @DisplayName("an owner may write its service, another principal may not")
        void ownerAllowedOtherRefused() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.ENFORCE, MAPPING);

            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.REGISTER, "Zosmf", "localhost:zosmf:10010", ZOSMF));

            RegistryAccessDeniedException refused = assertThrows(RegistryAccessDeniedException.class,
                () -> interceptor.authorize(
                    RegistryOperation.UPDATE_METADATA, "zosmf", "localhost:zosmf:10010", GATEWAY));

            assertEquals(GATEWAY_SUBJECT, refused.principal());
            assertEquals("zosmf", refused.serviceId());
            assertEquals(1, appender.list.size());
            assertTrue(appender.list.get(0).getFormattedMessage().contains("ZWEAD708W"));
        }

        @Test
        @DisplayName("a basic-auth caller is mapped by its user name (DISABLED certificate mode)")
        void basicAuthUserIsMappedByUserName() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.ENFORCE, "discoveryuser=>gateway");

            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.REGISTER, "gateway", "localhost:gateway:10010",
                RegistryCaller.ofUser("discoveryuser")));
            assertThrows(RegistryAccessDeniedException.class, () -> interceptor.authorize(
                RegistryOperation.REGISTER, "gateway", "localhost:gateway:10010",
                RegistryCaller.ofUser("someone-else")));
        }

        @Test
        @DisplayName("a caller with no identity owns nothing and is refused when a mapping is configured")
        void unidentifiedCallerIsRefused() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.ENFORCE, MAPPING);

            RegistryAccessDeniedException refused = assertThrows(RegistryAccessDeniedException.class,
                () -> interceptor.authorize(RegistryOperation.REGISTER, "gateway", "localhost:gateway:10010",
                    RegistryCaller.UNIDENTIFIED));

            assertEquals("unidentified", refused.principal());
            assertEquals("gateway", refused.serviceId());
            assertTrue(appender.list.get(0).getFormattedMessage().contains("'unidentified'"));
        }

        @Test
        @DisplayName("a configured DN is normalised to RFC 2253, so keytool spacing matches; a different value is another caller")
        void configuredDnIsNormalisedToRfc2253() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.ENFORCE,
                "CN=gateway, OU=api, O=Zowe=>gateway");

            assertDoesNotThrow(() -> interceptor.authorize(
                RegistryOperation.REGISTER, "gateway", "localhost:gateway:10010",
                RegistryCaller.ofCertificate("CN=gateway,OU=api,O=Zowe")));
            assertThrows(RegistryAccessDeniedException.class, () -> interceptor.authorize(
                RegistryOperation.REGISTER, "gateway", "localhost:gateway:10010",
                RegistryCaller.ofCertificate("CN=gateway,OU=api,O=other")));
        }

    }

    @Nested
    class PeersReplication {

        private static final String PEER_SUBJECT = "CN=peer,OU=api,O=Zowe";
        private static final RegistryCaller PEER = RegistryCaller.ofCertificate(PEER_SUBJECT);

        @Test
        @DisplayName("peers are a ';'-separated list of principals, normalised like the mapping principals")
        void peersAreParsedAndNormalised() {
            Set<String> peers = OwnershipInterceptor.parsePeers(
                "CN=peer-a, OU=api, O=Zowe; discoveryuser ;");

            assertEquals(Set.of("CN=peer-a,OU=api,O=Zowe", "discoveryuser"), peers);
            assertTrue(OwnershipInterceptor.parsePeers(null).isEmpty());
            assertTrue(OwnershipInterceptor.parsePeers("  ").isEmpty());
        }

        @Test
        @DisplayName("enforce lets a configured peer replicate and refuses any other caller")
        void enforceAllowsOnlyConfiguredPeers() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.ENFORCE,
                MAPPING, PEER_SUBJECT);

            assertDoesNotThrow(() -> interceptor.authorizeReplication(PEER));
            assertTrue(appender.list.isEmpty());

            RegistryReplicationDeniedException refused = assertThrows(RegistryReplicationDeniedException.class,
                () -> interceptor.authorizeReplication(GATEWAY));
            assertEquals(GATEWAY_SUBJECT, refused.principal());
            assertEquals(1, appender.list.size());
            assertTrue(appender.list.get(0).getFormattedMessage().contains("ZWEAD710W"));
            assertTrue(appender.list.get(0).getFormattedMessage().contains(GATEWAY_SUBJECT));

            assertThrows(RegistryReplicationDeniedException.class,
                () -> interceptor.authorizeReplication(RegistryCaller.UNIDENTIFIED));
        }

        @Test
        @DisplayName("enforce refuses a caller the mapping owns when it is not listed as a peer")
        void mappingOwnershipDoesNotMakeAPeer() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.ENFORCE,
                MAPPING, PEER_SUBJECT);

            assertThrows(RegistryReplicationDeniedException.class,
                () -> interceptor.authorizeReplication(ZOSMF));
        }

        @Test
        @DisplayName("warn allows an unlisted batch and logs it once per principal")
        void warnLogsOnceAndAllows() {
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.WARN,
                MAPPING, PEER_SUBJECT);

            assertDoesNotThrow(() -> interceptor.authorizeReplication(GATEWAY));
            assertDoesNotThrow(() -> interceptor.authorizeReplication(GATEWAY));

            assertEquals(1, appender.list.size());
            assertTrue(appender.list.get(0).getFormattedMessage().contains("ZWEAD710W"));
        }

        @Test
        @DisplayName("off and an empty mapping do not restrict replication either")
        void offAndEmptyMappingAreNoOps() {
            OwnershipInterceptor off = interceptor(OwnershipInterceptor.Mode.OFF, MAPPING, PEER_SUBJECT);
            OwnershipInterceptor empty = interceptor(OwnershipInterceptor.Mode.ENFORCE, "", "");
            OwnershipInterceptor enforceNoPeers = interceptor(OwnershipInterceptor.Mode.ENFORCE, MAPPING);

            assertDoesNotThrow(() -> off.authorizeReplication(GATEWAY));
            assertDoesNotThrow(() -> empty.authorizeReplication(GATEWAY));
            assertTrue(appender.list.isEmpty(), "neither off nor an empty mapping logs anything");

            assertThrows(RegistryReplicationDeniedException.class,
                () -> enforceNoPeers.authorizeReplication(PEER));
            assertEquals(1, appender.list.size(), "enforce logs the refusal once");
        }

    }

    @Nested
    class Sanitizing {

        @Test
        @DisplayName("control characters in a caller-controlled identifier cannot forge log lines")
        void controlCharactersAreNeutralised() {
            String forged = "CN=evil\nZWEAD000E forged\rline";
            OwnershipInterceptor interceptor = interceptor(OwnershipInterceptor.Mode.WARN, MAPPING);

            interceptor.authorize(RegistryOperation.REGISTER, "gate\nway", "localhost:gateway:10010",
                RegistryCaller.ofCertificate(forged));

            assertEquals(1, appender.list.size());
            String message = appender.list.get(0).getFormattedMessage();
            assertFalse(message.contains("\n"), message);
            assertFalse(message.contains("\r"), message);
            assertTrue(message.contains("CN=evil_ZWEAD000E forged_line"), message);
            assertTrue(message.contains("gate_way"), message);
        }

    }

}
