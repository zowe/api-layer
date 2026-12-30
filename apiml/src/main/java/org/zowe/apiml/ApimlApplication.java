/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.cache.autoconfigure.metrics.CacheMetricsAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.reactive.ReactiveOAuth2ClientAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.zowe.apiml.enable.EnableApiDiscovery;
import org.zowe.apiml.enable.config.EnableApiDiscoveryConfig;
import org.zowe.apiml.enable.register.RegisterToApiLayer;

@SpringBootApplication(exclude = {
    ReactiveOAuth2ClientAutoConfiguration.class,
    CacheMetricsAutoConfiguration.class
})
@ComponentScan(
    excludeFilters = {
        @ComponentScan.Filter(
            type = FilterType.REGEX,
            pattern = ".*Application"
        ),
        @ComponentScan.Filter(
            type = FilterType.ASSIGNABLE_TYPE,
            classes = {
                EnableApiDiscoveryConfig.class,
                RegisterToApiLayer.class
            }
        ),
        @ComponentScan.Filter(
            type = FilterType.ANNOTATION,
            classes = EnableApiDiscovery.class
        ),
        // The ZAAS servlet controllers predate the modulith. The reactive controllers under org.zowe.apiml.controller
        // replace them; the servlet ones would otherwise be registered as WebFlux handlers under /zaas/** without a
        // security policy of their own.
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
public class ApimlApplication {

    public static void main(String[] args) {
        try {
            SpringApplication.run(ApimlApplication.class, args);
        } catch (Throwable t) {
            t.printStackTrace(); // NOSONAR
            System.exit(2);
        }
    }

}
