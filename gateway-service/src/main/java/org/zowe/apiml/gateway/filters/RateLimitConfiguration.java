/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.filters;

import io.github.bucket4j.Bandwidth;

import java.time.Duration;

/**
 * Effective rate limit configuration of a single service.
 * <p>
 * The instance is immutable on purpose: the configuration of one service must never be able to
 * modify the configuration of another service or the gateway defaults.
 *
 * @param capacity        number of requests available to one caller before the refill
 * @param tokens          number of requests returned to a caller by one refill
 * @param refillDuration  length of the refill interval in minutes
 */
public record RateLimitConfiguration(int capacity, int tokens, int refillDuration) {

    public Bandwidth bandwidth() {
        return Bandwidth.builder()
            .capacity(capacity)
            .refillIntervally(tokens, Duration.ofMinutes(refillDuration))
            .build();
    }

    @Override
    public String toString() {
        return "capacity=" + capacity + ", tokens=" + tokens + ", refillDuration=" + refillDuration + " minute(s)";
    }

}
