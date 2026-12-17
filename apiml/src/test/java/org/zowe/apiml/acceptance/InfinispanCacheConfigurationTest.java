/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import org.infinispan.configuration.cache.CacheMode;
import org.infinispan.spring.embedded.provider.SpringEmbeddedCacheManager;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.TestPropertySource;
import org.zowe.apiml.caching.service.infinispan.config.LazyCacheManager;

import java.time.Duration;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@AcceptanceTest
@TestPropertySource(properties = {
    "caching.storage.mode=infinispan",
    "caching.storage.infinispan.standalone=false",
    "caching.storage.infinispan.initialHosts=localhost[7800]",
    "infinispan.embedded.enabled=true",
    "jgroups.bind.port=7800",
    "jgroups.bind.address=localhost",
    "apiml.enabled=false"
})
class InfinispanCacheConfigurationTest {

    @Autowired
    private LazyCacheManager cacheManager;

    @Autowired
    private CacheManager springCacheManager;

    @Test
    void givenModulith_whenContextStarts_thenDefaultSpringCacheManagerIsBackedByInfinispan() {
        // Spring Cloud also registers a dedicated cache manager for load balancing.
        var embedded = assertInstanceOf(SpringEmbeddedCacheManager.class, springCacheManager);
        assertSame(cacheManager, embedded.getNativeCacheManager());
    }

    @ParameterizedTest
    @ValueSource(strings = {"zoweCache", "zoweInvalidatedTokenCache", "zoweInvalidatedTokenItemCache", "invalidatedJwtTokens"})
    void testDistributedCacheConfiguration(String cacheName) {
        var config = cacheManager.getCacheConfiguration(cacheName);

        assertEquals(CacheMode.REPL_SYNC, config.clustering().cacheMode());
    }


    @Test
    void testRevocationCacheIsRegisteredAndBounded() {
        assertTrue(cacheManager.getCacheNames().contains("zoweInvalidatedTokenItemCache"));

        var config = cacheManager.getCacheConfiguration("zoweInvalidatedTokenItemCache");

        assertEquals(CacheMode.REPL_SYNC, config.clustering().cacheMode());
        assertEquals(100000L, config.memory().maxCount());
        assertFalse(config.persistence().stores().isEmpty(), "eviction must fall back to the store, not lose entries");
        assertEquals(-1, config.expiration().lifespan());
    }

    @ParameterizedTest
    @MethodSource("cacheConfigurationsForValidation")
    void testZosmfSmallCacheConfiguration(String cacheName, long maxCount,  Duration expiration) {
        var config = cacheManager.getCacheConfiguration(cacheName);

        assertTrue(config.memory().isOffHeap());
        assertTrue(config.simpleCache());
        assertEquals(CacheMode.LOCAL, config.clustering().cacheMode());
        assertEquals(maxCount, config.memory().maxCount());
        assertEquals(expiration.toMillis(), config.expiration().lifespan());

        assertEquals(12, cacheManager.getCacheNames().size());
    }

    private static Stream<Arguments> cacheConfigurationsForValidation() {
        return Stream.of(
            arguments("validatedJwtTokens", 1000L, Duration.ofMinutes(1)),
            arguments("zosmfAuthenticationEndpoint", 10L, Duration.ofHours(1)),
            arguments("zosmfInfo", 10L, Duration.ofHours(1)),
            arguments("zosmfJwtEndpoint", 10L, Duration.ofHours(1)),
            arguments("trustedCertificates", 1000L, Duration.ofHours(1)),
            arguments("parseOIDCToken", 1000L, Duration.ofSeconds(20)),
            arguments("validationOIDCToken", 1000L, Duration.ofSeconds(20))
        );
    }

}
