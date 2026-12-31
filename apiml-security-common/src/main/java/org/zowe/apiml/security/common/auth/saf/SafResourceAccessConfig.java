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

import java.io.IOException;
import java.util.Arrays;

@Configuration
@Slf4j
public class SafResourceAccessConfig {

    private static final String ENDPOINT = "endpoint";
    private static final String NATIVE = "native";
    private static final String DUMMY = "dummy";

    /**
     * Providers selected automatically when {@code apiml.security.authorization.provider} is empty. The dummy
     * provider only imitates SAF from a file and must not become active by accident, so it is selected only
     * when it is configured explicitly.
     */
    private static final String[] AUTO_DETECTED_PROVIDERS = new String[] { NATIVE, ENDPOINT };

    private static final String[] SUPPORTED_PROVIDERS = new String[] { NATIVE, ENDPOINT, DUMMY };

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

    protected SafResourceAccessVerifying createDummy() throws IOException {
        return new SafResourceAccessDummy();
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
                    log.debug("API PlatformAccessControl is not available", e);
                }
                return null;
            case DUMMY:
                try {
                    return createDummy();
                } catch (Exception e) {
                    log.debug("saf.yml nor mock-saf.yml is not available", e);
                }
                return null;
            default:
                throw new IllegalArgumentException(
                    String.format("Unknown provider to check SAF resource '%s', use one from %s",
                       type, Arrays.toString(SUPPORTED_PROVIDERS)
                    ));
        }
    }

    @Bean
    public SafResourceAccessVerifying safResourceAccessVerifying(RestTemplate restTemplate, AuthConfigurationProperties authConfigurationProperties) {
        if (!StringUtils.isEmpty(provider)) {
            return create(restTemplate, authConfigurationProperties, provider, true);
        }

        for (String type : AUTO_DETECTED_PROVIDERS) {
            SafResourceAccessVerifying srv = create(restTemplate, authConfigurationProperties, type, false);
            if (srv != null) return srv;
        }

        log.warn("No SAF resource access provider is available: native SAF and the endpoint provider could not be"
            + " created. Set apiml.security.authorization.provider to one of {} (use 'dummy' off z/OS).",
            Arrays.toString(SUPPORTED_PROVIDERS));
        return null;
    }

}
