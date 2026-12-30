/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The bundled apiml image ships {@code config/docker/apiml.yml} as {@code /docker/apiml.yml} and loads it
 * as an additional Spring configuration location. The Docker integration environments run the health
 * endpoint unprotected ({@code APIML_HEALTH_PROTECTED=false}) and the startup check reads
 * {@code components.zaas.details.auth} from it, so the image configuration must keep showing health
 * details even though the jar default is {@code when-authorized}.
 */
class DockerImageHealthConfigTest {

    @Test
    void imageConfigurationShowsHealthDetailsWhenTheEndpointIsUnprotected() throws Exception {
        var factory = new YamlPropertiesFactoryBean();
        factory.setResources(new FileSystemResource(repositoryFile("config/docker/apiml.yml")));
        Properties config = factory.getObject();

        assertEquals("always", config.getProperty("management.endpoint.health.showDetails"));
    }

    private static Path repositoryFile(String relativePath) {
        var directory = Path.of("").toAbsolutePath();
        while (directory != null) {
            var candidate = directory.resolve(relativePath);
            if (Files.exists(candidate)) {
                return candidate;
            }
            directory = directory.getParent();
        }
        throw new IllegalStateException("Cannot find " + relativePath + " above " + Path.of("").toAbsolutePath());
    }

}
