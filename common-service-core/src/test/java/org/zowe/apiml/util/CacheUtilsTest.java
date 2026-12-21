/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCache;
import org.zowe.apiml.cache.CompositeKey;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CacheUtilsTest {

    private static final CompositeKey TEST_5 = new CompositeKey("test", 5);
    private static final CompositeKey NEXT_10 = new CompositeKey("next", 10);
    private static final CompositeKey NEXT_15 = new CompositeKey("next", 15);

    private CacheUtils underTest;
    private CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        underTest = new CacheUtils();
        cacheManager = mock(CacheManager.class);
    }

    private Map<Object, Object> registerMapCache(String name) {
        Map<Object, Object> nativeCache = new ConcurrentHashMap<>(Map.of(
            "abc", "A",
            TEST_5, "B",
            NEXT_10, "C",
            NEXT_15, "D"
        ));
        Cache cache = mock(Cache.class);
        when(cacheManager.getCache(name)).thenReturn(cache);
        when(cache.getNativeCache()).thenReturn(nativeCache);
        return nativeCache;
    }

    @Nested
    class GivenEvictSubset {

        @Test
        void whenCacheIsUnknown_thenThrowsException() {
            IllegalArgumentException iae = assertThrows(
                IllegalArgumentException.class,
                () -> underTest.evictSubset(cacheManager, "missing", x -> true)
            );
            assertEquals("Unknown cache missing", iae.getMessage());
        }

        @Test
        void whenNativeCacheIsNotMap_thenClearWholeCache() {
            Cache cache = mock(Cache.class);
            when(cacheManager.getCache("other")).thenReturn(cache);
            when(cache.getNativeCache()).thenReturn(new Object());

            underTest.evictSubset(cacheManager, "other", x -> false);

            verify(cache).clear();
        }

        @Test
        void whenPredicateMatchesNothing_thenEvictOnlyNonCompositeKeys() {
            Map<Object, Object> nativeCache = registerMapCache("cache");

            underTest.evictSubset(cacheManager, "cache", x -> false);

            assertThat(nativeCache).containsOnlyKeys(TEST_5, NEXT_10, NEXT_15);
        }

        @Test
        void whenPredicateMatchesFirstPart_thenEvictMatchingAndNonCompositeKeys() {
            Map<Object, Object> nativeCache = registerMapCache("cache");

            underTest.evictSubset(cacheManager, "cache", x -> x.equals(0, "test"));

            assertThat(nativeCache).containsOnlyKeys(NEXT_10, NEXT_15);
        }

        @Test
        void whenPredicateMatchesSecondPart_thenEvictMatchingAndNonCompositeKeys() {
            Map<Object, Object> nativeCache = registerMapCache("cache");

            underTest.evictSubset(cacheManager, "cache", x -> (Integer) x.get(1) > 10);

            assertThat(nativeCache).containsOnlyKeys(TEST_5, NEXT_10);
        }

    }

    @Nested
    class GivenGetAllRecords {

        @Test
        void whenCacheIsUnknown_thenThrowsException() {
            IllegalArgumentException iae = assertThrows(
                IllegalArgumentException.class,
                () -> underTest.getAllRecords(cacheManager, "unknownCacheName")
            );
            assertEquals("Unknown cache unknownCacheName", iae.getMessage());
        }

        @Test
        void whenNoOpCache_thenEmpty() {
            Cache cache = mock(Cache.class);
            when(cacheManager.getCache("knownCacheName")).thenReturn(cache);
            when(cache.getNativeCache()).thenReturn(new NoOpCache("knownCacheName"));

            assertEquals(0, underTest.getAllRecords(cacheManager, "knownCacheName").size());
        }

        @Test
        void whenNativeCacheIsUnsupported_thenThrowsException() {
            Cache cache = mock(Cache.class);
            when(cacheManager.getCache("knownCacheName")).thenReturn(cache);
            when(cache.getNativeCache()).thenReturn(new Object());

            IllegalArgumentException iae = assertThrows(
                IllegalArgumentException.class,
                () -> underTest.getAllRecords(cacheManager, "knownCacheName")
            );
            assertTrue(iae.getMessage().startsWith("Unsupported type of cache : "));
        }

        @Test
        void whenNativeCacheIsMap_thenReturnAllStoredValues() {
            registerMapCache("knownCacheName");

            List<String> values = underTest.getAllRecords(cacheManager, "knownCacheName");

            assertThat(values).containsExactlyInAnyOrder("A", "B", "C", "D");
        }

    }

}
