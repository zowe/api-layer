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

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.context.event.ApplicationContextInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.type.filter.TypeFilter;

import java.util.Arrays;

/**
 * Loader of extensions
*
*/
@Slf4j
@RequiredArgsConstructor
public class ExtensionsLoader implements ApplicationListener<ApplicationContextInitializedEvent> {

    @NonNull
    private final ExtensionConfigReader configReader;
    private final TypeFilter excludeFilter;

    public ExtensionsLoader(ExtensionConfigReader configReader) {
        this(configReader, null);
    }

    @Override
    public void onApplicationEvent(ApplicationContextInitializedEvent event) {
        if (!(event.getApplicationContext() instanceof BeanDefinitionRegistry registry)) {
            log.error("Expected Spring context to be a BeanDefinitionRegistry. Extensions are not loaded");
            return;
        }

        configReader.setSpringEnvironment(event.getApplicationContext().getEnvironment());
        String[] extensionsBasePackages = configReader.getBasePackages();
        log.info("Loading extensions defined in {} packages", Arrays.toString(extensionsBasePackages));
        if (extensionsBasePackages.length == 0) {
            return;
        }

        try {
            scanAndRegisterExtensions(registry, extensionsBasePackages);
        } catch (Exception e) {
            log.error("Failed loading extensions", e);
        }
    }

    private void scanAndRegisterExtensions(BeanDefinitionRegistry registry, String[] extensionsBasePackages) {
        ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(new AnnotationConfigApplicationContext());
        if (excludeFilter != null) {
            scanner.addExcludeFilter(excludeFilter);
        }
        scanner.scan(extensionsBasePackages);

        for (String name : scanner.getRegistry().getBeanDefinitionNames()) {
            if (registry.containsBeanDefinition(name)) {
                log.info("Bean with name {} is already registered in the context", name);
                continue;
            }
            registry.registerBeanDefinition(name, scanner.getRegistry().getBeanDefinition(name));
        }
    }

}
