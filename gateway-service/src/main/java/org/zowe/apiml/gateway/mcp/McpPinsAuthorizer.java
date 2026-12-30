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
import org.springframework.security.access.expression.method.MethodSecurityExpressionOperations;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;

/**
 * Authorizes the callers of the MCP tool definition pins admin endpoint (decision H2 of #5108)
 * with the Gateway's SAF resource access provider: reading the pins needs READ access and
 * changing a pin needs UPDATE access to the profile {@code <resourceNamePrefix>MCP.PINS} (default
 * {@code APIML.MCP.PINS}) in the class {@code apiml.security.authorization.resourceClass} (default
 * {@code ZOWE}).
 * <p>
 * Every failure is a denial: an unauthenticated caller, an unknown access level and any exception
 * of the SAF provider (fail closed).
 */
@Component("mcpPinsAuthorizer")
@Slf4j
public class McpPinsAuthorizer {

    /**
     * Suffix of the SAF profile name of the pins endpoint, appended to the configured resource
     * name prefix.
     */
    public static final String PROFILE_SUFFIX = "MCP.PINS";

    /**
     * SAF access level needed to read the pins.
     */
    public static final String ACCESS_READ = "READ";

    /**
     * SAF access level needed to approve and remove a pin.
     */
    public static final String ACCESS_UPDATE = "UPDATE";

    private final SafResourceAccessVerifying safResourceAccessVerifying;
    private final String resourceClass;
    private final String resourceNamePrefix;

    public McpPinsAuthorizer(
        SafResourceAccessVerifying safResourceAccessVerifying,
        @Value("${apiml.security.authorization.resourceClass:ZOWE}") String resourceClass,
        @Value("${apiml.security.authorization.resourceNamePrefix:APIML.}") String resourceNamePrefix
    ) {
        this.safResourceAccessVerifying = safResourceAccessVerifying;
        this.resourceClass = resourceClass;
        this.resourceNamePrefix = resourceNamePrefix;
    }

    /**
     * Checks the SAF access of the caller of a method secured by {@code @PreAuthorize}.
     *
     * @param accessLevel  {@value #ACCESS_READ} or {@value #ACCESS_UPDATE}
     * @param operations   method security operations carrying the authentication of the caller
     * @return {@code true} only when the SAF provider allows the access
     */
    public boolean hasAccess(String accessLevel, MethodSecurityExpressionOperations operations) {
        return hasAccess((operations == null) ? null : operations.getAuthentication(), accessLevel);
    }

    /**
     * Checks the SAF access of a caller.
     *
     * @param authentication authentication of the caller
     * @param accessLevel    {@value #ACCESS_READ} or {@value #ACCESS_UPDATE}
     * @return {@code true} only when the SAF provider allows the access; {@code false} on every
     *     other outcome (fail closed)
     */
    public boolean hasAccess(Authentication authentication, String accessLevel) {
        if ((authentication == null) || !authentication.isAuthenticated()
            || StringUtils.isBlank(accessLevel)) {
            return false;
        }
        try {
            return safResourceAccessVerifying.hasSafResourceAccess(
                authentication, resourceClass, resourceNamePrefix + PROFILE_SUFFIX, accessLevel);
        } catch (RuntimeException e) {
            log.debug("SAF authorization of the MCP pins endpoint failed closed: {}", e.getClass().getName());
            return false;
        }
    }

}
