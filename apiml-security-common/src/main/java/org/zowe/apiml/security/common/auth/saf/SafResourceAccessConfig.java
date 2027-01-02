/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security.common.auth.saf;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;
import org.zowe.apiml.security.common.config.AuthConfigurationProperties;

import java.util.Arrays;

@Configuration
@Slf4j
public class SafResourceAccessConfig {

    private static final String ENDPOINT = "endpoint";
    private static final String NATIVE = "native";

    private static final String[] PROVIDERS = new String[] { NATIVE, ENDPOINT };

    @Value("${apiml.security.authorization.provider:}")
    private String provider;

    @Value("${apiml.security.authorization.endpoint.enabled:false}")
    private boolean endpointEnabled;

    protected SafResourceAccessVerifying createEndpoint(RestTemplate restTemplate, AuthConfigurationProperties authConfigurationProperties) {
        return new SafResourceAccessEndpoint(restTemplate, authConfigurationProperties);
    }

    protected SafResourceAccessVerifying createNative() throws ClassNotFoundException, NoSuchMethodException, IllegalAccessException, NoSuchFieldException {
        return new SafResourceAccessSaf();
    }

    private SafResourceAccessVerifying create(RestTemplate restTemplate,AuthConfigurationProperties authConfigurationProperties, String type, boolean force) {
        switch (StringUtils.lowerCase(type)) {
            case ENDPOINT:
                if (endpointEnabled || force) {
                    return createEndpoint(restTemplate, authConfigurationProperties);
                }
                return null;
            case NATIVE:
                try {
                    return createNative();
                } catch (Exception e) {
                    if (force) {
                        throw new IllegalStateException("The provider to check SAF resource 'native' is not available. "
                            + "It requires z/OS; use the provider 'endpoint' on another platform.", e);
                    }
                    log.debug("API PlatformAccessControl is not available", e);
                }
                return null;
            default:
                throw new IllegalArgumentException(
                    String.format("Unknown provider to check SAF resource '%s', use one from %s",
                       type, Arrays.toString(PROVIDERS)
                    ));
        }
    }

    @Bean
    public SafResourceAccessVerifying safResourceAccessVerifying(RestTemplate restTemplate, AuthConfigurationProperties authConfigurationProperties) {
        if (!StringUtils.isEmpty(provider)) {
            return create(restTemplate, authConfigurationProperties, provider, true);
        }

        for (String type : PROVIDERS) {
            SafResourceAccessVerifying srv = create(restTemplate, authConfigurationProperties, type, false);
            if (srv != null) return srv;
        }

        log.warn("No provider to check SAF resources is available, every request that requires a SAF resource is denied. "
            + "Set apiml.security.authorization.provider to one of {}.", Arrays.toString(PROVIDERS));
        return (authentication, resourceClass, resourceName, accessLevel) -> false;
    }

}
