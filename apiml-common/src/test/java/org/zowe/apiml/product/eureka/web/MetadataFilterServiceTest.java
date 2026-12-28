/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.eureka.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.exception.MetadataValidationException;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.eureka.DomainAllowListMetadataException;
import org.zowe.apiml.registry.model.DiscoveryMetadata;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class MetadataFilterServiceTest {

    @Mock
    private ApimlLogger apimlLogger;

    private MetadataFilterService metadataFilterService;

    /** The registration under test. */
    private String candidateIpAddr;
    private String candidateHostName = "localhost";
    private int candidatePort = 8080;
    private String candidateHomePageUrl;
    private String candidateHealthCheckUrl;
    private String candidateStatusPageUrl;
    private String candidateSecureHealthCheckUrl;

    @BeforeEach
    void setUp() {
        metadataFilterService = new MetadataFilterService();
        ReflectionTestUtils.setField(metadataFilterService, "apimlLogger", apimlLogger);
    }

    /**
     * These cases used to be written against Netflix {@code InstanceInfo} objects. The service takes a
     * {@link MetadataFilterService.Candidate} - plain fields, no framework - so they call it directly.
     */
    private MetadataFilterService.Candidate candidate() {
        return candidate(Map.of());
    }

    private MetadataFilterService.Candidate candidate(Map<String, String> metadata) {
        return new MetadataFilterService.Candidate(
            "test-instance", candidateIpAddr, candidateHostName, candidatePort, candidateHomePageUrl,
            candidateHealthCheckUrl, candidateStatusPageUrl, candidateSecureHealthCheckUrl, metadata);
    }

    @ParameterizedTest
    @CsvSource({"localhost,10010", "localhost,10011", "127.0.0.1,10010"})
    void givenNoAllowedDomainsConfigured_thenRejectServicePort(String hostname, int port) {
        var runner = new ApplicationContextRunner().withBean(MetadataFilterService.class);
        if (!"localhost".equals(hostname)) {
            runner = runner.withPropertyValues("apiml.service.hostname=" + hostname);
        }
        var info = localInstance(hostname, port);

        runner.run(context -> assertThrows(DomainAllowListMetadataException.class,
            () -> context.getBean(MetadataFilterService.class).verifyAllowedDomains(info)));
    }

    @ParameterizedTest
    @CsvSource({"10010,true", "10011,false"})
    void givenExplicitAllowedPort_thenEnforcePortRestriction(int port, boolean allowed) {
        var info = localInstance("localhost", port);
        new ApplicationContextRunner()
            .withBean(MetadataFilterService.class)
            .withPropertyValues("apiml.security.allowedDomains=localhost:10010")
            .run(context -> {
                var filter = context.getBean(MetadataFilterService.class);
                if (allowed) {
                    assertDoesNotThrow(() -> filter.verifyAllowedDomains(info));
                } else {
                    assertThrows(DomainAllowListMetadataException.class,
                        () -> filter.verifyAllowedDomains(info));
                }
            });
    }

    private static MetadataFilterService.Candidate localInstance(String hostname, int port) {
        return new MetadataFilterService.Candidate(
            hostname + ":gateway:" + port, null, hostname, port,
            "https://" + hostname + ":" + port + "/", null, null, null, Map.of());
    }

    @Test
    void candidateOfRevalidatesTheAdvertisedHomePageUrl() {
        ReflectionTestUtils.setField(metadataFilterService, "allowedDomains", "localhost:*");
        metadataFilterService.afterPropertiesSet();

        var allowed = MetadataFilterService.Candidate.of(
            new DefaultServiceInstance("id", "svc", "localhost", 8080, true,
                Map.of(DiscoveryMetadata.HOME_PAGE_URL, "https://localhost:8080/svc/")));
        assertDoesNotThrow(() -> metadataFilterService.verifyAllowedDomains(allowed));

        var disallowed = MetadataFilterService.Candidate.of(
            new DefaultServiceInstance("id", "svc", "localhost", 8080, true,
                Map.of(DiscoveryMetadata.HOME_PAGE_URL, "https://elsewhere.example/svc/")));
        assertThrows(DomainAllowListMetadataException.class,
            () -> metadataFilterService.verifyAllowedDomains(disallowed));
    }

    @Test
    @DisplayName("a candidate without metadata is validated on its fields alone")
    void candidateWithNullMetadataIsAccepted() {
        ReflectionTestUtils.setField(metadataFilterService, "allowedDomains", "localhost:*");
        metadataFilterService.afterPropertiesSet();
        var candidate = new MetadataFilterService.Candidate(
            "test-instance", null, "localhost", 8080, "https://localhost:8080/", null, null, null, null);

        assertDoesNotThrow(() -> metadataFilterService.verifyAllowedDomains(candidate));
    }

    @Test
    @DisplayName("Candidate.of tolerates a Spring instance without metadata")
    void candidateOfInstanceWithoutMetadata() {
        ReflectionTestUtils.setField(metadataFilterService, "allowedDomains", "localhost:*");
        metadataFilterService.afterPropertiesSet();
        var instance = org.mockito.Mockito.mock(org.springframework.cloud.client.ServiceInstance.class);
        org.mockito.Mockito.when(instance.getInstanceId()).thenReturn("id");
        org.mockito.Mockito.when(instance.getHost()).thenReturn("localhost");
        org.mockito.Mockito.when(instance.getPort()).thenReturn(8080);
        org.mockito.Mockito.when(instance.getMetadata()).thenReturn(null);

        var candidate = MetadataFilterService.Candidate.of(instance);

        assertDoesNotThrow(() -> metadataFilterService.verifyAllowedDomains(candidate));
    }

    @Test
    @DisplayName("allowed domain entries carrying a scheme are normalised and malformed entries are dropped")
    void schemeEntriesAreNormalisedAndMalformedAreDropped() {
        ReflectionTestUtils.setField(metadataFilterService, "allowedDomains",
            "https://allowed.example:*, broken:");
        metadataFilterService.afterPropertiesSet();

        var allowed = new MetadataFilterService.Candidate(
            "id", "127.0.0.1", "allowed.example", 8080, null, null, null, null, Map.of());
        assertDoesNotThrow(() -> metadataFilterService.verifyAllowedDomains(allowed));

        var dropped = new MetadataFilterService.Candidate(
            "id", "127.0.0.1", "broken", 8080, null, null, null, null, Map.of());
        assertThrows(DomainAllowListMetadataException.class,
            () -> metadataFilterService.verifyAllowedDomains(dropped));
    }

    @Test
    @DisplayName("with only-warn enabled a disallowed registration is accepted and its IP corrected")
    void onlyWarnModeDoesNotReject() {
        ReflectionTestUtils.setField(metadataFilterService, "allowedDomains", "localhost:*");
        ReflectionTestUtils.setField(metadataFilterService, "onlyWarnProp", true);
        metadataFilterService.afterPropertiesSet();
        var candidate = new MetadataFilterService.Candidate(
            "id", "127.0.0.1", "elsewhere.example", 8080, null, null, null, null, Map.of());

        assertEquals("127.0.0.1", metadataFilterService.verifyAllowedDomains(candidate));
    }

    @Nested
    class GivenAllowedDomains {

        @BeforeEach
        void setUp() {
            ReflectionTestUtils.setField(metadataFilterService, "allowedDomains", "localhost:*, *.zowe.org:*");
            metadataFilterService.afterPropertiesSet();
            var allowedDomainsSet = ReflectionTestUtils.getField(metadataFilterService, "allowedDomainsSet");
            assertEquals(Set.of("localhost:*", "*.zowe.org:*", "www.ibm.com", "zowe.github.io", "www.zowe.org", "techdocs.broadcom.com"), allowedDomainsSet);
        }

        @ParameterizedTest(name = "Key: {0}, Value: {1} -> Allowed: {2}")
        @CsvSource({
            "apiml.apiInfo.api-v1.externalUrl, https://localhost:8080, true, ''",
            "apiml.apiInfo.api-v1.externalUrl, https://example.com:8080, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.swaggerUrl, https://example.com:8080, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.swaggerUrl, https://sub.zowe.org:8080, true, ''",
            "apiml.apiInfo.api-v1.graphqlUrl, https://sub.zowe.org:8080, true, ''",
            "apiml.apiInfo.api-v1.documentationUrl, https://invalid.org:8080, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.customKey, https://invalid.org:8080, true, ''",
            "apiml.apiInfo.api-v1.documentationUrl, invalid-url, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.externalUrl, HTTPS://LOCALHOST:8080, true, ''",
            "apiml.apiInfo.api-v1.externalUrl, HTTPS://INVALID.ORG:8080, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.externalUrl, httpsBlah://localhost:8080, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.externalUrl, http://localhost:8080, false, org.zowe.apiml.common.schemeNotAllowed",
            "apiml.apiInfo.api-v1.externalUrl, https://invalid.org:8080null, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.externalUrl, https://localhost:8080null, true, ''",
            "apiml.apiInfo.api-v1.swaggerUrl.anothersegment, https://localhost:8080, true, ''",
            "apiml.apiInfo.api-v1.swaggerUrl.anothersegment, https://example.com:8080, false, org.zowe.apiml.common.urlNotAllowed",
            "apiml.apiInfo.api-v1.swaggerUrl.anothersegment.yetanother, https://localhost:8080, true, ''",
            "apiml.apiInfo.api-v1.swaggerUrl.anothersegment.yetanother, https://example.com:8080, false, org.zowe.apiml.common.urlNotAllowed",
        })
        void shouldVerifyMetadataKeysAndDomains(String metadataKey, String metadataValue, boolean isAllowed, String expectedLogKey) {
            Map<String, String> metadata = new HashMap<>();
            metadata.put(metadataKey, metadataValue);

            var instance = candidate(metadata);
            if (isAllowed) {
                metadataFilterService.verifyAllowedDomains(instance);
                verify(apimlLogger, never()).log(anyString(), eq(metadataKey), eq(metadataValue), anyString());
            } else {
                assertThrows(MetadataValidationException.class, () -> metadataFilterService.verifyAllowedDomains(instance));
                verify(apimlLogger).log(eq(expectedLogKey), eq(metadataKey), eq(metadataValue), anyString());
            }
        }

        @ParameterizedTest(name = "Value: {0} -> Allowed: {1}")
        @CsvSource({
            "https://localhost, 8080, true",
            "https://example.com, 8080, false",
            "https://sub.zowe.org, 8080, true",
            "https://invalid.org, 8080, false",
            "invalid-url, 0, false",
            "HTTPS://LOCALHOST, 8080, true",
            "HTTPS://INVALID.ORG, 8080, false"
        })
        void shouldVerifyHostname(String hostname, int port, boolean isAllowed) {
            Map<String, String> metadata = new HashMap<>();
            candidateHostName = hostname;
            candidatePort = port;

            var instance = candidate(metadata);

            if (isAllowed) {
                metadataFilterService.verifyAllowedDomains(instance);
                verify(apimlLogger, never()).log(eq("org.zowe.apiml.common.urlNotAllowed"), eq("Instance Hostname"), eq(hostname + ":" + port), anyString());
            } else {
                assertThrows(MetadataValidationException.class, () -> metadataFilterService.verifyAllowedDomains(instance));
                verify(apimlLogger).log(eq("org.zowe.apiml.common.urlNotAllowed"), eq("Instance Hostname"), eq(hostname + ":" + port), anyString());
            }
        }

        @Nested
        class OnCors {

            @Test
            void whenUsingWildcard_thenWarningIsLogged() {
                Map<String, String> metadata = new HashMap<>();
                metadata.put("apiml.corsAllowedOrigins", "*");

                metadataFilterService.verifyAllowedDomains(candidate(metadata));

                verify(apimlLogger).log("org.zowe.apiml.common.patternNotRecommendedInCorsAllowedOrigins");
                verify(apimlLogger, never()).log(eq("org.zowe.apiml.common.urlNotAllowed"), anyString(), anyString(), anyString());
            }

            @Test
            void whenUsingSpecificURL_thenNoWarningIsLogged() {
                Map<String, String> metadata = new HashMap<>();
                metadata.put("apiml.corsAllowedOrigins", "https://localhost:3000");

                metadataFilterService.verifyAllowedDomains(candidate(metadata));

                verify(apimlLogger, never()).log("org.zowe.apiml.common.patternNotRecommendedInCorsAllowedOrigins");
                verify(apimlLogger, never()).log(eq("org.zowe.apiml.common.urlNotAllowed"), anyString(), anyString(), anyString());
            }

            @Test
            void whenUsingInvalidURL_thenExceptionIsThrownAndLogged() {
                Map<String, String> metadata = new HashMap<>();
                metadata.put("apiml.corsAllowedOrigins", "https://invalid.org:3000");

                var instance = candidate(metadata);
                assertThrows(MetadataValidationException.class, () -> metadataFilterService.verifyAllowedDomains(instance));

                verify(apimlLogger).log("org.zowe.apiml.common.urlNotAllowed", "API ML CORS Allowed Origin", "https://invalid.org:3000", "test-instance");
            }

            @Test
            void whenUsingHttpCorsWithoutAttls_thenSchemeNotAllowedIsLogged() {
                ReflectionTestUtils.setField(metadataFilterService, "isClientAttlsEnabled", false);
                Map<String, String> metadata = new HashMap<>();
                metadata.put("apiml.corsAllowedOrigins", "http://localhost:3000");

                var instance = candidate(metadata);
                assertThrows(MetadataValidationException.class, () -> metadataFilterService.verifyAllowedDomains(instance));

                verify(apimlLogger).log("org.zowe.apiml.common.schemeNotAllowed", "API ML CORS Allowed Origin", "http://localhost:3000", "test-instance");
            }

        }

        @Nested
        class OnSchemeValidation {

            @Test
            void whenHttpAndAttlsDisabled_thenSchemeNotAllowedLoggedAndExceptionThrown() {
                ReflectionTestUtils.setField(metadataFilterService, "isClientAttlsEnabled", false);
                candidateHomePageUrl = "http://localhost:8080";

                var instance = candidate();
                assertThrows(MetadataValidationException.class, () -> metadataFilterService.verifyAllowedDomains(instance));

                verify(apimlLogger).log("org.zowe.apiml.common.schemeNotAllowed", "Home Page URL", "http://localhost:8080", "test-instance");
            }

            @Test
            void whenHttpAndAttlsEnabled_thenAllowed() {
                ReflectionTestUtils.setField(metadataFilterService, "isClientAttlsEnabled", true);
                candidateHomePageUrl = "http://localhost:8080";
                candidatePort = 8080;

                metadataFilterService.verifyAllowedDomains(candidate());

                verify(apimlLogger, never()).log(eq("org.zowe.apiml.common.schemeNotAllowed"), anyString(), anyString(), anyString());
            }

            @Test
            void whenHttpsAndAttlsDisabled_thenAllowed() {
                ReflectionTestUtils.setField(metadataFilterService, "isClientAttlsEnabled", false);
                candidateHomePageUrl = "https://localhost:8080";

                metadataFilterService.verifyAllowedDomains(candidate());

                verify(apimlLogger, never()).log(eq("org.zowe.apiml.common.schemeNotAllowed"), anyString(), anyString(), anyString());
            }

        }

        @Nested
        class IpAddress {

            @ParameterizedTest(name = "Value: {0} -> Allowed: {1}")
            @CsvSource({
                "127.0.0.1,true",
                "1.0.1.0,false"
            })
            void givenIpAddress_whenOnboarding_thenVerify(String ipAddress, boolean isAllowed) {
                var candidate = new MetadataFilterService.Candidate(
                    "test", ipAddress, "localhost", 8080, null, null, null, null, Map.of());

                var result = metadataFilterService.verifyAllowedDomains(candidate);
                if (isAllowed) {
                    verify(apimlLogger, never()).log(eq("org.zowe.apiml.common.urlNotAllowed"), eq("IP Address"), eq(ipAddress), anyString());
                } else {
                    verify(apimlLogger).log(eq("org.zowe.apiml.common.urlNotAllowed"), eq("IP Address"), eq(ipAddress), anyString());
                }
                assertEquals("127.0.0.1", result);
            }

            @ParameterizedTest(name = "Given local address {0} when validate then fail")
            @MethodSource("localIpAddresses")
            void givenLocalIpAddress_whenValidate_itIsAccepted(String ipAddress) {
                ReflectionTestUtils.setField(metadataFilterService, "allowedDomains", "non-local:*");
                metadataFilterService.afterPropertiesSet();

                var candidate = new MetadataFilterService.Candidate(
                    "test-instance", ipAddress, "non-local", 8080, null, null, null, null, Map.of());

                metadataFilterService.verifyAllowedDomains(candidate);
                verify(apimlLogger).log(eq("org.zowe.apiml.common.urlNotAllowed"), eq("IP Address"), eq(ipAddress), anyString());
            }

            static Stream<Arguments> localIpAddresses() throws SocketException {
                return NetworkInterface.networkInterfaces()
                    .flatMap(NetworkInterface::inetAddresses)
                    .map(InetAddress::getHostAddress)
                    .map(Arguments::of);
            }

            @Test
            void givenInvalidIpAddress_whenValidate_thenReturnUpdatedInstanceInfo() {
                var candidate = new MetadataFilterService.Candidate(
                    "testNotAllowedIpAddress", "1.2.3.4", "localhost", 8080, null, null, null, null, Map.of());

                var ipAddr = metadataFilterService.verifyAllowedDomains(candidate);
                assertEquals("127.0.0.1", ipAddr);
            }

        }

    }

}
