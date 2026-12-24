/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Reads the checked-in configuration parity files that ship in the apiml jar
 * (the JVM system-property classification and the runtime environment allowlist).
 */
final class ZoweYamlCheckedInFiles {

    private ZoweYamlCheckedInFiles() {
    }

    static List<String> lines(String resource) {
        ClassLoader classLoader = ZoweYamlCheckedInFiles.class.getClassLoader();
        try (InputStream stream = classLoader.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("Missing checked-in resource " + resource);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read checked-in resource " + resource, e);
        }
    }

}
