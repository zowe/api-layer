/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.enable.register;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.zowe.apiml.eurekaservice.client.ApiMediationClient;
import org.zowe.apiml.eurekaservice.client.config.ApiMediationServiceConfig;
import org.zowe.apiml.exception.ServiceDefinitionException;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageService;


@Slf4j
@Component
@RequiredArgsConstructor
public class RegisterToApiLayer {

    /**
     * {@link ApiMediationClient} is a wrapper and initializer for a {@link org.zowe.apiml.registry.client.RegistryClient} instance.
     * It also provides methods for registering and unregistering API ML services with the Discovery Service.
     * RegisterToApiLayer class provides the apiMediationClient as a spring bean to be used in code where the registry client
     * is needed.
     */
    private final ApiMediationClient apiMediationClient;

    private final ApiMediationServiceConfig newConfig;
    private ApiMediationServiceConfig config;

    @Value("${apiml.enabled:true}")
    private boolean apimlEnabled;

    @Value("${apiml.discovery.userid:#{null}}")
    private String discoveryUserid;

    @Value("${apiml.discovery.password:#{null}}")
    private char[] discoveryPassword;

    private static final MessageService messages = new YamlMessageService();
    private static final ApimlLogger logger;

    static {
        messages.loadMessages("/onboarding-enabler-spring-messages.yml");
        logger = new ApimlLogger(RegisterToApiLayer.class, messages);
    }

    @EventListener(ContextRefreshedEvent.class)
    public void onContextRefreshedEventEvent() {
        if (apimlEnabled) {
            boolean wasRegistered = apiMediationClient.isRegistered();
            if (wasRegistered) {
                if (config != null) {
                    logger.log("org.zowe.apiml.enabler.registration.renew"
                        , config.getBaseUrl(), config.getServiceIpAddress(), config.getDiscoveryServiceUrls()
                        , newConfig.getBaseUrl(), newConfig.getServiceIpAddress(), newConfig.getDiscoveryServiceUrls()
                    );
                }
            } else {
                logger.log("org.zowe.apiml.enabler.registration.initial"
                    , newConfig.getBaseUrl(), newConfig.getServiceIpAddress(), newConfig.getDiscoveryServiceUrls()
                );
            }

            // Unconditionally, not gated on isRegistered(): a failed registration still leaves the client
            // allocated, and register() then refuses to run until unregister() has cleaned it up. A stale
            // registration from before the refresh would also keep the old base URL around. unregister() is
            // a no-op when nothing is registered.
            unregister();

            register(newConfig);
        }
    }

    @EventListener(ContextClosedEvent.class)
    public void onContextClosedEvent() {
        if (apimlEnabled) {
            unregister();
        }
    }

    private void unregister() {
        apiMediationClient.unregister();
    }

    private void register(ApiMediationServiceConfig newConfig) {
        if (newConfig.getDiscoveryUserid() == null) {
            newConfig.setDiscoveryUserid(discoveryUserid);
        }
        if (newConfig.getDiscoveryPassword() == null) {
            newConfig.setDiscoveryPassword(discoveryPassword);
        }

        this.config = newConfig;

        try {
            apiMediationClient.register(config);

            logger.log("org.zowe.apiml.enabler.registration.successful",
                config.getBaseUrl(), config.getServiceIpAddress(), config.getDiscoveryServiceUrls());
            log.debug("Registering to API Mediation Layer with settings: {}", config.toString());
        } catch (ServiceDefinitionException e) {
            logger.log("org.zowe.apiml.enabler.registration.fail"
                , config.getBaseUrl(), config.getServiceIpAddress(), config.getDiscoveryServiceUrls(), e.toString());
            log.debug(String.format("Service %s registration to API ML failed: ", config.getBaseUrl()), e);
        }
    }
}
