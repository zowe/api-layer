/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.caching;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Import;
import org.springframework.retry.annotation.EnableRetry;
import org.zowe.apiml.enable.EnableApiDiscovery;
import org.zowe.apiml.product.logging.annotations.EnableApimlLogger;
import org.zowe.apiml.security.common.config.HstsResponseFilter;

@SpringBootApplication
@EnableApiDiscovery
@EnableRetry
@EnableApimlLogger
@Import(HstsResponseFilter.class)
public class CachingServiceApplication {

    @Bean
    @Primary
    public MessageService messageService() {
        MessageService messageService = YamlMessageServiceInstance.getInstance();
        messageService.loadMessages("/utility-log-messages.yml");
        messageService.loadMessages("/caching-log-messages.yml");
        messageService.loadMessages("/security-common-log-messages.yml");
        return messageService;
    }

    @Bean
    public org.zowe.apiml.product.service.ServiceStartupEventHandler serviceStartupEventHandler() {
        return new org.zowe.apiml.product.service.ServiceStartupEventHandler();
    }

    @Bean
    @ConditionalOnProperty(name = "infinispan.embedded.enabled", havingValue = "false", matchIfMissing = true)
    public org.infinispan.spring.starter.embedded.InfinispanEmbeddedConfigurationProperties infinispanEmbeddedConfigurationProperties() {
        return new org.infinispan.spring.starter.embedded.InfinispanEmbeddedConfigurationProperties();
    }

    @Bean
    public org.zowe.apiml.config.ApplicationInfo applicationInfo() {
        return org.zowe.apiml.config.ApplicationInfo.builder().build();
    }

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(CachingServiceApplication.class);
        app.setLogStartupInfo(false);

        app.run(args);
    }

}
