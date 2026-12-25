/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.extension;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

@ExtendWith(MockitoExtension.class)
class ZoweRuntimeEnvironmentTest {

    private final ZoweRuntimeEnvironment env = ZoweRuntimeEnvironment.defaultEnv();

    @Nested
    class WhenReadingEnvironmentInformation {

        @Nested
        class GivenEnvironmentIsTheDefault {

            @Test
            void pluginDirIsNotSetLocally() {
                Assertions.assertSame(Optional.empty(), env.getPluginsDir());
            }

            @Test
            void installedComponentsAreNotSet() {
                assertEquals(0, env.getInstalledComponents().size());
            }

            @Test
            void enabledComponentsAreNotSet() {
                assertEquals(0, env.getEnabledComponents().size());
            }

            @Test
            void extensionDirectoryIsNotSet() {
                assertNull(env.getExtensionDirectory());
            }

            @Test
            void workspaceDirectoryIsNotSet() {
                assertNull(env.getWorkspaceDirectory());
            }
        }

        @Nested
        class GivenSpringEnvironmentIsProvided {

            @Test
            void givenComponentPluginsDirProperty_whenGetPluginsDir_thenReturnPropertyValue() {
                MockEnvironment springEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.COMPONENTS_APP_SERVER_DIR_PROPERTY, "/yaml/plugins");
                var runtimeEnv = new ZoweRuntimeEnvironment(springEnv, Map.of());

                assertEquals(Optional.of("/yaml/plugins"), runtimeEnv.getPluginsDir());
            }

            @Test
            void givenOnlyWorkspaceProperty_whenGetPluginsDir_thenFallbackToWorkspace() {
                MockEnvironment springEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.WORKSPACE_DIR_PROPERTY, "/yaml/workspace");
                var runtimeEnv = new ZoweRuntimeEnvironment(springEnv, Map.of());

                assertEquals(Optional.of("/yaml/workspace"), runtimeEnv.getPluginsDir());
            }

            @Test
            void givenPluginsDirPropertyAndWorkspaceEnv_whenGetPluginsDir_thenPreferMoreSpecificTier() {
                MockEnvironment springEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.COMPONENTS_APP_SERVER_DIR_PROPERTY, "/yaml/plugins");
                var runtimeEnv = new ZoweRuntimeEnvironment(
                    springEnv,
                    Map.of(ZoweRuntimeEnvironment.WORKSPACE_DIR_ENV, "/env/workspace")
                );

                assertEquals(Optional.of("/yaml/plugins"), runtimeEnv.getPluginsDir());
            }

            @Test
            void givenPropertyAndEnvForSameTier_whenGetPluginsDir_thenEnvOverridesProperty() {
                MockEnvironment springEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.COMPONENTS_APP_SERVER_DIR_PROPERTY, "/yaml/plugins");
                var runtimeEnv = new ZoweRuntimeEnvironment(
                    springEnv,
                    Map.of(ZoweRuntimeEnvironment.COMPONENTS_APP_SERVER_DIR_ENV, "/env/plugins")
                );

                assertEquals(Optional.of("/env/plugins"), runtimeEnv.getPluginsDir());
            }

            @Test
            void givenLegacyZwedPluginsDir_whenGetPluginsDir_thenItWins() {
                MockEnvironment springEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.COMPONENTS_APP_SERVER_DIR_PROPERTY, "/yaml/plugins");
                var runtimeEnv = new ZoweRuntimeEnvironment(
                    springEnv,
                    Map.of(ZoweRuntimeEnvironment.PLUGINS_DIR_ENV, "/zwed/plugins")
                );

                assertEquals(Optional.of("/zwed/plugins"), runtimeEnv.getPluginsDir());
            }

            @Test
            void givenExtensionDirectoryProperty_whenGetExtensionDirectory_thenReturnPropertyValue() {
                MockEnvironment springEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.EXTENSION_DIR_PROPERTY, "/yaml/extensions");
                var runtimeEnv = new ZoweRuntimeEnvironment(springEnv, Map.of());

                assertEquals("/yaml/extensions", runtimeEnv.getExtensionDirectory());
            }

            @Test
            void givenComponentListsInEnvMap_whenReadingComponents_thenReturnParsedLists() {
                var runtimeEnv = new ZoweRuntimeEnvironment(null, Map.of(
                    ZoweRuntimeEnvironment.INSTALLED_EXTENSIONS_ENV, "compA,compB",
                    ZoweRuntimeEnvironment.ENABLED_EXTENSIONS_ENV, "compB",
                    ZoweRuntimeEnvironment.PRIVATE_WORKSPACE_ENV, "/private/ws"
                ));

                assertEquals(List.of("compA", "compB"), runtimeEnv.getInstalledComponents());
                assertEquals(List.of("compB"), runtimeEnv.getEnabledComponents());
                assertEquals("/private/ws", runtimeEnv.getWorkspaceDirectory());
            }

            @Test
            void givenReaderWithNoSpringEnv_whenSetSpringEnvironment_thenAttachesWithoutOverwritingExplicitEnv() {
                var reader = new ExtensionConfigReader(new ZoweRuntimeEnvironment(null, Map.of()));
                MockEnvironment firstEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.EXTENSION_DIR_PROPERTY, "/first");
                MockEnvironment secondEnv = new MockEnvironment()
                    .withProperty(ZoweRuntimeEnvironment.EXTENSION_DIR_PROPERTY, "/second");

                reader.setSpringEnvironment(firstEnv);
                reader.setSpringEnvironment(secondEnv);

                ZoweRuntimeEnvironment attached = (ZoweRuntimeEnvironment) ReflectionTestUtils.getField(reader, "environment");
                assertSame(firstEnv, attached.getSpringEnvironment());

                var defaultRuntime = ZoweRuntimeEnvironment.defaultEnv();
                assertSame(defaultRuntime, defaultRuntime.withSpringEnvironment(null));
                assertEquals("/first", defaultRuntime.withSpringEnvironment(firstEnv).getExtensionDirectory());
            }
        }
    }
}
