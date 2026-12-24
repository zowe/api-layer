/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.config;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Certificate verification, discovery credentials, certificate URL and security setting
 * derivations.
 *
 * <p>Reference lines: {@code scripts/apiml-common-scripts.sh:94-119,156-158} and
 * {@code apiml-package/src/main/resources/bin/start.sh:510,513,532-587}
 * at commit 861094c17.</p>
 */
final class ZoweYamlSecurityDerivation {

    private static final String FALSE = "false";

    private final ZoweYamlDerivationContext context;

    ZoweYamlSecurityDerivation(ZoweYamlDerivationContext context) {
        this.context = context;
    }

    Map<String, Object> derive() {
        Map<String, Object> properties = new LinkedHashMap<>();
        deriveSslAndDiscovery(properties);
        deriveAuthorization(properties);
        deriveOidcAndPersonalAccessToken(properties);
        deriveSafAndMapper(properties);
        return properties;
    }

    private void deriveSslAndDiscovery(Map<String, Object> properties) {
        // apiml-common-scripts.sh:94-105
        String verifyConfig = ZoweYamlDerivationContext
            .firstNonEmpty(context.zowe("verifyCertificates"), "STRICT")
            .toUpperCase(Locale.ROOT);
        String verify = "DISABLED".equals(verifyConfig) ? FALSE : "true";
        String nonStrict = "NONSTRICT".equals(verifyConfig) ? "true" : FALSE;

        // apiml-common-scripts.sh:113-119
        String userId = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_discovery_userid"),
            context.discovery("apiml_discovery_userid"));
        String password = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_discovery_password"),
            context.discovery("apiml_discovery_password"));
        if (FALSE.equals(verify)) {
            userId = ZoweYamlDerivationContext.firstNonEmpty(userId, "eureka");
            password = ZoweYamlDerivationContext.firstNonEmpty(password, "password");
        }

        // apiml-common-scripts.sh:156-158
        String certificatesUrls = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_x509_certificatesUrl"),
            context.gateway("apiml_security_x509_certificatesUrl"),
            context.internalProtocol() + "://" + context.hostname() + ":" + context.gatewayPort()
                + "/gateway/certificates");
        certificatesUrls = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_x509_certificatesUrls"),
            context.gateway("apiml_security_x509_certificatesUrls"),
            certificatesUrls);

        properties.put("apiml.security.ssl.verifySslCertificatesOfServices", verify); // start.sh:573
        properties.put("apiml.security.ssl.nonStrictVerifySslCertificatesOfServices", nonStrict); // start.sh:572
        properties.put("apiml.discovery.userid", ZoweYamlDerivationContext.orEmpty(userId)); // start.sh:513
        properties.put("apiml.discovery.password", ZoweYamlDerivationContext.orEmpty(password)); // start.sh:510
        properties.put("apiml.security.x509.certificatesUrls", certificatesUrls); // start.sh:576
    }

    private void deriveAuthorization(Map<String, Object> properties) {
        // start.sh:532-550,574
        properties.put("apiml.security.allowTokenRefresh", configOrDefault("apiml_security_allowtokenrefresh", FALSE));
        properties.put("apiml.security.auth.jwt.customAuthHeader",
            configOrDefault("apiml_security_auth_jwt_customAuthHeader", ""));
        properties.put("apiml.security.auth.passticket.customAuthHeader",
            configOrDefault("apiml_security_auth_passticket_customAuthHeader", ""));
        properties.put("apiml.security.auth.passticket.customUserHeader",
            configOrDefault("apiml_security_auth_passticket_customUserHeader", ""));
        properties.put("apiml.security.auth.provider", configOrDefault("apiml_security_auth_provider", "zosmf"));
        properties.put("apiml.security.auth.zosmf.jwtAutoconfiguration",
            configOrDefault("apiml_security_auth_zosmf_jwtAutoconfiguration", "jwt"));
        properties.put("apiml.security.auth.zosmf.serviceId",
            configOrDefault("apiml_security_auth_zosmf_serviceId", "ibmzosmf"));
        properties.put("apiml.security.authorization.endpoint.enabled",
            configOrDefault("apiml_security_authorization_endpoint_enabled", FALSE));
        properties.put("apiml.security.authorization.provider",
            configOrDefault("apiml_security_authorization_provider", "native"));
        properties.put("apiml.security.authorization.resourceClass",
            configOrDefault("apiml_security_authorization_resourceClass", "ZOWE"));
        properties.put("apiml.security.authorization.resourceNamePrefix",
            configOrDefault("apiml_security_authorization_resourceNamePrefix", "APIML."));
        properties.put("apiml.security.domains.allowAnyApiDocUrl",
            ZoweYamlDerivationContext.firstNonEmpty(
                context.configs("apiml_security_domains_allowAnyApiDocUrl"),
                context.apiCatalog("apiml_security_domains_allowAnyApiDocUrl"),
                FALSE));
        properties.put("apiml.security.domains.onlyWarn", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_domains_onlyWarn"),
            context.discovery("apiml_security_domains_onlyWarn"),
            FALSE));
        properties.put("apiml.security.domains.portValidationDisabled", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_domains_portValidationDisabled"),
            context.discovery("apiml_security_domains_portValidationDisabled"),
            FALSE));
        properties.put("apiml.security.enableStrictUrlValidation",
            configOrDefault("apiml_security_enableStrictUrlValidation", "true"));
        properties.put("apiml.security.jwtInitializerTimeout",
            configOrDefault("apiml_security_jwtInitializerTimeout", "5"));
        properties.put("apiml.security.jwtVerificationKeyAliases",
            configOrDefault("apiml_security_jwtVerificationKeyAliases", ""));
        properties.put("apiml.security.useInternalMapper",
            configOrDefault("apiml_security_useInternalMapper", "true"));
        properties.put("apiml.service.forwardClientCertEnabled",
            configOrDefault("apiml_security_x509_enabled", FALSE)); // start.sh:587
    }

    private void deriveOidcAndPersonalAccessToken(Map<String, Object> properties) {
        // start.sh:551-567
        properties.put("apiml.security.oidc.enabled", configOrDefault("apiml_security_oidc_enabled", FALSE));
        properties.put("apiml.security.oidc.identityMapperUser", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_oidc_identityMapperUser"),
            context.gateway("apiml_security_oidc_identityMapperUser"),
            context.zowe("setup_security_users_zowe"),
            "ZWESVUSR"));
        properties.put("apiml.security.oidc.jwks.refreshInternalHours",
            configOrDefault("apiml_security_oidc_jwks_refreshInternalHours", "1"));
        properties.put("apiml.security.oidc.jwks.uri", configOrDefault("apiml_security_oidc_jwks_uri", ""));
        properties.put("apiml.security.oidc.registry", configOrDefault("apiml_security_oidc_registry", ""));
        properties.put("apiml.security.oidc.userIdField", configOrDefault("apiml_security_oidc_userIdField", "sub"));
        properties.put("apiml.security.oidc.userInfo.uri", configOrDefault("apiml_security_oidc_userInfo_uri", ""));
        properties.put("apiml.security.oidc.validationType",
            configOrDefault("apiml_security_oidc_validationType", "JWK"));
        properties.put("apiml.security.personalAccessToken.enabled",
            configOrDefault("apiml_security_personalAccessToken_enabled", FALSE));
        properties.put("apiml.security.personalAccessToken.maxScopes",
            configOrDefault("apiml_security_personalAccessToken_maxScopes", "64"));
        properties.put("apiml.security.personalAccessToken.cutoverDate",
            configOrDefault("apiml_security_personalAccessToken_cutoverDate", ""));
        properties.put("apiml.security.personalAccessToken.cutoverSkewAllowanceSeconds",
            configOrDefault("apiml_security_personalAccessToken_cutoverSkewAllowanceSeconds", "300"));
        properties.put("apiml.security.personalAccessToken.revocationLookupBatchKeys",
            configOrDefault("apiml_security_personalAccessToken_revocationLookupBatchKeys", "66"));
        properties.put("apiml.security.personalAccessToken.revokeRuleSkewAllowanceMillis",
            configOrDefault("apiml_security_personalAccessToken_revokeRuleSkewAllowanceMillis", "60000"));
        properties.put("apiml.security.rauditx.oidcSourceUserPaths",
            configOrDefault("apiml_security_rauditx_oidcSourceUserPaths", "sub"));
        properties.put("apiml.security.rauditx.onOidcUserIsMapped",
            configOrDefault("apiml_security_rauditx_onOidcUserIsMapped", FALSE));
    }

    private void deriveSafAndMapper(Map<String, Object> properties) {
        // start.sh:568,571,575,577,579-580
        properties.put("apiml.security.saf.provider", configOrDefault("apiml_security_saf_provider", "rest"));
        properties.put("apiml.security.secFetch.enabled", configOrDefault("apiml_security_secFetch_enabled", "true"));
        properties.put("apiml.security.x509.acceptForwardedCert",
            configOrDefault("apiml_security_x509_acceptForwardedCert", FALSE));
        properties.put("apiml.security.x509.enabled", configOrDefault("apiml_security_x509_enabled", FALSE));
        properties.put("apiml.security.x509.externalMapperUser", ZoweYamlDerivationContext.firstNonEmpty(
            context.configs("apiml_security_x509_externalMapperUser"),
            context.gateway("apiml_security_x509_externalMapperUser"),
            context.zowe("setup_security_users_zowe"),
            "ZWESVUSR"));
        properties.put("apiml.security.x509.registry.allowedUsers",
            configOrDefault("apiml_security_x509_registry_allowedUsers", ""));
    }

    private String configOrDefault(String configKey, String defaultValue) {
        String value = ZoweYamlDerivationContext.firstNonEmpty(
            context.configs(configKey), context.gateway(configKey));
        return value == null ? defaultValue : value;
    }

}
