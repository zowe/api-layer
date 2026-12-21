/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.zowe.apiml.config.ApplicationInfo;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.zowe.apiml.product.config.ServerAddressPropertiesUpdater;
import org.zowe.apiml.product.discovery.StaticServicesRegistration;
import org.zowe.apiml.product.logging.annotations.EnableApimlLogger;
import org.zowe.apiml.product.monitoring.LatencyUtilsConfigInitializer;
import org.zowe.apiml.security.common.config.WebClientConfig;
import org.zowe.apiml.security.common.error.AuthExceptionHandler;

import static org.mockito.Mockito.mock;

@SpringBootApplication
@EnableDiscoveryClient
@ComponentScan(value = {
    "org.zowe.apiml.apicatalog",
    "org.zowe.apiml.product.compatibility",
    "org.zowe.apiml.product.eureka.web",
    "org.zowe.apiml.product.web",
    "org.zowe.apiml.product.gateway",
    "org.zowe.apiml.product.service",
    "org.zowe.apiml.filter"
})
@Import({ServerAddressPropertiesUpdater.class, AuthExceptionHandler.class, WebClientConfig.class})
@EnableScheduling
@EnableRetry
@EnableAsync
@EnableApimlLogger
public class ApiCatalogApplication {

    @Bean
    @Primary
    public MessageService messageServiceCatalog() {
        MessageService messageService = YamlMessageServiceInstance.getInstance();
        messageService.loadMessages("/security-client-log-messages.yml");
        messageService.loadMessages("/utility-log-messages.yml");
        messageService.loadMessages("/common-log-messages.yml");
        messageService.loadMessages("/security-common-log-messages.yml");
        messageService.loadMessages("/apicatalog-log-messages.yml");
        return messageService;
    }

    @Bean
    public ApplicationInfo applicationInfo() {
        return ApplicationInfo.builder().authServiceId("gateway").build();
    }

    @Bean
    public StaticServicesRegistration staticServicesRegistration() {
        return mock(StaticServicesRegistration.class);
    }

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(ApiCatalogApplication.class);
        app.addInitializers(new LatencyUtilsConfigInitializer());
        app.setLogStartupInfo(false);
        app.run(args);
    }
}
