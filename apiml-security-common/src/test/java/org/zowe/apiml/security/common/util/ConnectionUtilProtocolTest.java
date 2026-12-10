/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security.common.util;

import io.netty.buffer.ByteBufAllocator;
import io.netty.util.ReferenceCountUtil;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.zowe.apiml.product.web.HttpConfig;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class ConnectionUtilProtocolTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "TLSv1.2,TLSv1.3"})
    void enablesOnlyConfiguredProtocols(String protocols) {
        var runner = new ApplicationContextRunner()
            .withBean(ServerProperties.class)
            .withUserConfiguration(HttpConfig.class)
            .withPropertyValues(
                "apiml.service.ssl.trust-store=../keystore/service/service.truststore.p12",
                "apiml.service.ssl.trust-store-password=password");
        if (!protocols.isEmpty()) {
            runner = runner.withPropertyValues("apiml.service.ssl.enabled-protocols=" + protocols);
        }
        runner.run(context -> {
            var configured = ConnectionUtil.getSslContext(context.getBean(HttpConfig.class), false);
            var actual = configured.newEngine(ByteBufAllocator.DEFAULT);
            try {
                assertArrayEquals(protocols.isEmpty() ? new String[] {"TLSv1.3"} : protocols.split(","), actual.getEnabledProtocols());
            } finally {
                ReferenceCountUtil.release(actual);
                ReferenceCountUtil.release(configured);
            }
        });
    }
}
