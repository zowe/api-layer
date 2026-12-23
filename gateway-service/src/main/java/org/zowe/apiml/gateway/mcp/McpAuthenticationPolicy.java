/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.stereotype.Component;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.core.MessageService;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Resolves whether the gateway or the MCP service authenticates a request.
 * Only services explicitly configured for native OIDC may receive the original Bearer access token.
 */
@Component
@EnableConfigurationProperties(McpFeatureProperties.class)
@Slf4j
public class McpAuthenticationPolicy {

    public enum Mode {
        DISABLED, GATEWAY, OIDC, REJECT
    }

    public Mode mode(ServiceInstance instance) {
        if (!McpServiceMetadata.isMcpEnabled(instance)) {
            return Mode.DISABLED;
        }
        // A disabled deployment must never fall through to ordinary bypass for an MCP route.
        if (!features.enabled()) {
            return Mode.REJECT;
        }
        AuthenticationScheme scheme = AuthenticationScheme.fromString(
            instance.getMetadata().get(EurekaMetadataDefinition.AUTHENTICATION_SCHEME));
        String authentication = instance.getMetadata().get(McpServiceMetadata.MCP_AUTHENTICATION);
        if (authentication == null) {
            return forwardsClientCredentials(scheme) ? Mode.REJECT : Mode.GATEWAY;
        }
        return "oidc".equalsIgnoreCase(authentication) && scheme == AuthenticationScheme.BYPASS
            ? Mode.OIDC : Mode.REJECT;
    }

    /**
     * Message key for a marked service rejected by the deployment flag or authentication policy.
     */
    public static final String UNSUPPORTED_AUTHENTICATION_SCHEME_KEY = "org.zowe.apiml.gateway.mcp.unsupportedAuthenticationScheme";

    /**
     * Name of the scheme reported for a service without an authentication scheme.
     */
    public static final String NO_SCHEME = "none";

    /**
     * Message key of the warning logged when an MCP-enabled service is registered without
     * a configured audience of the OIDC access tokens.
     */
    public static final String AUDIENCE_NOT_CONFIGURED_KEY = "org.zowe.apiml.gateway.mcp.audienceNotConfigured";

    private final MessageService messageService;
    private final McpFeatureProperties features;
    private final boolean audienceConfigured;
    private final Set<String> warnedServices = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean audienceWarned = new AtomicBoolean();

    public McpAuthenticationPolicy(
        MessageService messageService,
        @Value("${apiml.security.oidc.aud:}") String audience,
        McpFeatureProperties features
    ) {
        this.messageService = messageService;
        this.features = features;
        this.audienceConfigured = StringUtils.isNotBlank(audience);
    }

    /**
     * @param scheme authentication scheme of an MCP-enabled service, may be {@code null} when the
     *               service does not declare any
     * @return {@code true} when the scheme leaves the credentials of the caller in the request
     *     ({@code bypass} or no scheme at all), so the client token would be forwarded to the service
     */
    public static boolean forwardsClientCredentials(AuthenticationScheme scheme) {
        return (scheme == null) || (scheme == AuthenticationScheme.BYPASS);
    }

    /**
     * @param scheme authentication scheme of an MCP-enabled service, may be {@code null}
     * @return name of the scheme for the log message
     */
    public static String schemeName(AuthenticationScheme scheme) {
        return (scheme == null) ? NO_SCHEME : scheme.getScheme();
    }

    /**
     * Logs the configuration warnings of an MCP-enabled service whose routes are being built.
     * The scheme warning is logged once per service, the audience warning once for the Gateway
     * as a whole.
     *
     * @param serviceId ID of the MCP-enabled service
     * @param scheme    authentication scheme of the service, {@code null} when it is not declared
     */
    public void warnOnRouteBuild(String serviceId, AuthenticationScheme scheme) {
        if (forwardsClientCredentials(scheme)) {
            warnRejected(serviceId, scheme);
            return;
        }
        if (!audienceConfigured && audienceWarned.compareAndSet(false, true)) {
            log.warn(messageService.createMessage(AUDIENCE_NOT_CONFIGURED_KEY, serviceId).mapToLogMessage());
        }
    }

    public void warnRejected(String serviceId, AuthenticationScheme scheme) {
        if (warnedServices.add(serviceId)) {
            log.warn(messageService.createMessage(UNSUPPORTED_AUTHENTICATION_SCHEME_KEY, serviceId, schemeName(scheme)).mapToLogMessage());
        }
    }

}
