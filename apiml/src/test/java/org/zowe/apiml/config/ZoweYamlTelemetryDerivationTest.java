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

class ZoweYamlTelemetryDerivationTest {

    private static Map<String, Object> derive(String yaml) {
        return ZoweYamlDerivationTestSupport.derive(yaml, Map.of());
    }

    @Test
    void givenTelemetryUnset_whenDerived_thenSdkIsDisabledAndReferenceDefaultsAreUsed() {
        Map<String, Object> properties = derive("zowe:\n  externalDomains:\n    - localhost\n");

        assertEquals("true", properties.get("otel.sdk.disabled"));
        assertEquals("http://localhost:4318", properties.get("otel.exporter.otlp.endpoint"));
        assertEquals("http/protobuf", properties.get("otel.exporter.otlp.protocol"));
        assertEquals("otlp", properties.get("otel.logs.exporter"));
        assertEquals("otlp", properties.get("otel.metrics.exporter"));
        assertEquals("otlp", properties.get("otel.traces.exporter"));
        assertFalse(properties.containsKey("otel.resource.attributes.service.name"));
    }

    @Test
    void givenTelemetryEnabledWithAttributes_whenDerived_thenSdkIsEnabledAndAttributesAreWritten() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                telemetry:
                  enabled: true
                  service:
                    name: apiml-service
                    namespace: zowe
                  exporter:
                    endpoint: http://otel.example.com:4318
                    protocol: grpc
                  logs:
                    exporter: logging
                  metrics:
                    exporter: none
                  traces:
                    exporter: none
                  attributes:
                    deployment:
                      environment:
                        name: prod
                    zos:
                      sysplex:
                        name: SYSA
                      smf:
                        id: SMF1
                    mainframe:
                      lpar:
                        name: LPAR1
            """);

        assertEquals("false", properties.get("otel.sdk.disabled"));
        assertEquals("http://otel.example.com:4318", properties.get("otel.exporter.otlp.endpoint"));
        assertEquals("grpc", properties.get("otel.exporter.otlp.protocol"));
        assertEquals("logging", properties.get("otel.logs.exporter"));
        assertEquals("none", properties.get("otel.metrics.exporter"));
        assertEquals("none", properties.get("otel.traces.exporter"));
        assertEquals("prod", properties.get("otel.resource.attributes.deployment.environment.name"));
        assertEquals("apiml-service", properties.get("otel.resource.attributes.service.name"));
        assertEquals("zowe", properties.get("otel.resource.attributes.service.namespace"));
        assertEquals("SYSA", properties.get("otel.resource.attributes.zos.sysplex.name"));
        assertEquals("SMF1", properties.get("otel.resource.attributes.zos.smf.id"));
        assertEquals("LPAR1", properties.get("otel.resource.attributes.mainframe.lpar.name"));
    }

    @Test
    void givenOnlySomeAttributes_whenDerived_thenUnsetAttributesAreNotEmitted() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                telemetry:
                  enabled: 'TRUE'
                  service:
                    name: apiml-service
            """);

        // The reference compares against the exact string "true"
        assertEquals("true", properties.get("otel.sdk.disabled"));
        assertEquals("apiml-service", properties.get("otel.resource.attributes.service.name"));
        assertFalse(properties.containsKey("otel.resource.attributes.service.namespace"));
        assertFalse(properties.containsKey("otel.resource.attributes.deployment.environment.name"));
    }

}
