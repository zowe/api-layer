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
import org.springframework.stereotype.Component;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.mcp.McpServiceMetadata;
import org.zowe.apiml.message.core.MessageService;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Security policy of MCP-enabled services: an MCP-enabled service must never receive the
 * credentials of the caller, therefore its authentication scheme has to replace them with
 * service credentials.
 * <p>
 * A violation is a configuration error of a registered service, so it is reported as a warning
 * once per service when the routes of the service are built.
 */
@Component
@Slf4j
public class McpAuthenticationPolicy {

    /**
     * Message key of the warning logged for an MCP-enabled service whose authentication scheme
     * would forward the client credentials to the service.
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

    /**
     * Message key of the warning logged when an MCP-enabled service announces a path of its MCP
     * endpoint that does not belong to the service ({@code apiml.mcp.path}).
     */
    public static final String INVALID_PATH_KEY = "org.zowe.apiml.gateway.mcp.invalidPath";

    private final MessageService messageService;
    private final boolean audienceConfigured;
    private final Set<String> warnedServices = ConcurrentHashMap.newKeySet();
    private final Set<String> warnedInvalidPaths = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean audienceWarned = new AtomicBoolean();

    public McpAuthenticationPolicy(
        MessageService messageService,
        @Value("${apiml.security.oidc.aud:}") String audience
    ) {
        this.messageService = messageService;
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
        if (forwardsClientCredentials(scheme) && warnedServices.add(serviceId)) {
            log.warn(messageService.createMessage(UNSUPPORTED_AUTHENTICATION_SCHEME_KEY, serviceId, schemeName(scheme)).mapToLogMessage());
        }
        if (!audienceConfigured && audienceWarned.compareAndSet(false, true)) {
            log.warn(messageService.createMessage(AUDIENCE_NOT_CONFIGURED_KEY, serviceId).mapToLogMessage());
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
