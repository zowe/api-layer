/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ZoweYamlLoggingDerivationTest {

    private static Map<String, Object> derive(String yaml) {
        return ZoweYamlDerivationTestSupport.derive(yaml, Map.of("ZWE_haInstance_hostname", "myhost"));
    }

    @Test
    void givenNoLoggingConfig_whenDerived_thenReferenceDefaultsAreUsed() {
        Map<String, Object> properties = derive("""
            zowe:
              externalDomains:
                - myhost
            """);

        assertEquals("info", properties.get("spring.profiles.active"));
        assertEquals("false", properties.get("apiml.logging.toFile.enabled"));
        assertEquals("false", properties.get("apiml.logging.toFile.debugOnly"));
        assertFalse(properties.containsKey("logging.config"));
        assertFalse(properties.containsKey("logging.level.org.zowe.apiml"));
    }

    @Test
    void givenDebugEnabled_whenDerived_thenDebugProfileAndLogToFileAreEnabled() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                debug: true
                logging:
                  level: warn
                  debug:
                    gateway: true
            """);

        assertEquals("warn,debug", properties.get("spring.profiles.active"));
        assertEquals("true", properties.get("apiml.logging.toFile.enabled"));
        assertEquals("false", properties.get("apiml.logging.toFile.debugOnly"));
    }

    @Test
    void givenLegacyGatewayDebug_whenDerived_thenDebugProfileIsUsed() {
        Map<String, Object> properties = derive("""
            components:
              gateway:
                debug: true
            """);

        assertEquals("info,debug", properties.get("spring.profiles.active"));
    }

    @Test
    void givenFeatureDebug_whenDerived_thenDebugCommonAndEachFeatureProfileAreAppendedInOrder() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                logging:
                  debug:
                    gateway: true
                    wiretap: true
                    caching: true
            """);

        assertEquals("info,debug-common,debug-gateway,debug-caching,debug-wiretap",
            properties.get("spring.profiles.active"));
        assertEquals("true", properties.get("apiml.logging.toFile.enabled"));
    }

    @Test
    void givenDebugOnlyToFileWithoutLogToFile_whenDerived_thenItIsIgnored() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                logging:
                  toFile:
                    debugOnly: true
            """);

        assertEquals("false", properties.get("apiml.logging.toFile.enabled"));
        assertEquals("false", properties.get("apiml.logging.toFile.debugOnly"));
    }

    @Test
    void givenDebugOnlyToFileWithFeatureDebug_whenDerived_thenBothAreEnabled() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                logging:
                  debug:
                    catalog: true
                  toFile:
                    debugOnly: true
            """);

        assertEquals("true", properties.get("apiml.logging.toFile.enabled"));
        assertEquals("true", properties.get("apiml.logging.toFile.debugOnly"));
    }

    @Test
    void givenLogToFileEnabledAndLoggerLevels_whenDerived_thenValidEntriesBecomeLoggerProperties() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                logging:
                  config: /var/zowe/logback.xml
                  toFile:
                    enabled: true
                  loggerLevels: org.zowe.apiml=DEBUG, org.apache.http=TRACE,invalid,=BAD,missingValue=
            """);

        assertEquals("true", properties.get("apiml.logging.toFile.enabled"));
        assertEquals("false", properties.get("apiml.logging.toFile.debugOnly"));
        assertEquals("DEBUG", properties.get("logging.level.org.zowe.apiml"));
        assertEquals("TRACE", properties.get("logging.level.org.apache.http"));
        assertEquals("/var/zowe/logback.xml", properties.get("logging.config"));
        assertFalse(properties.containsKey("logging.level.invalid"));
        assertFalse(properties.containsKey("logging.level."));
        assertFalse(properties.containsKey("logging.level.missingValue"));
    }

    @Test
    void givenLoggerLevelsAsYamlList_whenDerived_thenValidEntriesBecomeLoggerProperties() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                logging:
                  loggerLevels:
                    - org.zowe.apiml=DEBUG
                    - org.apache.http=TRACE
                    - invalid
            """);

        assertEquals("DEBUG", properties.get("logging.level.org.zowe.apiml"));
        assertEquals("TRACE", properties.get("logging.level.org.apache.http"));
        assertFalse(properties.containsKey("logging.level.invalid"));
    }

    @Test
    void givenBaseProfilesAndLoggingLevel_whenDerived_thenProfilesArePrefixedAndMergedInReferenceOrder() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                spring:
                  profiles:
                    active: base,extra
                logging:
                  level: debug
            """);

        assertEquals("base,extra,debug", properties.get("spring.profiles.active"));
    }

    @Test
    void givenZosOsAndConfiguredProfiles_whenProfilesDerived_thenZosProfileIsAddedAfterThemAndBeforeTheLevel() {
        ZoweYamlDerivationContext context = ZoweYamlDerivationTestSupport.context("""
            components:
              apiml:
                spring:
                  profiles:
                    active: base
            """, Map.of("ZWE_haInstance_hostname", "myhost"), "z/OS");

        assertEquals("base,zos,info", new ZoweYamlLoggingDerivation(context).profiles());
        assertEquals("base,zos,info", new ZoweYamlAttlsDerivation(context).derive().get("spring.profiles.active"));
    }

    @Test
    void givenZosOsWithoutConfiguredProfiles_whenProfilesDerived_thenZosProfilePrecedesTheLevel() {
        ZoweYamlDerivationContext context = ZoweYamlDerivationTestSupport.context("""
            zowe:
              externalDomains:
                - myhost
            """, Map.of("ZWE_haInstance_hostname", "myhost"), "z/OS");

        assertEquals("zos,info", new ZoweYamlLoggingDerivation(context).profiles());
    }

    @Test
    void givenZosOsAndDebugEnabled_whenProfilesDerived_thenZosProfileKeepsReferenceOrder() {
        ZoweYamlDerivationContext context = ZoweYamlDerivationTestSupport.context("""
            components:
              apiml:
                debug: true
                logging:
                  level: warn
            """, Map.of("ZWE_haInstance_hostname", "myhost"), "z/OS");

        assertEquals("zos,warn,debug", new ZoweYamlLoggingDerivation(context).profiles());
    }

    @Test
    void givenNonZosOs_whenProfilesDerived_thenNoZosProfileIsAdded() {
        ZoweYamlDerivationContext context = ZoweYamlDerivationTestSupport.context("""
            components:
              apiml:
                spring:
                  profiles:
                    active: base
            """, Map.of("ZWE_haInstance_hostname", "myhost"), "Linux");

        assertEquals("base,info", new ZoweYamlLoggingDerivation(context).profiles());
    }

}
