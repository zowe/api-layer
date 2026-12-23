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
 * API Catalog customization derivations from the reference launcher.
 *
 * <p>Reference lines: {@code apiml-package/src/main/resources/bin/start.sh:498-505} at
 * commit 861094c17. Defaults are empty strings / {@code false}; the legacy
 * {@code components.api-catalog} namespace is the fallback.</p>
 */
final class ZoweYamlCatalogDerivation {

    private static final String[] CUSTOM_STYLE_KEYS = {
        "backgroundColor", "docLink", "fontFamily", "headerColor", "logo", "textColor", "titlesColor"
    };

    private final ZoweYamlDerivationContext context;

    ZoweYamlCatalogDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (String key : CUSTOM_STYLE_KEYS) {
            String configKey = "apiml_catalog_customStyle_" + key;
            properties.put("apiml.catalog.customStyle." + key, ZoweYamlDerivationContext.orEmpty(
                ZoweYamlDerivationContext.firstNonEmpty(
                    context.configs(configKey),
                    context.apiCatalog(configKey)))); // start.sh:498-504
        }
        properties.put("apiml.catalog.hide.serviceInfo", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_catalog_hide_serviceInfo"),
            context.apiCatalog("apiml_catalog_hide_serviceInfo"),
            "false")); // start.sh:505
        return properties;
    }

}
