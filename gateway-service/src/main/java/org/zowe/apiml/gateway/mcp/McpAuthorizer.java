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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;

import java.util.List;
import java.util.Optional;

/**
 * Authorizes an MCP target (tool, resource or prompt) of a service for a z/OS user with the
 * Gateway's SAF resource access provider at {@value #ACCESS_LEVEL} level.
 * <p>
 * The SAF profile is {@code <resourceNamePrefix>MCP.<SERVICEID>.<TARGET>} (see
 * {@link McpSafProfile}). Every failure is a denial: missing user id or target, a profile name
 * that cannot be built (too long) and any exception of the SAF provider (including an
 * unsupported resource class).
 */
@Component
@Slf4j
public class McpAuthorizer {

    /**
     * SAF access level requested for MCP targets.
     */
    public static final String ACCESS_LEVEL = "READ";

    private final SafResourceAccessVerifying safResourceAccessVerifying;
    private final String resourceClass;
    private final String resourceNamePrefix;

    public McpAuthorizer(
        SafResourceAccessVerifying safResourceAccessVerifying,
        @Value("${apiml.security.authorization.resourceClass:ZOWE}") String resourceClass,
        @Value("${apiml.security.authorization.resourceNamePrefix:APIML.}") String resourceNamePrefix
    ) {
        this.safResourceAccessVerifying = safResourceAccessVerifying;
        this.resourceClass = resourceClass;
        this.resourceNamePrefix = resourceNamePrefix;
    }

    /**
     * Checks whether the user may access the target of the service.
     *
     * @param serviceId ID of the MCP-enabled service
     * @param kind      kind of the target (tool, resource or prompt)
     * @param name      tool name, resource URI or prompt name
     * @param userId    mapped z/OS user id of the request
     * @return {@code true} only when the SAF provider allows the access; {@code false} on
     *     every other outcome (fail closed)
     */
    public boolean isAllowed(String serviceId, McpSafProfile.Kind kind, String name, String userId) {
        if (StringUtils.isBlank(userId) || StringUtils.isBlank(serviceId)
            || (kind == null) || StringUtils.isBlank(name)) {
            log.debug("MCP {} '{}' of service '{}' cannot be authorized without a user and a target",
                (kind == null) ? null : kind.label(), name, serviceId);
            return false;
        }

        Optional<String> profileName = McpSafProfile.name(resourceNamePrefix, serviceId, kind, name);
        if (profileName.isEmpty()) {
            log.debug("SAF profile name of MCP {} '{}' of service '{}' is not valid", kind.label(), name, serviceId);
            return false;
        }

        try {
            Authentication authentication =
                UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of());
            return safResourceAccessVerifying.hasSafResourceAccess(
                authentication, resourceClass, profileName.get(), ACCESS_LEVEL);
        } catch (RuntimeException e) {
            log.debug("SAF authorization of MCP {} '{}' of service '{}' failed: {}",
                kind.label(), name, serviceId, e.getClass().getName());
            return false;
        }
    }

}
