/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway;

import org.springframework.context.annotation.Bean;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.oauth2.client.autoconfigure.reactive.ReactiveOAuth2ClientAutoConfiguration;

@SpringBootApplication(
    scanBasePackages = {
        "org.zowe.apiml.filter",
        "org.zowe.apiml.gateway",
        "org.zowe.apiml.product.web",
        "org.zowe.apiml.product.config",
        "org.zowe.apiml.product.eureka.web",
        "org.zowe.apiml.product.gateway",
        "org.zowe.apiml.product.version",
        "org.zowe.apiml.product.logging",
        "org.zowe.apiml.product.security",
        "org.zowe.apiml.product.service",
        "org.zowe.apiml.security"
    },
    exclude = {ReactiveOAuth2ClientAutoConfiguration.class}
)
public class GatewayServiceApplication {

    @Bean
    public MessageService messageService() {
        MessageService messageService = YamlMessageServiceInstance.getInstance();
        messageService.loadMessages("/utility-log-messages.yml");
        messageService.loadMessages("/common-log-messages.yml");
        messageService.loadMessages("/gateway-log-messages.yml");
        messageService.loadMessages("/security-common-log-messages.yml");
        return messageService;
    }

    @Bean
    public org.zowe.apiml.cache.Storage storage() {
        return org.mockito.Mockito.mock(org.zowe.apiml.cache.Storage.class);
    }

    @Bean
    public org.zowe.apiml.gateway.filters.ZaasSchemeTransform zaasSchemeTransform() {
        return org.mockito.Mockito.mock(org.zowe.apiml.gateway.filters.ZaasSchemeTransform.class);
    }

    public static void main(String[] args) {
        SpringApplication.run(GatewayServiceApplication.class, args);
    }

}
