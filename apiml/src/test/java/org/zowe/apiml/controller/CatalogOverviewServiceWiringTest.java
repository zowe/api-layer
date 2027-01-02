/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.controller;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zowe.apiml.config.ApplicationInfo;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.product.version.VersionService;
import org.zowe.apiml.zaas.security.login.Providers;
import org.zowe.apiml.zaas.security.service.JwtSecurity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The overview reports the instances this process registered, so it reads the in-JVM registry client.
 * Two {@link DiscoveryClient} beans can exist at once in the application context; this pins which one the
 * service is wired to.
 */
class CatalogOverviewServiceWiringTest {

    private static final String AUTH_SERVICE_ID = CoreService.GATEWAY.getServiceId();

    @Test
    void whenTwoDiscoveryClientsExist_thenTheOverviewReadsTheRegistryClient() {
        DiscoveryClient registryDiscoveryClient = mock(DiscoveryClient.class);
        DiscoveryClient remoteDiscoveryClient = mock(DiscoveryClient.class);
        when(registryDiscoveryClient.getInstances(AUTH_SERVICE_ID))
            .thenReturn(List.of(mock(ServiceInstance.class), mock(ServiceInstance.class)));

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean("apimlRegistryDiscoveryClient", DiscoveryClient.class, () -> remoteDiscoveryClient);
            context.registerBean("registryDiscoveryClient", DiscoveryClient.class, () -> registryDiscoveryClient);
            context.registerBean(VersionService.class, () -> mock(VersionService.class));
            context.registerBean(ApplicationInfo.class,
                () -> ApplicationInfo.builder().authServiceId(AUTH_SERVICE_ID).build());
            context.registerBean(Providers.class, () -> mock(Providers.class));
            context.registerBean(JwtSecurity.class, () -> mock(JwtSecurity.class));
            context.register(CatalogOverviewService.class);
            context.refresh();

            assertEquals(2, context.getBean(CatalogOverviewService.class).overview().instanceCount());
            verify(remoteDiscoveryClient, never()).getInstances(anyString());
        }
    }

}
