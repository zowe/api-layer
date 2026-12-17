/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.websocket;

import org.apache.tomcat.websocket.WsWebSocketContainer;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.security.HttpsConfig;
import org.zowe.apiml.security.HttpsFactory;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class ApimlWebSocketClientTest {

    @Test
    void restrictsTheEndpointEngineToTls12() {
        var config = HttpsConfig.builder().enabledProtocols(new String[] {"TLSv1.2"}).build();
        var client = new ApimlWebSocketClient(new HttpsFactory(config).getSslContext(), new WsWebSocketContainer());
        var endpoint = client.createEndpointConfig(null, List.of());
        var engine = endpoint.getSSLContext().createSSLEngine("localhost", 443);
        engine.setUseClientMode(true);

        assertArrayEquals(new String[] {"TLSv1.2"}, engine.getEnabledProtocols());
    }

    @Test
    void defaultsToTls13() {
        var context = new HttpsFactory(HttpsConfig.builder().build()).getSslContext();
        var client = new ApimlWebSocketClient(context, new WsWebSocketContainer());

        var engine = client.createEndpointConfig(null, List.of()).getSSLContext().createSSLEngine("localhost", 443);
        engine.setUseClientMode(true);
        assertArrayEquals(new String[] {"TLSv1.3"}, engine.getEnabledProtocols());
    }
}
