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

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.stereotype.Service;
import org.zowe.apiml.constants.EurekaMetadataDefinition;
import org.zowe.apiml.exception.MetadataValidationException;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.product.eureka.DomainAllowListMetadataException;
import org.zowe.apiml.product.logging.annotations.InjectApimlLogger;
import org.zowe.apiml.registry.model.DiscoveryMetadata;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.zowe.apiml.constants.ApimlConstants.DEFAULT_ALLOWED_DOMAINS;

@Service
@Slf4j
public class MetadataFilterService implements InitializingBean {

    private static final String INSTANCE_HOSTNAME = "Instance Hostname";
    private static final String ZWE_ONLY_WARN_ON_URL_NOT_ALLOWED = "ZWE_ONLY_WARN_ON_URL_NOT_ALLOWED";
    private static final String ZWE_DISABLE_PORT_VALIDATION = "ZWE_DISABLE_PORT_VALIDATION";

    private static final String HTTPS = "https://";
    private static final String HTTP = "http://";

    // map k: metadata key, v: whether to validate port or not
    private static final Map<String, Boolean> METADATA_URL_KEYS_TO_VERIFY = Map.of(
        "swaggerUrl", true,
        "graphqlUrl", true,
        "documentationUrl", false,
        "externalUrl", true
    );

    @Value("${apiml.security.allowedDomains:${apiml.service.hostname:localhost}}")
    private String allowedDomains;

    @Value("${server.attlsClient.enabled:false}")
    private boolean isClientAttlsEnabled;

    @Value("${apiml.security.domains.onlyWarn:false}")
    private boolean onlyWarnProp;

    @Value("${apiml.security.domains.portValidationDisabled:false}")
    private boolean disablePortValidationProp;

    private boolean onlyWarn = false;
    private boolean disablePortValidation = false;

    @InjectApimlLogger
    private final ApimlLogger apimlLogger = ApimlLogger.empty();

    private Set<String> allowedDomainsSet;

    @Override
    public void afterPropertiesSet() {
        allowedDomainsSet = sanitizeAllowedDomains();
        onlyWarn = Optional.ofNullable(System.getenv(ZWE_ONLY_WARN_ON_URL_NOT_ALLOWED)).map(Boolean::parseBoolean).orElse(false) || onlyWarnProp;
        disablePortValidation = Optional.ofNullable(System.getenv(ZWE_DISABLE_PORT_VALIDATION)).map(Boolean::parseBoolean).orElse(false) || disablePortValidationProp;

        log.info("Allowed domains: {}", allowedDomains);

        if (onlyWarn) {
            log.info("Only warning on URL not allowed is enabled");
        }
        if (disablePortValidation) {
            log.info("Port validation in domain allow list is disabled");
        }
    }

    private Set<String> sanitizeAllowedDomains() {
        var set = Stream.concat(Arrays.stream(allowedDomains.split(",")).map(String::trim), Arrays.stream(DEFAULT_ALLOWED_DOMAINS)).map(String::toLowerCase).collect(Collectors.toSet());
        Set<String> resultSet = new HashSet<>();
        set.forEach(domain -> {
            if (Strings.CI.startsWithAny(domain, HTTP, HTTPS)) {
                var replacement = domain.replace(HTTP, "").replace(HTTPS, "");
                log.warn("Allowed domains list must not include schemes, entry {} replaced with {}", domain, replacement);
                resultSet.add(replacement);
            } else if (Strings.CI.endsWith(domain, ":")) {
                log.warn("Entry {} is not properly formed. It will be ignored", domain);
            } else {
                resultSet.add(domain);
            }
        });
        return resultSet;
    }

    private boolean validateMetadataEntry(String key, String value, MetadataValidator validator) {
        if (!key.startsWith(EurekaMetadataDefinition.API_INFO)) {
            return true;
        }
        var segments = key.split("\\.", -1);   // -1 keeps the empty trailing segment
        if (segments.length < 4) {
            return true;
        }

        var segmentKey = segments[3];

        return METADATA_URL_KEYS_TO_VERIFY.entrySet().stream()
            .filter(e -> e.getKey().equals(segmentKey))
            .findFirst()
            .map(entry -> validator.validateEntry(key, value, entry.getValue()))
            .orElse(true);
    }

    private boolean verifyCorsAllowedOrigins(String allowedOrigins, MetadataValidator validator) {
        var urls = Arrays.stream(allowedOrigins.split(",")).map(String::trim).toList();
        var result = new AtomicBoolean(true);

        if ("*".equals(allowedOrigins)) {
            apimlLogger.log("org.zowe.apiml.common.patternNotRecommendedInCorsAllowedOrigins");
        } else {
            urls.forEach(url -> {
                if (!validator.validateEntry("API ML CORS Allowed Origin", url, false)) {
                    result.set(false);
                }
            });
        }

        return result.get();
    }

    /**
     * The subset of a registration this service actually inspects.
     * <p>
     * Introduced so the allow-list check is not tied to {@code com.netflix.appinfo.InstanceInfo}. The replacement
     * registry applies the same check as a registration interceptor, and both models can populate this.
     *
     * @param instanceId           used only for log and error messages
     * @param ipAddr               may be replaced by the resolved host address if it is not allowed
     * @param hostName             checked against the allow list
     * @param port                 checked against the allowed port when port validation is on
     * @param homePageUrl          checked against the allow list
     * @param healthCheckUrl       checked against the allow list
     * @param statusPageUrl        checked against the allow list
     * @param secureHealthCheckUrl checked against the allow list
     * @param metadata             every entry is checked; {@code apiml.corsAllowedOrigins} additionally
     */
    public record Candidate(
        String instanceId,
        String ipAddr,
        String hostName,
        int port,
        String homePageUrl,
        String healthCheckUrl,
        String statusPageUrl,
        String secureHealthCheckUrl,
        Map<String, String> metadata
    ) {

        /**
         * Builds a candidate from an instance discovered through Spring Cloud.
         * <p>
         * The home page URL is carried in {@link DiscoveryMetadata#HOME_PAGE_URL} by the registry adapters and is
         * re-validated from there. Spring's {@code ServiceInstance} has nowhere to put the health-check and
         * status-page URLs, nor the IP address, so those are left unset - {@code validateEntry} treats a blank
         * value as allowed. That is not a hole: an instance's own fields are checked when it registers, by the
         * allow-list interceptor in the Discovery Service. What a consumer needs re-checked here is the
         * <em>metadata</em> - swaggerUrl, graphqlUrl, documentationUrl, externalUrl - because that is what it is
         * about to dereference, and those are all present.
         */
        public static Candidate of(ServiceInstance instance) {
            var metadata = instance.getMetadata() == null ? Map.<String, String>of() : instance.getMetadata();
            return new Candidate(
                instance.getInstanceId(),
                null,
                instance.getHost(),
                instance.getPort(),
                metadata.get(DiscoveryMetadata.HOME_PAGE_URL),
                null,
                null,
                null,
                metadata
            );
        }

    }

    /**
     * Applies the domain allow list.
     *
     * @return the IP address the registration should use - the supplied one when it is allowed, otherwise the
     *         address resolved from the hostname. A disallowed IP address is corrected rather than rejected,
     *         which is long-standing behaviour: services behind NAT report an address the registry cannot verify.
     * @throws DomainAllowListMetadataException when something is not allowed and {@code onlyWarn} is off
     */
    @SuppressWarnings("java:S3776")
    public String verifyAllowedDomains(Candidate candidate) throws MetadataValidationException {
        var result = new AtomicBoolean(true);
        var instanceId = candidate.instanceId();
        var ipAddr = candidate.ipAddr();

        var validator = MetadataValidator.builder()
            .allowedDomainsSet(allowedDomainsSet)
            .apimlLogger(apimlLogger)
            .instanceId(instanceId)
            .isClientAttlsEnabled(isClientAttlsEnabled)
            .disablePortValidation(disablePortValidation)
            .build();

        if (!validator.validateEntry("IP Address", ipAddr, false)) {
            log.debug("IP address {} is not allowed. It is removed from the registration data.", ipAddr);
            ipAddr = IPAddressUtil.getIpAddress(candidate.hostName());
        }

        var hostWithPort = candidate.hostName() + ":" + candidate.port();
        if (!validator.validateEntry(INSTANCE_HOSTNAME, hostWithPort, true)) {
            result.set(false);
        }
        if (!validator.validateEntry("Home Page URL", candidate.homePageUrl(), true)) {
            result.set(false);
        }
        if (!validator.validateEntry("HealthCheck URL", candidate.healthCheckUrl(), true)) {
            result.set(false);
        }
        if (!validator.validateEntry("Status Page URL", candidate.statusPageUrl(), true)) {
            result.set(false);
        }
        if (!validator.validateEntry("Secure Health Check URL", candidate.secureHealthCheckUrl(), true)) {
            result.set(false);
        }

        var metadata = candidate.metadata() == null ? Map.<String, String>of() : candidate.metadata();
        if (metadata.containsKey("apiml.corsAllowedOrigins")) {
            var corsVerificationResult = verifyCorsAllowedOrigins(metadata.get("apiml.corsAllowedOrigins"), validator);
            if (!corsVerificationResult) {
                result.set(false);
            }
        }

        for (Map.Entry<String, String> entry : metadata.entrySet()) {
            var metadataVerificationResult = validateMetadataEntry(entry.getKey(), entry.getValue(), validator);
            if (!metadataVerificationResult) {
                result.set(false);
            }
        }

        if (!result.get() && !onlyWarn) {
            throw new DomainAllowListMetadataException("URLs not allowed found for instance " + instanceId);
        }

        return ipAddr;
    }

}
