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

import java.time.Duration;
import java.time.Instant;

/**
 * In-memory session of the aggregated MCP endpoint. A session is identified by its random
 * {@code Mcp-Session-Id} and bound to the principal that created it; another principal using the
 * same id is answered as if the session did not exist.
 */
public class McpAggregationSession {

    private final String id;
    private final String principal;
    private volatile Instant lastAccess;

    McpAggregationSession(String id, String principal, Instant createdAt) {
        this.id = id;
        this.principal = principal;
        this.lastAccess = createdAt;
    }

    /**
     * @return the {@code Mcp-Session-Id} of the session
     */
    public String id() {
        return id;
    }

    /**
     * @return name of the principal that created the session
     */
    public String principal() {
        return principal;
    }

    /**
     * @return instant of the last request that used the session
     */
    public Instant lastAccess() {
        return lastAccess;
    }

    /**
     * @param now current instant
     * @return {@code true} when the session has been idle for at least the given timeout
     */
    public boolean isExpired(Instant now, Duration timeout) {
        return !lastAccess.plus(timeout).isAfter(now);
    }

    void touch(Instant now) {
        this.lastAccess = now;
    }

}
