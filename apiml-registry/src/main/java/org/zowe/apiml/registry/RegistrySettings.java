/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry;

/**
 * Registry tunables.
 * <p>
 * Named Settings rather than Config deliberately: gateway-service already has an
 * {@code org.zowe.apiml.gateway.config.RegistryConfig} {@code @Configuration} class, and in the modulith - where
 * both are on the same context - two beans called {@code registryConfig} collide. Spring picks one and then fails
 * obscurely when it tries to invoke the other's factory methods on it.
 * <p>
 * The defaults are Eureka's, verified against {@code DefaultEurekaServerConfig} and Spring Cloud's
 * {@code EurekaServerConfigBean} 4.3.3, because an existing deployment that does not set these must keep behaving
 * as it does today. Changing a default here changes eviction timing on every upgraded system.
 *
 * @param selfPreservationEnabled       whether a suspiciously low renewal rate suspends eviction entirely
 * @param renewalPercentThreshold       fraction of expected renewals that must arrive for eviction to stay on
 * @param expectedClientRenewalIntervalSeconds how often a client is assumed to heartbeat
 * @param deltaRetentionMs              how long a change stays visible in the delta response
 * @param defaultLeaseDurationSecs      lease duration used when a registrant does not supply one
 * @param defaultRenewalIntervalSecs    renewal interval used when a registrant does not supply one
 * @param maxInstancesPerApp            how many instances one application may hold at once
 * @param maxMetadataEntries            how many metadata entries one instance may declare
 */
public record RegistrySettings(
    boolean selfPreservationEnabled,
    double renewalPercentThreshold,
    int expectedClientRenewalIntervalSeconds,
    long deltaRetentionMs,
    int defaultLeaseDurationSecs,
    int defaultRenewalIntervalSecs,
    int maxInstancesPerApp,
    int maxMetadataEntries
) {

    public static final double DEFAULT_RENEWAL_PERCENT_THRESHOLD = 0.85;
    public static final int DEFAULT_EXPECTED_CLIENT_RENEWAL_INTERVAL_SECONDS = 30;
    public static final long DEFAULT_DELTA_RETENTION_MS = 3 * 60 * 1000L;
    public static final int DEFAULT_LEASE_DURATION_SECS = 90;
    public static final int DEFAULT_RENEWAL_INTERVAL_SECS = 30;

    /**
     * Far above any real application - a big API ML deployment runs a few instances of each service - and low
     * enough that a client registering in a loop cannot grow the registry without bound.
     */
    public static final int DEFAULT_MAX_INSTANCES_PER_APP = 1000;

    /**
     * Far above any real registration - a service with many routes and APIs declares perhaps a hundred metadata
     * keys - and low enough that one instance cannot carry an arbitrary payload into the registry.
     */
    public static final int DEFAULT_MAX_METADATA_ENTRIES = 256;

    /**
     * A non-positive limit is a missing or mistyped property, not a request to switch the protection off: a limit
     * of 0 would otherwise mean "refuse everything" and a negative one "no limit".
     */
    public RegistrySettings {
        if (maxInstancesPerApp <= 0) {
            maxInstancesPerApp = DEFAULT_MAX_INSTANCES_PER_APP;
        }
        if (maxMetadataEntries <= 0) {
            maxMetadataEntries = DEFAULT_MAX_METADATA_ENTRIES;
        }
    }

    public static RegistrySettings defaults() {
        return new RegistrySettings(
            true,
            DEFAULT_RENEWAL_PERCENT_THRESHOLD,
            DEFAULT_EXPECTED_CLIENT_RENEWAL_INTERVAL_SECONDS,
            DEFAULT_DELTA_RETENTION_MS,
            DEFAULT_LEASE_DURATION_SECS,
            DEFAULT_RENEWAL_INTERVAL_SECS,
            DEFAULT_MAX_INSTANCES_PER_APP,
            DEFAULT_MAX_METADATA_ENTRIES
        );
    }

    public RegistrySettings withSelfPreservation(boolean enabled) {
        return new RegistrySettings(enabled, renewalPercentThreshold, expectedClientRenewalIntervalSeconds,
            deltaRetentionMs, defaultLeaseDurationSecs, defaultRenewalIntervalSecs,
            maxInstancesPerApp, maxMetadataEntries);
    }

    public RegistrySettings withDeltaRetentionMs(long retentionMs) {
        return new RegistrySettings(selfPreservationEnabled, renewalPercentThreshold,
            expectedClientRenewalIntervalSeconds, retentionMs, defaultLeaseDurationSecs, defaultRenewalIntervalSecs,
            maxInstancesPerApp, maxMetadataEntries);
    }

    public RegistrySettings withLimits(int instancesPerApp, int metadataEntries) {
        return new RegistrySettings(selfPreservationEnabled, renewalPercentThreshold,
            expectedClientRenewalIntervalSeconds, deltaRetentionMs, defaultLeaseDurationSecs,
            defaultRenewalIntervalSecs, instancesPerApp, metadataEntries);
    }

}
