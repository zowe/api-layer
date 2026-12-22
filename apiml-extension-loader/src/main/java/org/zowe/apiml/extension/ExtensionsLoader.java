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
        if (event.getApplicationContext() instanceof BeanDefinitionRegistry registry) {
            ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(new AnnotationConfigApplicationContext());

            String[] extensionsBasePackages = configReader.getBasePackages();
            log.info("Loading extensions defined in {} packages", Arrays.toString(extensionsBasePackages));
            if (extensionsBasePackages.length > 0) {
                try {
                    if (excludeFilter != null) {
                        scanner.addExcludeFilter(excludeFilter);
                    }
                    scanner.scan(extensionsBasePackages);

                    String[] beanNames = scanner.getRegistry().getBeanDefinitionNames();
                    for (String name : beanNames) {
                        if (!registry.containsBeanDefinition(name)) {
                            registry.registerBeanDefinition(name, scanner.getRegistry().getBeanDefinition(name));
                        } else {
                            log.info("Bean with name " + name + " is already registered in the context");
                        }
                    }
                } catch (Exception e) {
                    log.error("Failed loading extensions", e);
                }
            }
        } else {
            log.error("Expected Spring context to be a BeanDefinitionRegistry. Extensions are not loaded");
        }
    }

}
