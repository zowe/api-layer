/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.zowe.apiml.ApimlApplication;
import org.zowe.apiml.product.config.ServerAddressPropertiesUpdater;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ComponentScan(
    basePackages = "org.zowe.apiml",
    excludeFilters = {
        @ComponentScan.Filter(
            type = FilterType.REGEX,
            pattern = ".*Application"
        ),
        // Mirror the exclusions of ApimlApplication: the legacy ZAAS servlet controllers are not part of the modulith.
        @ComponentScan.Filter(
            type = FilterType.REGEX,
            pattern = {
                "org\\.zowe\\.apiml\\.zaas\\.controllers\\..*",
                "org\\.zowe\\.apiml\\.zaas\\.zaas\\.SchemeController",
                "org\\.zowe\\.apiml\\.zaas\\.error\\.controllers\\.ZaasErrorController"
            }
        )
    }
)
@SpringBootTest(classes = {
        ApimlApplication.class,
        TestConfig.class,
        OpenTelemetryTestConfig.class,
        ServerAddressPropertiesUpdater.class
    },
    webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
    properties = {
        "server.port=40985" // Use specific port due to need to use of apiml.service.port to determine if it's gateway or DS
    }
)
@Execution(ExecutionMode.SAME_THREAD)
@ActiveProfiles({"ApimlAcceptanceTest", "test" })
@AutoConfigureWebTestClient
@DirtiesContext
public @interface AcceptanceTest {

}
