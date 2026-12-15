/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.caching.service.infinispan;

import java.io.FileInputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.net.spi.URLStreamHandlerProvider;

/**
 * Simulates the IBM z/OS keyring URL handlers ({@code safkeyring*://userId/ringName}) in tests:
 * {@code safkeyringtest://userId/name} opens the PKCS12 file {@code ../keystore/service/name.p12}.
 * Registered via {@code META-INF/services/java.net.spi.URLStreamHandlerProvider}.
 */
public class TestKeyringUrlStreamHandlerProvider extends URLStreamHandlerProvider {

    public static final String PROTOCOL = "safkeyringtest";

    @Override
    public URLStreamHandler createURLStreamHandler(String protocol) {
        if (!PROTOCOL.equals(protocol)) {
            return null;
        }
        return new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                return new URLConnection(url) {
                    @Override
                    public void connect() {
                        // nothing to connect, the stream is opened on demand
                    }

                    @Override
                    public InputStream getInputStream() throws java.io.IOException {
                        return new FileInputStream("../keystore/service" + url.getPath() + ".p12");
                    }
                };
            }
        };
    }

}
