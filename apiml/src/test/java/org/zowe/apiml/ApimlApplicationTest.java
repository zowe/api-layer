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
import org.springframework.boot.context.event.ApplicationContextInitializedEvent;
import org.springframework.context.support.GenericApplicationContext;
import org.zowe.apiml.extension.ExtensionConfigReader;
import org.zowe.apiml.extension.ExtensionsLoader;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApimlApplicationTest {

    @Test
    void broadExtensionPackageRespectsApplicationScanExclusions() {
        var reader = mock(ExtensionConfigReader.class);
        when(reader.getBasePackages()).thenReturn(new String[]{"org.zowe"});
        var application = ApimlApplication.createSpringApplication(reader);
        var loader = application.getListeners().stream()
            .filter(ExtensionsLoader.class::isInstance)
            .map(ExtensionsLoader.class::cast)
            .findFirst().orElseThrow();

        try (var context = new GenericApplicationContext()) {
            loader.onApplicationEvent(new ApplicationContextInitializedEvent(application, new String[0], context));

            assertTrue(context.containsBeanDefinition("sampleExtensionController"));
            assertFalse(context.containsBeanDefinition("registerToApiLayer"));
            assertFalse(context.containsBeanDefinition("enableApiDiscoveryConfig"));
        }
    }

}
