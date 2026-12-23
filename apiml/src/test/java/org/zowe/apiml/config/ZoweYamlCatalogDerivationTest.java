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

class ZoweYamlCatalogDerivationTest {

    private static Map<String, Object> derive(String yaml) {
        return ZoweYamlDerivationTestSupport.derive(yaml, Map.of());
    }

    @Test
    void givenNoCatalogConfig_whenDerived_thenReferenceEmptyAndFalseDefaultsAreUsed() {
        Map<String, Object> properties = derive("zowe:\n  externalDomains:\n    - localhost\n");

        assertEquals("", properties.get("apiml.catalog.customStyle.backgroundColor"));
        assertEquals("", properties.get("apiml.catalog.customStyle.docLink"));
        assertEquals("", properties.get("apiml.catalog.customStyle.fontFamily"));
        assertEquals("", properties.get("apiml.catalog.customStyle.headerColor"));
        assertEquals("", properties.get("apiml.catalog.customStyle.logo"));
        assertEquals("", properties.get("apiml.catalog.customStyle.textColor"));
        assertEquals("", properties.get("apiml.catalog.customStyle.titlesColor"));
        assertEquals("false", properties.get("apiml.catalog.hide.serviceInfo"));
    }

    @Test
    void givenLegacyApiCatalogNamespace_whenDerived_thenItsValuesSupplyTheDefaults() {
        Map<String, Object> properties = derive("""
            components:
              api-catalog:
                apiml:
                  catalog:
                    customStyle:
                      backgroundColor: '#000000'
                      logo: /legacy-logo.png
                    hide:
                      serviceInfo: true
            """);

        assertEquals("#000000", properties.get("apiml.catalog.customStyle.backgroundColor"));
        assertEquals("/legacy-logo.png", properties.get("apiml.catalog.customStyle.logo"));
        assertEquals("true", properties.get("apiml.catalog.hide.serviceInfo"));
    }

    @Test
    void givenComponentsApimlAndLegacyApiCatalog_whenBothSet_thenComponentsApimlWins() {
        Map<String, Object> properties = derive("""
            components:
              apiml:
                apiml:
                  catalog:
                    customStyle:
                      backgroundColor: '#ffffff'
                      textColor: '#101010'
                    hide:
                      serviceInfo: true
              api-catalog:
                apiml:
                  catalog:
                    customStyle:
                      backgroundColor: '#000000'
                      docLink: https://legacy.example.com/docs
                      textColor: '#202020'
                    hide:
                      serviceInfo: false
            """);

        assertEquals("#ffffff", properties.get("apiml.catalog.customStyle.backgroundColor"));
        assertEquals("#101010", properties.get("apiml.catalog.customStyle.textColor"));
        assertEquals("https://legacy.example.com/docs", properties.get("apiml.catalog.customStyle.docLink"));
        assertEquals("true", properties.get("apiml.catalog.hide.serviceInfo"));
    }

}
