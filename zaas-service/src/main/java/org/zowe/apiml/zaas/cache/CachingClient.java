/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.cache;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.Collection;
import java.util.Map;

public interface CachingClient {

    void create(CachingClient.KeyValue kv);

    void appendList(String mapKey, CachingClient.KeyValue kv);

    /**
     * Reads every map in full.
     *
     * @deprecated on this release's caching service this returns the per-item layout, and it is only still
     *     reachable as the fallback for a caching service that predates {@link #getMapItems(Map)}.
     *     Use {@link #getMapItems(Map)} for anything on the request path.
     */
    @Deprecated(since = "3.6.0") // scheduled for removal with the legacy read path
    Map<String, Map<String, String>> readAllMaps();

    /**
     * Looks up only the given item keys, grouped by map key, and returns only the entries that exist.
     */
    Map<String, Map<String, String>> getMapItems(Map<String, Collection<String>> keysByMapKey);

    /**
     * Reads the pre-cutover, whole-map revocation layout, which this release never writes to.
     *
     * @deprecated consulted only for tokens issued before the cutover; removed once they have all expired.
     */
    @Deprecated(since = "3.6.0") // scheduled for removal with the legacy read path
    Map<String, Map<String, String>> readAllLegacyMaps();

    /**
     * Whether the caching service on the other end understands {@link #getMapItems(Map)}.
     */
    boolean supportsMapItemQuery();

    void evictTokens(String key);

    void evictRules(String key);

    CachingClient.KeyValue read(String key);

    void update(CachingClient.KeyValue kv);

    void delete(String key);

        /**
         * Data POJO that represents entry in caching service
         */
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        @Data
        public static class KeyValue {

            private final String key;
            private final String value;

            /**
             * Requested lifespan of the entry, in seconds.
             */
            private final Long ttlSeconds;

            public KeyValue() {
                this("", "", null);
            }

            public KeyValue(String key, String value) {
                this(key, value, null);
            }

            @JsonCreator
            public KeyValue(
                @JsonProperty("key") String key,
                @JsonProperty("value") String value,
                @JsonProperty("ttlSeconds") Long ttlSeconds
            ) {
                this.key = key;
                this.value = value;
                this.ttlSeconds = ttlSeconds;
            }

        }


}
