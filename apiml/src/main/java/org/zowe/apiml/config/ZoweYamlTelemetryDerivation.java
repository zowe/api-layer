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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OpenTelemetry system property derivations from the reference launcher.
 *
 * <p>Reference lines: {@code apiml-package/src/main/resources/bin/start.sh:455-480,625-630}
 * at commit 861094c17. The otel.* properties are Spring properties: they are read through the
 * Spring Environment ({@code @Value} and {@code @ConditionalOnProperty} in apiml-common and the
 * services), so the loader adds them to its property source.</p>
 */
final class ZoweYamlTelemetryDerivation {

    private final ZoweYamlDerivationContext context;

    ZoweYamlTelemetryDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        Map<String, Object> properties = new LinkedHashMap<>();
        // start.sh:456-460,629: disabled unless telemetry.enabled is exactly "true"
        boolean disabled = !"true".equals(context.configs("telemetry_enabled"));
        properties.put("otel.sdk.disabled", String.valueOf(disabled));
        properties.put("otel.exporter.otlp.endpoint", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("telemetry_exporter_endpoint"), "http://localhost:4318")); // start.sh:625
        properties.put("otel.exporter.otlp.protocol", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("telemetry_exporter_protocol"), "http/protobuf")); // start.sh:626
        properties.put("otel.logs.exporter", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("telemetry_logs_exporter"), "otlp")); // start.sh:627
        properties.put("otel.metrics.exporter", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("telemetry_metrics_exporter"), "otlp")); // start.sh:628
        properties.put("otel.traces.exporter", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("telemetry_traces_exporter"), "otlp")); // start.sh:630

        // start.sh:462-479: each resource attribute is passed only when configured
        putIfConfigured(properties, "otel.resource.attributes.deployment.environment.name",
            "telemetry_attributes_deployment_environment_name");
        putIfConfigured(properties, "otel.resource.attributes.service.name", "telemetry_service_name");
        putIfConfigured(properties, "otel.resource.attributes.service.namespace", "telemetry_service_namespace");
        putIfConfigured(properties, "otel.resource.attributes.zos.sysplex.name",
            "telemetry_attributes_zos_sysplex_name");
        putIfConfigured(properties, "otel.resource.attributes.zos.smf.id", "telemetry_attributes_zos_smf_id");
        putIfConfigured(properties, "otel.resource.attributes.mainframe.lpar.name",
            "telemetry_attributes_mainframe_lpar_name");
        return properties;
    }

    private void putIfConfigured(Map<String, Object> properties, String property, String configKey) {
        String value = context.configs(configKey);
        if (value != null && !value.isEmpty()) {
            properties.put(property, value);
        }
    }

}
