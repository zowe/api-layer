/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.zowe.apiml.extension.ExtensionConfigReader;
import org.zowe.apiml.extension.ExtensionsLoader;
import org.zowe.apiml.product.monitoring.LatencyUtilsConfigInitializer;
import org.zowe.apiml.security.common.config.SafSecurityConfigurationProperties;

import static org.zowe.apiml.extension.ZoweRuntimeEnvironment.defaultEnv;

@EnableWebSecurity
@EnableRetry
@SpringBootApplication
@EnableDiscoveryClient
@ComponentScan(
    value = {
        "org.zowe.apiml.zaas",
        "org.zowe.apiml.product",
        "org.zowe.apiml.security.common"
    }
)
@EnableConfigurationProperties(SafSecurityConfigurationProperties.class)
@EnableWebMvc
public class ZaasApplication {

    @Bean
    @Primary
    public MessageService messageService() {
        MessageService messageService = YamlMessageServiceInstance.getInstance();
        messageService.loadMessages("/utility-log-messages.yml");
        messageService.loadMessages("/common-log-messages.yml");
        messageService.loadMessages("/security-common-log-messages.yml");
        messageService.loadMessages("/zaas-log-messages.yml");
        return messageService;
    }

    @Bean
    public org.zowe.apiml.cache.Storage storage() {
        return org.mockito.Mockito.mock(org.zowe.apiml.cache.Storage.class);
    }

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(ZaasApplication.class);
        app.addInitializers(new LatencyUtilsConfigInitializer());
        app.addListeners(new ExtensionsLoader(new ExtensionConfigReader(defaultEnv())));
        app.setLogStartupInfo(false);
        app.run(args);
    }

}
