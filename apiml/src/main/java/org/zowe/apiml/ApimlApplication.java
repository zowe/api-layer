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
import org.springframework.cloud.netflix.eureka.server.EurekaController;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.zowe.apiml.enable.EnableApiDiscovery;
import org.zowe.apiml.enable.config.EnableApiDiscoveryConfig;
import org.zowe.apiml.enable.register.RegisterToApiLayer;
import org.zowe.apiml.extension.ExtensionConfigReader;
import org.zowe.apiml.extension.ExtensionsLoader;

import static org.zowe.apiml.extension.ZoweRuntimeEnvironment.defaultEnv;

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
                EurekaController.class,
                RegisterToApiLayer.class
            }
        ),
        @ComponentScan.Filter(
            type = FilterType.ANNOTATION,
            classes = EnableApiDiscovery.class
        )
    }
)
public class ApimlApplication {

    public static void main(String[] args) {
        try {
            createSpringApplication(new ExtensionConfigReader(defaultEnv())).run(args);
        } catch (Throwable t) {
            t.printStackTrace(); // NOSONAR
            System.exit(2);
        }
    }

    static SpringApplication createSpringApplication(ExtensionConfigReader reader) {
        SpringApplication app = new SpringApplication(ApimlApplication.class);
        // Let the application's component scan apply its exclusions within this package.
        String applicationPackage = ApimlApplication.class.getPackageName() + ".";
        app.addListeners(new ExtensionsLoader(reader, (metadata, factory) ->
            metadata.getClassMetadata().getClassName().startsWith(applicationPackage)));
        return app;
    }

}
