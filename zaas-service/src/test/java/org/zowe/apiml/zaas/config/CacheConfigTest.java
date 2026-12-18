/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.zowe.apiml.cache.CompositeKeyGenerator;
import org.zowe.apiml.cache.CompositeKeyGeneratorWithoutLast;
import org.zowe.apiml.cache.Storage;
import org.zowe.apiml.security.HttpsConfig;
import org.zowe.apiml.zaas.cache.CachingClient;
import org.zowe.apiml.zaas.cache.LocalCachingClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, classes = CacheConfig.class)
@ActiveProfiles("test")
class CacheConfigTest {

    @MockitoBean
    private Storage storage;

    @MockitoBean
    private HttpsConfig httpsConfig;

    @MockitoBean
    private CacheManager cacheManager;

    @Autowired
    private ApplicationContext context;

    @Test
    void givenCacheConfig_whenContextStarts_thenKeyGeneratorsAreDefined() {
        assertThat(context.getBean(CacheConfig.COMPOSITE_KEY_GENERATOR)).isInstanceOf(CompositeKeyGenerator.class);
        assertThat(context.getBean(CacheConfig.COMPOSITE_KEY_GENERATOR_WITHOUT_LAST)).isInstanceOf(CompositeKeyGeneratorWithoutLast.class);
    }

    @Test
    void givenCacheConfig_whenContextStarts_thenCachingClientIsLocal() {
        assertThat(context.getBean(CachingClient.class)).isInstanceOf(LocalCachingClient.class);
    }

}
