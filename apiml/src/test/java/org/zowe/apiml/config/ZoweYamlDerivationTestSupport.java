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

import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ByteArrayResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

final class ZoweYamlDerivationTestSupport {

    private ZoweYamlDerivationTestSupport() {
    }

    /**
     * @return the repository root, located from the working directory so a test can read files
     *         that are not on its own classpath (the package launcher and the package test
     *         resources).
     */
    static Path repositoryRoot() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            if (Files.isRegularFile(current.resolve(ZoweYamlChangedKeysGenerator.THIN_LAUNCHER))
                && Files.isRegularFile(current.resolve("settings.gradle"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Cannot locate the repository root from " + Path.of("").toAbsolutePath());
    }

    static String readRepositoryFile(String path) throws IOException {
        return Files.readString(repositoryRoot().resolve(path), StandardCharsets.UTF_8);
    }

    static Map<String, Object> flatten(String yaml) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)));
        Properties properties = factory.getObject();
        Map<String, Object> flattened = new LinkedHashMap<>();
        if (properties != null) {
            for (Map.Entry<Object, Object> entry : properties.entrySet()) {
                flattened.put(String.valueOf(entry.getKey()),
                    entry.getValue() == null ? null : String.valueOf(entry.getValue()));
            }
        }
        return flattened;
    }

    static ZoweYamlDerivationContext context(String yaml, Map<String, String> environment) {
        return new ZoweYamlDerivationContext(flatten(yaml), environment::get);
    }

    static ZoweYamlDerivationContext context(String yaml, Map<String, String> environment, String osName) {
        return new ZoweYamlDerivationContext(flatten(yaml), environment::get,
            ZoweYamlRuntimeEnvironmentAllowlist.get(),
            name -> "os.name".equals(name) ? osName : null);
    }

    static Map<String, Object> derive(String yaml, Map<String, String> environment) {
        return ZoweYamlDerivedProperties.derive(flatten(yaml), environment::get);
    }

}
