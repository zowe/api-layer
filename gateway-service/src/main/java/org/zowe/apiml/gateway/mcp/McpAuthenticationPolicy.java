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
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.stereotype.Component;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.mcp.McpFeatureProperties;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.core.MessageService;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
     * Message key of the warning logged when an MCP-enabled service announces a path of its MCP
     * endpoint that does not belong to the service ({@code apiml.mcp.path}).
     */
    public static final String INVALID_PATH_KEY = "org.zowe.apiml.gateway.mcp.invalidPath";

    private final MessageService messageService;
    private final McpFeatureProperties features;
    private final Set<String> warnedServices = ConcurrentHashMap.newKeySet();
    private final Set<String> warnedInvalidPaths = ConcurrentHashMap.newKeySet();

    public McpAuthenticationPolicy(
        MessageService messageService,
        McpFeatureProperties features
    ) {
        this.messageService = messageService;
        this.features = features;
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

    public void warnRejected(String serviceId, AuthenticationScheme scheme) {
        if (warnedServices.add(serviceId)) {
            log.warn(messageService.createMessage(UNSUPPORTED_AUTHENTICATION_SCHEME_KEY, serviceId, schemeName(scheme)).mapToLogMessage());
        }
    }

    /**
     * Logs a warning once per MCP-enabled service whose {@code apiml.mcp.path} metadata is
     * present but does not start with {@code /<serviceId>/}; the path is then ignored.
     *
     * @param serviceId ID of the MCP-enabled service
     * @param metadata  metadata of the service instance, may be {@code null}
     */
    public void warnOnInvalidMcpPath(String serviceId, Map<String, String> metadata) {
        if ((metadata == null) || StringUtils.isBlank(serviceId)) {
            return;
        }
        String path = metadata.get(McpServiceMetadata.MCP_PATH);
        if (StringUtils.isBlank(path)) {
            return;
        }
        if ((McpServiceMetadata.getMcpPath(serviceId, metadata) == null) && warnedInvalidPaths.add(serviceId)) {
            log.warn(messageService.createMessage(INVALID_PATH_KEY, path, serviceId, serviceId).mapToLogMessage());
        }
    }

}
