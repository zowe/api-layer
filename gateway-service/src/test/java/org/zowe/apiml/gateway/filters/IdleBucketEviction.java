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

import org.springframework.beans.factory.annotation.Value;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Access to the contract that idle-bucket eviction (#5113) adds to {@link InMemoryRateLimiter}.
 * <p>
 * The suite compiles and runs against the limiter as it is today: a missing member fails the test
 * with an explicit message instead of a compile error, so the expectations can be reviewed and
 * executed before the implementation exists.
 * <p>
 * The contract the tests assume:
 * <ul>
 *   <li>{@code int evictIdleBuckets()} - runs one synchronous cleanup pass over every service and
 *       returns how many caller buckets were removed. Called by the scheduled tick and by the
 *       tests, so no test has to wait for a schedule.</li>
 *   <li>{@code int inactivityInterval} - a single gateway setting in minutes,
 *       {@code apiml.gateway.rateLimiterInactivityInterval}, defaulting to one hour (60).</li>
 * </ul>
 * Renaming either member changes this class only; the tests name the behaviour.
 */
public final class IdleBucketEviction {

    static final String EVICT_IDLE_BUCKETS_METHOD = "evictIdleBuckets";
    static final String INACTIVITY_INTERVAL_FIELD = "inactivityInterval";
    static final String INACTIVITY_INTERVAL_PROPERTY = "apiml.gateway.rateLimiterInactivityInterval";
    static final int DEFAULT_INACTIVITY_INTERVAL_MINUTES = 60;

    private IdleBucketEviction() {
    }

    /**
     * @param limiter limiter under test
     * @return number of caller buckets the cleanup pass removed
     */
    public static int evictIdleBuckets(InMemoryRateLimiter limiter) {
        Method method;
        try {
            method = InMemoryRateLimiter.class.getDeclaredMethod(EVICT_IDLE_BUCKETS_METHOD);
        } catch (NoSuchMethodException e) {
            throw new AssertionError("InMemoryRateLimiter#" + EVICT_IDLE_BUCKETS_METHOD
                + "() is not implemented yet (#5113): " + e.getMessage(), e);
        }
        method.setAccessible(true);
        try {
            return (Integer) method.invoke(limiter);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        } catch (InvocationTargetException e) {
            throw new AssertionError(EVICT_IDLE_BUCKETS_METHOD + "() failed: " + e.getCause(), e.getCause());
        }
    }

    /**
     * @param limiter limiter whose effective inactivity interval is read
     * @return the inactivity interval in minutes
     */
    public static int inactivityIntervalOf(InMemoryRateLimiter limiter) {
        try {
            return inactivityIntervalField().getInt(limiter);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * @return the property expression declared on {@code inactivityInterval}, pinning the gateway
     *         setting name, its default and its unit (minutes)
     */
    public static String inactivityIntervalProperty() {
        Value value = inactivityIntervalField().getAnnotation(Value.class);
        if (value == null) {
            throw new AssertionError("InMemoryRateLimiter." + INACTIVITY_INTERVAL_FIELD
                + " must be a gateway setting annotated with @Value(${" + INACTIVITY_INTERVAL_PROPERTY + ":"
                + DEFAULT_INACTIVITY_INTERVAL_MINUTES + "}) (#5113)");
        }
        return value.value();
    }

    private static Field inactivityIntervalField() {
        Field field;
        try {
            field = InMemoryRateLimiter.class.getDeclaredField(INACTIVITY_INTERVAL_FIELD);
        } catch (NoSuchFieldException e) {
            throw new AssertionError("InMemoryRateLimiter." + INACTIVITY_INTERVAL_FIELD
                + " is not implemented yet (#5113): " + e.getMessage(), e);
        }
        field.setAccessible(true);
        return field;
    }

}
