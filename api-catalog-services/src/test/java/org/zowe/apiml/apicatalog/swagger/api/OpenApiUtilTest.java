/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.swagger.api;

import org.junit.jupiter.api.Test;
import org.zowe.apiml.config.ApiInfo;
import org.zowe.apiml.product.instance.ServiceAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OpenApiUtilTest {

    private static final ServiceAddress GATEWAY = ServiceAddress.builder().scheme("https").hostname("gateway:10010").build();
    private static final String LINK_PREFIX = "\n\n[Swagger/OpenAPI JSON Document](https://gateway:10010/apicatalog/api/v1/apidoc/";

    @Test
    void givenApiWithVersion_thenLinkNamesApiIdAndVersion() {
        ApiInfo apiInfo = ApiInfo.builder().apiId("zowe.apiml.service").version("1.0.0").build();

        assertEquals(LINK_PREFIX + "service/zowe.apiml.service%201.0.0)",
            OpenApiUtil.getOpenApiLink("service", apiInfo, GATEWAY, "https"));
    }

    @Test
    void givenApiWithoutVersion_thenLinkNamesApiIdOnly() {
        ApiInfo apiInfo = ApiInfo.builder().apiId("ibm.zosmf").build();

        assertEquals(LINK_PREFIX + "ibmzosmf/ibm.zosmf)",
            OpenApiUtil.getOpenApiLink("ibmzosmf", apiInfo, GATEWAY, "https"));
    }

    @Test
    void givenNoApiInfo_thenLinkNamesServiceOnly() {
        assertEquals(LINK_PREFIX + "service)",
            OpenApiUtil.getOpenApiLink("service", null, GATEWAY, "https"));
    }

}
