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
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.http.codec.autoconfigure.HttpCodecsProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The embedded {@code application.yml} is the default configuration of the shipped modulith jar. It must
 * not carry placeholder credentials or expose health details to callers that are not authorized.
 */
class ApimlJarDefaultsSecurityTest {

    private static Properties defaultDocument() throws IOException {
        var sources = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        var source = sources.get(0);
        assertFalse(source.containsProperty("spring.config.activate.on-profile"),
            "The first document of application.yml must be the unconditional defaults");

        var factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource("application.yml"));
        return factory.getObject();
    }

    @Test
    void theJarDefaultsCarryNoPlaceholderKeystorePasswords() throws IOException {
        Properties defaults = defaultDocument();

        assertFalse(defaults.containsKey("server.ssl.keyPassword"),
            "application.yml still ships a default server.ssl.keyPassword");
        assertFalse(defaults.containsKey("server.ssl.keyStorePassword"),
            "application.yml still ships a default server.ssl.keyStorePassword");
        assertFalse(defaults.containsKey("server.ssl.trustStorePassword"),
            "application.yml still ships a default server.ssl.trustStorePassword");
    }

    @Test
    void theJarDefaultsDoNotAlwaysShowHealthDetails() throws IOException {
        Properties defaults = defaultDocument();

        assertEquals("when-authorized", defaults.getProperty("management.endpoint.health.showDetails"));
    }

    /**
     * Spring Boot 4 removed the {@code spring.codec.*} names in favour of {@code spring.http.codecs.*}; a
     * limit written under the old name is silently ignored and the reactive codec keeps its 256 KB default,
     * which rejects a full peer-replication batch. Bind the value through Boot's own properties class so a
     * later rename of either side fails this test.
     */
    @Test
    void theCodecLimitIsBoundThroughTheBoot4CodecsProperty() throws IOException {
        Properties defaults = defaultDocument();
        assertFalse(defaults.containsKey("spring.codec.max-in-memory-size"),
            "application.yml sets the codec limit under the property name Spring Boot 4 removed");

        var sources = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        var binder = new Binder(ConfigurationPropertySources.from(sources));
        var codecs = binder.bind("spring.http.codecs", Bindable.of(HttpCodecsProperties.class)).get();

        assertEquals(DataSize.ofMegabytes(4), codecs.getMaxInMemorySize());
    }

}
