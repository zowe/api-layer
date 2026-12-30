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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.zowe.apiml.config.ApplicationInfo;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.product.version.VersionInfo;
import org.zowe.apiml.product.version.VersionInfoDetails;
import org.zowe.apiml.product.version.VersionService;
import org.zowe.apiml.zaas.security.login.Providers;
import org.zowe.apiml.zaas.security.service.JwtSecurity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogOverviewServiceTest {

    private static final String AUTH_SERVICE_ID = CoreService.GATEWAY.getServiceId();
    private static final VersionInfo API_ML_3_5_2 = new VersionInfo(null, new VersionInfoDetails("3.5.2", "427", "abc"));

    @Mock
    private DiscoveryClient discoveryClient;
    @Mock
    private VersionService versionService;
    @Mock
    private Providers providers;
    @Mock
    private JwtSecurity jwtSecurity;
    @Mock
    private JwtSecurity.ZosmfListener zosmfListener;

    @Nested
    class GivenZosmfIsTheAuthenticationProvider {

        private CatalogOverviewService service;

        @BeforeEach
        void setUp() {
            when(providers.isZosfmUsed()).thenReturn(true);
            when(versionService.getVersion()).thenReturn(API_ML_3_5_2);
            service = new CatalogOverviewService(discoveryClient, versionService, applicationInfo(), providers, jwtSecurity);
        }

        @Test
        void whenZosmfIsReady_thenAuthenticationIsReady() {
            when(jwtSecurity.getZosmfListener()).thenReturn(zosmfListener);
            when(zosmfListener.isZosmfReady()).thenReturn(true);

            assertTrue(service.overview().authenticationReady());
        }

        @Test
        void whenZosmfIsNotReady_thenAuthenticationIsNotReady() {
            when(jwtSecurity.getZosmfListener()).thenReturn(zosmfListener);
            when(zosmfListener.isZosmfReady()).thenReturn(false);

            assertFalse(service.overview().authenticationReady());
        }

        @Test
        void whenZosmfBecomesReady_thenTheNextOverviewReportsIt() {
            when(jwtSecurity.getZosmfListener()).thenReturn(zosmfListener);
            when(zosmfListener.isZosmfReady()).thenReturn(false, true);

            assertFalse(service.overview().authenticationReady());
            assertTrue(service.overview().authenticationReady());
        }

        @Test
        void whenTheZosmfStateCannotBeRead_thenAuthenticationIsUnknown() {
            when(jwtSecurity.getZosmfListener()).thenReturn(null);

            assertNull(service.overview().authenticationReady());
        }

    }

    @Nested
    class GivenSafIsTheAuthenticationProvider {

        @Test
        void whenZosmfIsNotUsed_thenAuthenticationIsReadyWithoutAskingZosmf() {
            when(providers.isZosfmUsed()).thenReturn(false);
            CatalogOverviewService service = new CatalogOverviewService(discoveryClient, versionService, applicationInfo(), providers, jwtSecurity);

            assertTrue(service.overview().authenticationReady());
            verifyNoInteractions(jwtSecurity);
        }

    }

    @Nested
    class GivenTheProviderConfigurationCannotBeRead {

        @Test
        void whenTheProviderLookupFails_thenAuthenticationIsUnknown() {
            when(providers.isZosfmUsed()).thenThrow(new IllegalStateException("authentication provider is not configured"));
            CatalogOverviewService service = new CatalogOverviewService(discoveryClient, versionService, applicationInfo(), providers, jwtSecurity);

            assertNull(service.overview().authenticationReady());
        }

    }

    @Nested
    class GivenRegisteredInstances {

        private CatalogOverviewService service;

        @BeforeEach
        void setUp() {
            when(providers.isZosfmUsed()).thenReturn(false);
            service = new CatalogOverviewService(discoveryClient, versionService, applicationInfo(), providers, jwtSecurity);
        }

        @Test
        void whenTheAuthenticationServiceHasInstances_thenTheyAreCounted() {
            when(discoveryClient.getInstances(AUTH_SERVICE_ID)).thenReturn(List.of(
                mock(ServiceInstance.class), mock(ServiceInstance.class)));

            assertEquals(2, service.overview().instanceCount());
        }

        @Test
        void whenDiscoveryReturnsNoInstance_thenTheCountIsZero() {
            when(discoveryClient.getInstances(AUTH_SERVICE_ID)).thenReturn(List.of());

            assertEquals(0, service.overview().instanceCount());
        }

        @Test
        void whenDiscoveryReturnsNoList_thenTheCountIsZero() {
            when(discoveryClient.getInstances(AUTH_SERVICE_ID)).thenReturn(null);

            assertEquals(0, service.overview().instanceCount());
        }

        @Test
        void whenTheDiscoveryLookupFails_thenTheCountIsUnknown() {
            when(discoveryClient.getInstances(AUTH_SERVICE_ID)).thenThrow(new IllegalStateException("discovery is not available"));

            assertNull(service.overview().instanceCount());
        }

    }

    @Nested
    class GivenTheBuildInformation {

        @Test
        void whenTheApiMlVersionIsKnown_thenVersionAndBuildAreReported() {
            CatalogOverviewService service = serviceWith(new VersionInfo(null, new VersionInfoDetails("3.5.2", "427", "abc")));

            assertEquals(new CatalogOverview.BuildInfo("3.5.2", "427"), service.overview().apiMl());
        }

        @Test
        void whenTheApiMlVersionIsUnknown_thenApiMlIsUnknown() {
            CatalogOverviewService service = serviceWith(new VersionInfo(null, new VersionInfoDetails("unknown", "000", "abc")));

            assertNull(service.overview().apiMl());
        }

        @Test
        void whenTheApiMlVersionIsBlank_thenApiMlIsUnknown() {
            CatalogOverviewService service = serviceWith(new VersionInfo(null, new VersionInfoDetails(" ", "427", "abc")));

            assertNull(service.overview().apiMl());
        }

        @Test
        void whenThereIsNoApiMlVersionInfo_thenApiMlIsUnknown() {
            CatalogOverviewService service = serviceWith(new VersionInfo(null, null));

            assertNull(service.overview().apiMl());
        }

        @Test
        void whenTheBuildNumberIsMissing_thenTheVersionIsKeptWithoutABuild() {
            CatalogOverviewService service = serviceWith(new VersionInfo(null, new VersionInfoDetails("3.5.2", "", "abc")));

            assertEquals(new CatalogOverview.BuildInfo("3.5.2", null), service.overview().apiMl());
        }

        @Test
        void whenTheZoweVersionIsKnown_thenItIsReported() {
            VersionInfo versionInfo = new VersionInfo(
                new VersionInfoDetails("2.0.0", "500", "def"),
                new VersionInfoDetails("3.5.2", "427", "abc")
            );
            CatalogOverviewService service = serviceWith(versionInfo);

            assertEquals(new CatalogOverview.BuildInfo("2.0.0", "500"), service.overview().zowe());
        }

        @Test
        void whenTheZoweVersionIsNotAvailable_thenZoweIsUnknown() {
            CatalogOverviewService service = serviceWith(new VersionInfo(null, new VersionInfoDetails("3.5.2", "427", "abc")));

            assertNull(service.overview().zowe());
        }

        @Test
        void whenTheZoweVersionIsUnknown_thenZoweIsUnknown() {
            VersionInfo versionInfo = new VersionInfo(
                new VersionInfoDetails("Unknown", "null", "Unknown"),
                new VersionInfoDetails("3.5.2", "427", "abc")
            );
            CatalogOverviewService service = serviceWith(versionInfo);

            assertNull(service.overview().zowe());
        }

        @Test
        void whenNoVersionInformationIsAvailable_thenNeitherVersionIsReported() {
            CatalogOverviewService service = serviceWith(null);

            CatalogOverview overview = service.overview();
            assertNull(overview.apiMl());
            assertNull(overview.zowe());
        }

    }

    private CatalogOverviewService serviceWith(VersionInfo versionInfo) {
        when(versionService.getVersion()).thenReturn(versionInfo);
        return new CatalogOverviewService(discoveryClient, versionService, applicationInfo(), providers, jwtSecurity);
    }

    private static ApplicationInfo applicationInfo() {
        return ApplicationInfo.builder().authServiceId(AUTH_SERVICE_ID).build();
    }

}
