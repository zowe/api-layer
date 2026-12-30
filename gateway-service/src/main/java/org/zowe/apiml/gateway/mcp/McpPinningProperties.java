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

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Configuration of the pinning of MCP tool definitions (decision G2 of #5108): the mode
 * ({@code apiml.mcp.pinning.mode}, one of {@value #MODE_OFF}, {@value #MODE_WARN} and
 * {@value #MODE_ENFORCE}), the optional file of pins ({@code apiml.mcp.pinning.file}) and whether a
 * tool without a file pin is pinned on first sight ({@code apiml.mcp.pinning.trustOnFirstUse}).
 * <p>
 * An unknown or blank mode is {@value #MODE_OFF}: pinning is opt-in.
 */
@Component
public class McpPinningProperties {

    /**
     * Mode of {@code apiml.mcp.pinning.mode} with pinning off: the default.
     */
    public static final String MODE_OFF = "off";

    /**
     * Mode of {@code apiml.mcp.pinning.mode} reporting changed or unpinned tools without acting
     * on them.
     */
    public static final String MODE_WARN = "warn";

    /**
     * Mode of {@code apiml.mcp.pinning.mode} hiding and denying changed or unpinned tools.
     */
    public static final String MODE_ENFORCE = "enforce";

    /**
     * Default of {@code apiml.mcp.pinning.mode}: pinning is off.
     */
    public static final String DEFAULT_MODE = MODE_OFF;

    /**
     * Default of {@code apiml.mcp.pinning.trustOnFirstUse}: a tool without a file pin is pinned
     * when the Gateway sees it listed for the first time.
     */
    public static final boolean DEFAULT_TRUST_ON_FIRST_USE = true;

    private final String mode;
    private final String file;
    private final boolean trustOnFirstUse;

    public McpPinningProperties(
        @Value("${apiml.mcp.pinning.mode:off}") String mode,
        @Value("${apiml.mcp.pinning.file:}") String file,
        @Value("${apiml.mcp.pinning.trustOnFirstUse:true}") boolean trustOnFirstUse
    ) {
        this.mode = normalizeMode(mode);
        this.file = StringUtils.trimToNull(file);
        this.trustOnFirstUse = trustOnFirstUse;
    }

    /**
     * @return configuration carrying every documented default
     */
    public static McpPinningProperties defaults() {
        return new McpPinningProperties(DEFAULT_MODE, null, DEFAULT_TRUST_ON_FIRST_USE);
    }

    private static String normalizeMode(String mode) {
        String normalized = StringUtils.trimToEmpty(mode).toLowerCase(Locale.ROOT);
        if (MODE_WARN.equals(normalized) || MODE_ENFORCE.equals(normalized)) {
            return normalized;
        }
        return MODE_OFF;
    }

    /**
     * @return mode of the pinning: {@value #MODE_OFF}, {@value #MODE_WARN} or {@value #MODE_ENFORCE}
     */
    public String getMode() {
        return mode;
    }

    /**
     * @return {@code true} when the Gateway reports changed or unpinned tools in the log
     */
    public boolean isWarn() {
        return MODE_WARN.equals(mode);
    }

    /**
     * @return {@code true} when the Gateway hides changed or unpinned tools and denies their calls
     */
    public boolean isEnforce() {
        return MODE_ENFORCE.equals(mode);
    }

    /**
     * @return {@code true} when pinning is not off
     */
    public boolean isActive() {
        return !MODE_OFF.equals(mode);
    }

    /**
     * @return path of the pin file, {@code null} when no file is configured
     */
    public String getFile() {
        return file;
    }

    /**
     * @return {@code true} when a tool without a file pin is pinned when it is listed for the
     *     first time on this Gateway instance
     */
    public boolean isTrustOnFirstUse() {
        return trustOnFirstUse;
    }

}
