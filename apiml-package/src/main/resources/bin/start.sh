#!/bin/sh

################################################################################
# This program and the accompanying materials are made available under the terms of the
# Eclipse Public License v2.0 which accompanies this distribution, and is available at
# https://www.eclipse.org/legal/epl-v20.html
#
# SPDX-License-Identifier: EPL-2.0
#
# Copyright IBM Corporation 2021
################################################################################

# Variables read by the launcher, classified (AC 6 of #2296):
#
# Derived by zwe from zowe.yaml:
# - ZWE_haInstance_hostname - derived by zwe from haInstances.<instance>.hostname
# - ZWE_zOSMF_applId - derived by zwe from zOSMF.applId
# - ZWE_zowe_cookieIdentifier - derived by zwe from zowe.cookieIdentifier
# - ZWE_zowe_externalDomains_0 - derived by zwe from zowe.externalDomains[0]
# - ZWE_zowe_externalPort - derived by zwe from zowe.externalPort
# - ZWE_zowe_job_prefix - derived by zwe from zowe.job.prefix
# - ZWE_zowe_logDirectory - derived by zwe from zowe.logDirectory
# - ZWE_zowe_network_server_listenAddresses - derived by zwe from zowe.network.server.listenAddresses
# - ZWE_zowe_runtimeDirectory - derived by zwe from zowe.runtimeDirectory
# - ZWE_zowe_setup_security_users_zowe - derived by zwe from zowe.setup.security.users.zowe
# - ZWE_configs_* / ZWE_components_* - derived by zwe from the components.apiml.* keys (ZWE_components_* are
#   deprecated fallbacks from the legacy component namespaces)
# - ZWE_configs_certificate_* / ZWE_zowe_certificate_* - derived by zwe from components.apiml.certificate.*
#   and zowe.certificate.* (shared Zowe component base schema)
# - ZWE_configs_jvm_* - derived by zwe from components.apiml.jvm.* (shared Zowe component base schema)
#
# Internal or computed by the launcher:
# - QUICK_START - internal-computed (scripts/apiml-common-scripts.sh:113-116, z/OS only)
# - SHARED_CLASSES_OPTS - internal-computed (scripts/apiml-common-scripts.sh:115, z/OS only)
# - TMPDIR - internal-computed (standard OS temporary directory, default /tmp)
# - LIBPATH - internal-computed (assembled in scripts/apiml-common-scripts.sh:152-160)
# - LIBRARY_PATH - internal-computed (defaulted in scripts/apiml-common-scripts.sh:60-66)
# - JVM_SECURITY_PROPERTIES_OVERRIDE - internal-computed (switch for jvm.security.override.properties,
#   scripts/apiml-common-scripts.sh:71-78)
# - APIML_SERVICE_PORT - internal-computed (components.apiml.port resolved once, with the deprecated
#   components.gateway.port fallback and the 7554 default, and reused by -Dapiml.service.port and by the
#   default zss endpoint URLs)
#
# Deprecated, with the replacement to use:
# - ZWE_zosmf_applId - deprecated -> zOSMF.applId (ZWE_zOSMF_applId); the wrong-case name is no longer read (#4894)
# - ZWE_components_gateway_* / ZWE_components_discovery_* / ZWE_components_caching_service_* /
#   ZWE_components_api_catalog_* - deprecated -> components.apiml.* (ZWE_configs_*)
# - ZWE_configs_storage_* - deprecated -> components.apiml.apiml.storage.* (ZWE_configs_apiml_storage_*)
# - ZWE_configs_internal_discovery_port / ZWE_components_discovery_port - deprecated ->
#   components.apiml.apiml.internal.discovery.port (ZWE_configs_apiml_internal_discovery_port)
#
# Origin pending SME confirmation (not verifiable in api-layer):
# - ZWE_ALLOWED_DOMAINS - origin pending SME confirmation
# - ZWE_STATIC_DEFINITIONS_DIR - origin pending SME confirmation
# - ZWE_GATEWAY_SHARED_LIBS - origin pending SME confirmation
# - ZWE_DISCOVERY_SHARED_LIBS - origin pending SME confirmation
# - ZWE_DISCOVERY_SERVICES_LIST - origin pending SME confirmation
# - ZWE_GATEWAY_LIBRARY_PATH - origin pending SME confirmation
# - LAUNCH_COMPONENT - origin pending SME confirmation
# - ZWE_java_home - origin pending SME confirmation
# - JAVA_HOME - origin pending SME confirmation
#
# Optional variables:
#
# Precedence: ZWE_configs_* (components.apiml.*) wins, then a deprecated fallback, then the default.
# Deprecated fallbacks are the legacy component namespaces ZWE_components_gateway_* (components.gateway.*),
# ZWE_components_discovery_* (components.discovery.*), ZWE_components_caching_service_*
# (components.caching-service.*), ZWE_components_api_catalog_* (components.api-catalog.*), and the
# pre-schema paths ZWE_configs_storage_* (components.apiml.storage.*, use components.apiml.apiml.storage.*) and
# ZWE_configs_internal_discovery_port (components.apiml.internal.discovery.port, use components.apiml.apiml.internal.discovery.port).
# When a deprecated fallback supplies the value, one WARN line per key is printed to stderr (see
# warn_deprecated_configuration_keys and the table it reads).
#
# The defaults of the keys that have a deprecated fallback stay in this script. zwe exports
# ZWE_configs_<key> for every key whose value it resolves, defaults included, so a default placed under
# components.apiml.* (defaults.yaml or the environment) would always win over the user's legacy key and
# the fallback above would never apply. Keep those defaults here.
# Requirements this depends on, for zowe-install-packaging to honour in v4:
# https://github.com/zowe/zowe-install-packaging/issues/4411#issuecomment-8216079047
#
# - ZWE_configs_apiml_internal_discovery_port - the port the discovery service will use (default: 7553)
# - ZWE_configs_internal_discovery_port / ZWE_components_discovery_port - deprecated fallbacks for components.apiml.apiml.internal.discovery.port
# - ZWE_configs_apiml_connection_idleConnectionTimeoutSeconds
# - ZWE_configs_apiml_connection_timeout
# - ZWE_configs_apiml_connection_timeToLive
# - ZWE_configs_apiml_discovery_serviceIdPrefixReplacer - The service ID prefix replacer to be V2 conformant
# - ZWE_configs_apiml_discovery_userid - Userid for Eureka basic auth (required when verifyCertificates is DISABLED, no default)
# - ZWE_configs_apiml_discovery_password - Password for Eureka basic auth (required when verifyCertificates is DISABLED, no default)
# - ZWE_configs_apiml_gateway_registry_cachePeriodSec
# - ZWE_configs_apiml_gateway_registry_enabled
# - ZWE_configs_apiml_gateway_registry_maxSimultaneousRequests
# - ZWE_configs_apiml_gateway_registry_metadataKeyAllowList
# - ZWE_configs_apiml_gateway_registry_refreshIntervalMs
# - ZWE_configs_apiml_health_protected
# - ZWE_configs_apiml_registry_ownership_mode - registry ownership policy mode: off, warn or enforce (default: warn)
# - ZWE_configs_apiml_registry_ownership_mapping - registry ownership mapping: '<subject>=><serviceId>[,<serviceId>...]' entries separated by ';'
# - ZWE_configs_apiml_registry_ownership_peers - registry peers allowed to submit replication batches: '<subject>' entries separated by ';'
# - ZWE_configs_apiml_security_auth_jwt_customAuthHeader
# - ZWE_configs_apiml_security_auth_passticket_customUserHeader
# - ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds - JWT expiration in seconds when API ML generates the token (default: 28800)
# - ZWE_configs_apiml_security_authorization_endpoint_enabled
# - ZWE_configs_apiml_security_authorization_endpoint_url
# - ZWE_configs_apiml_security_authorization_provider
# - ZWE_configs_apiml_security_domains_allowAnyApiDocUrl
# - ZWE_configs_apiml_security_domains_onlyWarn
# - ZWE_configs_apiml_security_domains_portValidationDisabled
# - ZWE_configs_apiml_security_enableStrictUrlValidation
# - ZWE_configs_apiml_security_forwardHeader_trustedProxies - IP address regular expression pattern of trusted proxies whose X-Forwarded-* headers are accepted
# - ZWE_configs_apiml_security_jwtVerificationKeyAliases
# - ZWE_configs_apiml_security_x509_acceptForwardedCert
# - ZWE_configs_apiml_security_x509_certificatesUrl
# - ZWE_configs_apiml_security_x509_enabled
# - ZWE_configs_apiml_security_x509_registry_allowedUsers
# - ZWE_configs_apiml_service_corsEnabled
# - ZWE_configs_apiml_service_corsAllowedMethods
# - ZWE_configs_apiml_service_corsDefaultAllowedOrigins
# - ZWE_configs_apiml_service_corsDefaultAllowedHeaders
# - ZWE_configs_apimlId
# - ZWE_configs_certificate_key_password / ZWE_zowe_certificate_key_password
# - ZWE_configs_certificate_keystore_alias - The alias of the key within the keystore
# - ZWE_configs_certificate_keystore_alias / ZWE_zowe_certificate_keystore_alias - The alias of the key within the keystore
# - ZWE_configs_certificate_keystore_file - The keystore to use for SSL certificates
# - ZWE_configs_certificate_keystore_file / ZWE_zowe_certificate_keystore_file - The keystore to use for SSL certificates
# - ZWE_configs_certificate_keystore_password - The password to access the keystore supplied by KEYSTORE
# - ZWE_configs_certificate_keystore_password / ZWE_zowe_certificate_keystore_password - The password to access the keystore supplied by KEYSTORE
# - ZWE_configs_certificate_keystore_type - The keystore type to use for SSL certificates
# - ZWE_configs_certificate_keystore_type / ZWE_zowe_certificate_keystore_type - The keystore type to use for SSL certificates
# - ZWE_configs_certificate_truststore_file
# - ZWE_configs_certificate_truststore_file / ZWE_zowe_certificate_truststore_file
# - ZWE_configs_certificate_truststore_password / ZWE_zowe_certificate_truststore_password
# - ZWE_configs_certificate_truststore_type
# - ZWE_configs_certificate_truststore_type / ZWE_zowe_certificate_truststore_type
# - ZWE_configs_debug
# - ZWE_configs_logging_loggerLevels - comma separated list of logger=level entries (e.g. org.zowe.apiml=DEBUG,org.apache.http=TRACE) to fine tune the log levels per class or package
# - ZWE_configs_logging_level - logging level to activate (default: info)
# - ZWE_configs_logging_debug_gateway - enable debug log for the gateway feature only (default: false)
# - ZWE_configs_logging_debug_authentication - enable debug log for the authentication feature only (default: false)
# - ZWE_configs_logging_debug_discovery - enable debug log for the discovery feature only (default: false)
# - ZWE_configs_logging_debug_caching - enable debug log for the caching feature only (default: false)
# - ZWE_configs_logging_debug_catalog - enable debug log for the catalog feature only (default: false)
# - ZWE_configs_logging_debug_wiretap - enable wiretap http logging (default: false)
# - ZWE_configs_logging_toFile_enabled - write logs to a file, always on when debug or feature debug is enabled (default: false)
# - ZWE_configs_logging_toFile_debugOnly - keep debug level logs out of stdout and write them to the log file only (default: false)
# - ZWE_configs_heap_init
# - ZWE_configs_heap_max
# - ZWE_configs_port - the port the api discovery service will use
# - ZWE_configs_port - the port the api gateway service will use
# - ZWE_configs_server_maxConnectionsPerRoute
# - ZWE_configs_server_maxTotalConnections
# - ZWE_configs_server_ssl_enabled
# - ZWE_configs_server_webSocket_asyncWriteTimeout
# - ZWE_configs_server_webSocket_connectTimeout
# - ZWE_configs_server_webSocket_maxIdleTimeout
# - ZWE_configs_server_webSocket_requestBufferSize
# - ZWE_configs_spring_profiles_active
# - ZWE_configs_sslDebug
# - ZWE_DISCOVERY_SERVICES_LIST
# - ZWE_haInstance_hostname
# - ZWE_zowe_certificate_keystore_alias - The default alias of the key within the keystore
# - ZWE_zowe_certificate_keystore_file - The default keystore to use for SSL certificates
# - ZWE_zowe_certificate_keystore_password - The default password to access the keystore supplied by KEYSTORE
# - ZWE_zowe_certificate_keystore_type - The default keystore type to use for SSL certificates
# - ZWE_zowe_certificate_truststore_file
# - ZWE_zowe_job_prefix
# - ZWE_zowe_logDirectory
# - ZWE_zowe_network_server_tls_attls
# - ZWE_zowe_verifyCertificates - if we accept only verified certificates
# - ZWE_configs_apiml_storage_* - components.apiml.apiml.storage.* settings (mode, maxQueryKeys, infinispan.*)
# - ZWE_configs_storage_* / ZWE_components_caching_service_storage_* - deprecated fallbacks for components.apiml.apiml.storage.*
# - ZWE_configs_jvm_* - Any environment variable with this prefix will be passed as a JVM parameter
#                       Example: ZWE_configs_jvm_Xss=512k becomes -Xss512k
#                                ZWE_configs_jvm_Dmy_custom_property=value becomes -Dmy.custom.property=value
#                       Note: Underscores in the property name (after 'D') are converted to dots
# Source common APIML scripts (sets up common variables and functions)
# JAR file location
if [ -n "${LAUNCH_COMPONENT}" ]; then
    JAR_FILE="${LAUNCH_COMPONENT}/apiml.jar"
    . "scripts/apiml-common-scripts.sh"
    . "scripts/parse_jvm_args.sh"
else
    JAR_FILE="$(pwd)/bin/apiml.jar"
    . "$(pwd)/bin/apiml-common-scripts.sh"
    . "$(pwd)/bin/parse_jvm_args.sh"
fi
echo "jar file: ${JAR_FILE}"

# APIML loader path (includes IRRRacf.jar on z/OS)
APIML_LOADER_PATH=""
if [ "$(uname)" = "OS/390" ]; then
    APIML_LOADER_PATH=/usr/include/java_classes/IRRRacf.jar
    add_profile "zos"
fi

# API ML v4 no longer loads extensions from the component manifest. Warn about leftover
# extension jars in gatewaySharedLibs / discoverySharedLibs and keep starting.
warn_about_ignored_extensions() {
    shared_libs_dir="${1%/}"
    if [ -n "${shared_libs_dir}" ] && [ -d "${shared_libs_dir}" ]; then
        reported_extensions=""
        find "${shared_libs_dir}" -name '*.jar' -type f -print 2>/dev/null | while IFS= read -r extension_jar; do
            extension_path="${extension_jar#"${shared_libs_dir}"/}"
            case "${extension_path}" in
                */*) extension_name="${extension_path%%/*}" ;;
                *) extension_name="${shared_libs_dir##*/}" ;;
            esac
            case "${reported_extensions}" in
                *"/${extension_name}/"*) ;;
                *)
                    reported_extensions="${reported_extensions}/${extension_name}/"
                    echo "WARNING: API ML v4 does not load extensions from the component manifest (gatewaySharedLibs/discoverySharedLibs). Ignoring ${extension_name} in ${shared_libs_dir}. Onboard it as a separate service instead."
                    ;;
            esac
        done
    fi
}
warn_about_ignored_extensions "${ZWE_GATEWAY_SHARED_LIBS}"
warn_about_ignored_extensions "${ZWE_DISCOVERY_SHARED_LIBS}"
echo "Setting loader path: ${APIML_LOADER_PATH}"

################################################################################
# Deprecation warnings
#
# components.apiml.* (ZWE_configs_*) is the supported namespace. The variables in
# the table below are still honoured as deprecated fallbacks: a legacy component
# namespace (components.gateway.*, components.discovery.*,
# components.caching-service.*, components.api-catalog.*) or a pre-schema path
# (ZWE_configs_storage_*, ZWE_configs_internal_discovery_port).
#
# The table is read in one pass before the java command starts, without a
# subshell per property. Columns separated by '|':
#   1. deprecated variable
#   2. preferred variable
#   3. components.apiml.* key to use instead
#   4. variables that must all be unset for column 1 to supply the value;
#      empty means only the preferred variable (column 2) must be unset.
# One warning is printed per deprecated key that actually supplied the value.
# Nothing is printed when no deprecated key is set.
################################################################################
warn_deprecated_configuration_keys() {
    while IFS='|' read -r deprecated_var preferred_var preferred_key blockers; do
        [ -n "${deprecated_var}" ] || continue
        [ -n "${blockers}" ] || blockers="${preferred_var}"
        supplied="false"
        eval "deprecated_value=\${${deprecated_var}:-}"
        if [ -n "${deprecated_value}" ]; then
            supplied="true"
            for blocker in ${blockers}; do
                eval "blocker_value=\${${blocker}:-}"
                if [ -n "${blocker_value}" ]; then
                    supplied="false"
                    break
                fi
            done
        fi
        if [ "${supplied}" = "true" ]; then
            echo "WARN: The configuration key ${deprecated_var} is deprecated. Use ${preferred_var} (${preferred_key}) instead." >&2
        fi
    done <<'ZWE_DEPRECATED_CONFIGURATION_KEYS'
ZWE_components_gateway_spring_profiles_active|ZWE_configs_spring_profiles_active|components.apiml.spring.profiles.active|
ZWE_components_gateway_logging_level|ZWE_configs_logging_level|components.apiml.logging.level|
ZWE_components_gateway_debug|ZWE_configs_debug|components.apiml.debug|
ZWE_components_gateway_apiml_security_auth_uniqueCookie|ZWE_configs_apiml_security_auth_uniqueCookie|components.apiml.apiml.security.auth.uniqueCookie|
ZWE_components_gateway_server_ssl_enabled|ZWE_configs_server_ssl_enabled|components.apiml.server.ssl.enabled|
ZWE_components_discovery_server_ssl_enabled|ZWE_configs_server_ssl_enabled|components.apiml.server.ssl.enabled|ZWE_configs_server_ssl_enabled ZWE_components_gateway_server_ssl_enabled
ZWE_configs_storage_infinispan_useVirtualThreads|ZWE_configs_apiml_storage_infinispan_useVirtualThreads|components.apiml.apiml.storage.infinispan.useVirtualThreads|
ZWE_components_caching_service_storage_infinispan_useVirtualThreads|ZWE_configs_apiml_storage_infinispan_useVirtualThreads|components.apiml.apiml.storage.infinispan.useVirtualThreads|ZWE_configs_apiml_storage_infinispan_useVirtualThreads ZWE_configs_storage_infinispan_useVirtualThreads
ZWE_components_gateway_heap_init|ZWE_configs_heap_init|components.apiml.heap.init|
ZWE_components_gateway_heap_max|ZWE_configs_heap_max|components.apiml.heap.max|
ZWE_components_api_catalog_apiml_catalog_customStyle_backgroundColor|ZWE_configs_apiml_catalog_customStyle_backgroundColor|components.apiml.apiml.catalog.customStyle.backgroundColor|
ZWE_components_api_catalog_apiml_catalog_customStyle_docLink|ZWE_configs_apiml_catalog_customStyle_docLink|components.apiml.apiml.catalog.customStyle.docLink|
ZWE_components_api_catalog_apiml_catalog_customStyle_fontFamily|ZWE_configs_apiml_catalog_customStyle_fontFamily|components.apiml.apiml.catalog.customStyle.fontFamily|
ZWE_components_api_catalog_apiml_catalog_customStyle_headerColor|ZWE_configs_apiml_catalog_customStyle_headerColor|components.apiml.apiml.catalog.customStyle.headerColor|
ZWE_components_api_catalog_apiml_catalog_customStyle_logo|ZWE_configs_apiml_catalog_customStyle_logo|components.apiml.apiml.catalog.customStyle.logo|
ZWE_components_api_catalog_apiml_catalog_customStyle_textColor|ZWE_configs_apiml_catalog_customStyle_textColor|components.apiml.apiml.catalog.customStyle.textColor|
ZWE_components_api_catalog_apiml_catalog_customStyle_titlesColor|ZWE_configs_apiml_catalog_customStyle_titlesColor|components.apiml.apiml.catalog.customStyle.titlesColor|
ZWE_components_api_catalog_apiml_catalog_hide_serviceInfo|ZWE_configs_apiml_catalog_hide_serviceInfo|components.apiml.apiml.catalog.hide.serviceInfo|
ZWE_components_gateway_apiml_connection_idleConnectionTimeoutSeconds|ZWE_configs_apiml_connection_idleConnectionTimeoutSeconds|components.apiml.apiml.connection.idleConnectionTimeoutSeconds|
ZWE_components_gateway_apiml_connection_timeout|ZWE_configs_apiml_connection_timeout|components.apiml.apiml.connection.timeout|
ZWE_components_gateway_apiml_connection_timeToLive|ZWE_configs_apiml_connection_timeToLive|components.apiml.apiml.connection.timeToLive|
ZWE_components_discovery_apiml_discovery_serviceIdPrefixReplacer|ZWE_configs_apiml_discovery_serviceIdPrefixReplacer|components.apiml.apiml.discovery.serviceIdPrefixReplacer|
ZWE_components_gateway_apiml_gateway_registry_cachePeriodSec|ZWE_configs_apiml_gateway_registry_cachePeriodSec|components.apiml.apiml.gateway.registry.cachePeriodSec|
ZWE_components_gateway_apiml_gateway_registry_maxSimultaneousRequests|ZWE_configs_apiml_gateway_registry_maxSimultaneousRequests|components.apiml.apiml.gateway.registry.maxSimultaneousRequests|
ZWE_components_gateway_apiml_gateway_rateLimiterCapacity|ZWE_configs_apiml_gateway_rateLimiterCapacity|components.apiml.apiml.gateway.rateLimiterCapacity|
ZWE_components_gateway_apiml_gateway_rateLimiterRefillDuration|ZWE_configs_apiml_gateway_rateLimiterRefillDuration|components.apiml.apiml.gateway.rateLimiterRefillDuration|
ZWE_components_gateway_apiml_gateway_rateLimiterTokens|ZWE_configs_apiml_gateway_rateLimiterTokens|components.apiml.apiml.gateway.rateLimiterTokens|
ZWE_components_gateway_apiml_gateway_registry_refreshIntervalMs|ZWE_configs_apiml_gateway_registry_refreshIntervalMs|components.apiml.apiml.gateway.registry.refreshIntervalMs|
ZWE_components_gateway_apiml_gateway_registry_enabled|ZWE_configs_apiml_gateway_registry_enabled|components.apiml.apiml.gateway.registry.enabled|
ZWE_components_gateway_apiml_gateway_registry_metadataKeyAllowList|ZWE_configs_apiml_gateway_registry_metadataKeyAllowList|components.apiml.apiml.gateway.registry.metadataKeyAllowList|
ZWE_components_gateway_apiml_gateway_servicesToDisableRetry|ZWE_configs_apiml_gateway_servicesToDisableRetry|components.apiml.apiml.gateway.servicesToDisableRetry|
ZWE_components_gateway_apiml_gateway_servicesToLimitRequestRate|ZWE_configs_apiml_gateway_servicesToLimitRequestRate|components.apiml.apiml.gateway.servicesToLimitRequestRate|
ZWE_components_gateway_apiml_health_protected|ZWE_configs_apiml_health_protected|components.apiml.apiml.health.protected|
ZWE_configs_internal_discovery_port|ZWE_configs_apiml_internal_discovery_port|components.apiml.apiml.internal.discovery.port|
ZWE_components_discovery_port|ZWE_configs_apiml_internal_discovery_port|components.apiml.apiml.internal.discovery.port|ZWE_configs_apiml_internal_discovery_port ZWE_configs_internal_discovery_port
ZWE_components_gateway_apiml_security_allowtokenrefresh|ZWE_configs_apiml_security_allowtokenrefresh|components.apiml.apiml.security.allowtokenrefresh|
ZWE_components_gateway_apiml_security_auth_jwt_customAuthHeader|ZWE_configs_apiml_security_auth_jwt_customAuthHeader|components.apiml.apiml.security.auth.jwt.customAuthHeader|
ZWE_components_gateway_apiml_security_auth_passticket_customAuthHeader|ZWE_configs_apiml_security_auth_passticket_customAuthHeader|components.apiml.apiml.security.auth.passticket.customAuthHeader|
ZWE_components_gateway_apiml_security_auth_passticket_customUserHeader|ZWE_configs_apiml_security_auth_passticket_customUserHeader|components.apiml.apiml.security.auth.passticket.customUserHeader|
ZWE_components_gateway_apiml_security_auth_provider|ZWE_configs_apiml_security_auth_provider|components.apiml.apiml.security.auth.provider|
ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds|ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds|components.apiml.apiml.security.auth.tokenProperties.expirationInSeconds|
ZWE_components_gateway_apiml_security_auth_zosmf_jwtAutoconfiguration|ZWE_configs_apiml_security_auth_zosmf_jwtAutoconfiguration|components.apiml.apiml.security.auth.zosmf.jwtAutoconfiguration|
ZWE_components_gateway_apiml_security_auth_zosmf_serviceId|ZWE_configs_apiml_security_auth_zosmf_serviceId|components.apiml.apiml.security.auth.zosmf.serviceId|
ZWE_components_gateway_apiml_security_authorization_endpoint_enabled|ZWE_configs_apiml_security_authorization_endpoint_enabled|components.apiml.apiml.security.authorization.endpoint.enabled|
ZWE_components_gateway_apiml_security_authorization_endpoint_url|ZWE_configs_apiml_security_authorization_endpoint_url|components.apiml.apiml.security.authorization.endpoint.url|
ZWE_components_gateway_apiml_security_authorization_provider|ZWE_configs_apiml_security_authorization_provider|components.apiml.apiml.security.authorization.provider|
ZWE_components_gateway_apiml_security_authorization_resourceClass|ZWE_configs_apiml_security_authorization_resourceClass|components.apiml.apiml.security.authorization.resourceClass|
ZWE_components_gateway_apiml_security_authorization_resourceNamePrefix|ZWE_configs_apiml_security_authorization_resourceNamePrefix|components.apiml.apiml.security.authorization.resourceNamePrefix|
ZWE_components_api_catalog_apiml_security_domains_allowAnyApiDocUrl|ZWE_configs_apiml_security_domains_allowAnyApiDocUrl|components.apiml.apiml.security.domains.allowAnyApiDocUrl|
ZWE_components_discovery_apiml_security_domains_onlyWarn|ZWE_configs_apiml_security_domains_onlyWarn|components.apiml.apiml.security.domains.onlyWarn|
ZWE_components_discovery_apiml_security_domains_portValidationDisabled|ZWE_configs_apiml_security_domains_portValidationDisabled|components.apiml.apiml.security.domains.portValidationDisabled|
ZWE_components_gateway_apiml_security_enableStrictUrlValidation|ZWE_configs_apiml_security_enableStrictUrlValidation|components.apiml.apiml.security.enableStrictUrlValidation|
ZWE_components_gateway_apiml_security_forwardHeader_trustedProxies|ZWE_configs_apiml_security_forwardHeader_trustedProxies|components.apiml.apiml.security.forwardHeader.trustedProxies|
ZWE_components_gateway_apiml_security_jwtInitializerTimeout|ZWE_configs_apiml_security_jwtInitializerTimeout|components.apiml.apiml.security.jwtInitializerTimeout|
ZWE_components_gateway_apiml_security_jwtVerificationKeyAliases|ZWE_configs_apiml_security_jwtVerificationKeyAliases|components.apiml.apiml.security.jwtVerificationKeyAliases|
ZWE_components_gateway_apiml_security_oidc_enabled|ZWE_configs_apiml_security_oidc_enabled|components.apiml.apiml.security.oidc.enabled|
ZWE_components_gateway_apiml_security_oidc_identityMapperUrl|ZWE_configs_apiml_security_oidc_identityMapperUrl|components.apiml.apiml.security.oidc.identityMapperUrl|
ZWE_components_gateway_apiml_security_oidc_identityMapperUser|ZWE_configs_apiml_security_oidc_identityMapperUser|components.apiml.apiml.security.oidc.identityMapperUser|
ZWE_components_gateway_apiml_security_oidc_jwks_refreshInternalHours|ZWE_configs_apiml_security_oidc_jwks_refreshInternalHours|components.apiml.apiml.security.oidc.jwks.refreshInternalHours|
ZWE_components_gateway_apiml_security_oidc_jwks_uri|ZWE_configs_apiml_security_oidc_jwks_uri|components.apiml.apiml.security.oidc.jwks.uri|
ZWE_components_gateway_apiml_security_oidc_registry|ZWE_configs_apiml_security_oidc_registry|components.apiml.apiml.security.oidc.registry|
ZWE_components_gateway_apiml_security_oidc_userIdField|ZWE_configs_apiml_security_oidc_userIdField|components.apiml.apiml.security.oidc.userIdField|
ZWE_components_gateway_apiml_security_oidc_userInfo_uri|ZWE_configs_apiml_security_oidc_userInfo_uri|components.apiml.apiml.security.oidc.userInfo.uri|
ZWE_components_gateway_apiml_security_oidc_validationType|ZWE_configs_apiml_security_oidc_validationType|components.apiml.apiml.security.oidc.validationType|
ZWE_components_gateway_apiml_security_personalAccessToken_enabled|ZWE_configs_apiml_security_personalAccessToken_enabled|components.apiml.apiml.security.personalAccessToken.enabled|
ZWE_components_gateway_apiml_security_personalAccessToken_maxScopes|ZWE_configs_apiml_security_personalAccessToken_maxScopes|components.apiml.apiml.security.personalAccessToken.maxScopes|
ZWE_components_gateway_apiml_security_personalAccessToken_cutoverDate|ZWE_configs_apiml_security_personalAccessToken_cutoverDate|components.apiml.apiml.security.personalAccessToken.cutoverDate|
ZWE_components_gateway_apiml_security_personalAccessToken_cutoverSkewAllowanceSeconds|ZWE_configs_apiml_security_personalAccessToken_cutoverSkewAllowanceSeconds|components.apiml.apiml.security.personalAccessToken.cutoverSkewAllowanceSeconds|
ZWE_components_gateway_apiml_security_personalAccessToken_revocationLookupBatchKeys|ZWE_configs_apiml_security_personalAccessToken_revocationLookupBatchKeys|components.apiml.apiml.security.personalAccessToken.revocationLookupBatchKeys|
ZWE_components_gateway_apiml_security_personalAccessToken_revokeRuleSkewAllowanceMillis|ZWE_configs_apiml_security_personalAccessToken_revokeRuleSkewAllowanceMillis|components.apiml.apiml.security.personalAccessToken.revokeRuleSkewAllowanceMillis|
ZWE_components_gateway_apiml_security_rauditx_oidcSourceUserPaths|ZWE_configs_apiml_security_rauditx_oidcSourceUserPaths|components.apiml.apiml.security.rauditx.oidcSourceUserPaths|
ZWE_components_gateway_apiml_security_rauditx_onOidcUserIsMapped|ZWE_configs_apiml_security_rauditx_onOidcUserIsMapped|components.apiml.apiml.security.rauditx.onOidcUserIsMapped|
ZWE_components_gateway_apiml_security_saf_provider|ZWE_configs_apiml_security_saf_provider|components.apiml.apiml.security.saf.provider|
ZWE_components_gateway_apiml_security_saf_urls_authenticate|ZWE_configs_apiml_security_saf_urls_authenticate|components.apiml.apiml.security.saf.urls.authenticate|
ZWE_components_gateway_apiml_security_saf_urls_verify|ZWE_configs_apiml_security_saf_urls_verify|components.apiml.apiml.security.saf.urls.verify|
ZWE_components_gateway_apiml_security_secFetch_enabled|ZWE_configs_apiml_security_secFetch_enabled|components.apiml.apiml.security.secFetch.enabled|
ZWE_components_gateway_apiml_security_useInternalMapper|ZWE_configs_apiml_security_useInternalMapper|components.apiml.apiml.security.useInternalMapper|
ZWE_components_gateway_apiml_security_x509_acceptForwardedCert|ZWE_configs_apiml_security_x509_acceptForwardedCert|components.apiml.apiml.security.x509.acceptForwardedCert|
ZWE_components_gateway_apiml_security_x509_certificatesUrls|ZWE_configs_apiml_security_x509_certificatesUrls|components.apiml.apiml.security.x509.certificatesUrls|ZWE_configs_apiml_security_x509_certificatesUrls ZWE_configs_apiml_security_x509_certificatesUrl
ZWE_components_gateway_apiml_security_x509_certificatesUrl|ZWE_configs_apiml_security_x509_certificatesUrl|components.apiml.apiml.security.x509.certificatesUrl|ZWE_configs_apiml_security_x509_certificatesUrls ZWE_configs_apiml_security_x509_certificatesUrl ZWE_components_gateway_apiml_security_x509_certificatesUrls
ZWE_components_gateway_apiml_security_x509_enabled|ZWE_configs_apiml_security_x509_enabled|components.apiml.apiml.security.x509.enabled|
ZWE_components_gateway_apiml_security_x509_externalMapperUrl|ZWE_configs_apiml_security_x509_externalMapperUrl|components.apiml.apiml.security.x509.externalMapperUrl|
ZWE_components_gateway_apiml_security_x509_externalMapperUser|ZWE_configs_apiml_security_x509_externalMapperUser|components.apiml.apiml.security.x509.externalMapperUser|
ZWE_components_gateway_apiml_security_x509_registry_allowedUsers|ZWE_configs_apiml_security_x509_registry_allowedUsers|components.apiml.apiml.security.x509.registry.allowedUsers|
ZWE_components_gateway_apimlId|ZWE_configs_apimlId|components.apiml.apimlId|
ZWE_components_gateway_apiml_service_corsAllowedMethods|ZWE_configs_apiml_service_corsAllowedMethods|components.apiml.apiml.service.corsAllowedMethods|
ZWE_components_gateway_apiml_service_corsEnabled|ZWE_configs_apiml_service_corsEnabled|components.apiml.apiml.service.corsEnabled|
ZWE_components_gateway_apiml_service_corsDefaultAllowedOrigins|ZWE_configs_apiml_service_corsDefaultAllowedOrigins|components.apiml.apiml.service.corsDefaultAllowedOrigins|
ZWE_components_gateway_apiml_service_corsDefaultAllowedHeaders|ZWE_configs_apiml_service_corsDefaultAllowedHeaders|components.apiml.apiml.service.corsDefaultAllowedHeaders|
ZWE_components_gateway_port|ZWE_configs_port|components.apiml.port|
ZWE_configs_storage_infinispan_initialHosts|ZWE_configs_apiml_storage_infinispan_initialHosts|components.apiml.apiml.storage.infinispan.initialHosts|
ZWE_components_caching_service_storage_infinispan_initialHosts|ZWE_configs_apiml_storage_infinispan_initialHosts|components.apiml.apiml.storage.infinispan.initialHosts|ZWE_configs_apiml_storage_infinispan_initialHosts ZWE_configs_storage_infinispan_initialHosts
ZWE_configs_storage_infinispan_standalone|ZWE_configs_apiml_storage_infinispan_standalone|components.apiml.apiml.storage.infinispan.standalone|
ZWE_components_caching_service_storage_infinispan_standalone|ZWE_configs_apiml_storage_infinispan_standalone|components.apiml.apiml.storage.infinispan.standalone|ZWE_configs_apiml_storage_infinispan_standalone ZWE_configs_storage_infinispan_standalone
ZWE_configs_storage_mode|ZWE_configs_apiml_storage_mode|components.apiml.apiml.storage.mode|
ZWE_components_caching_service_storage_mode|ZWE_configs_apiml_storage_mode|components.apiml.apiml.storage.mode|ZWE_configs_apiml_storage_mode ZWE_configs_storage_mode
ZWE_configs_storage_maxQueryKeys|ZWE_configs_apiml_storage_maxQueryKeys|components.apiml.apiml.storage.maxQueryKeys|
ZWE_components_caching_service_storage_maxQueryKeys|ZWE_configs_apiml_storage_maxQueryKeys|components.apiml.apiml.storage.maxQueryKeys|ZWE_configs_apiml_storage_maxQueryKeys ZWE_configs_storage_maxQueryKeys
ZWE_configs_storage_infinispan_distributedSyncTimeoutSecs|ZWE_configs_apiml_storage_infinispan_distributedSyncTimeoutSecs|components.apiml.apiml.storage.infinispan.distributedSyncTimeoutSecs|
ZWE_components_caching_service_storage_infinispan_distributedSyncTimeoutSecs|ZWE_configs_apiml_storage_infinispan_distributedSyncTimeoutSecs|components.apiml.apiml.storage.infinispan.distributedSyncTimeoutSecs|ZWE_configs_apiml_storage_infinispan_distributedSyncTimeoutSecs ZWE_configs_storage_infinispan_distributedSyncTimeoutSecs
ZWE_configs_storage_infinispan_numSegments|ZWE_configs_apiml_storage_infinispan_numSegments|components.apiml.apiml.storage.infinispan.numSegments|
ZWE_components_caching_service_storage_infinispan_numSegments|ZWE_configs_apiml_storage_infinispan_numSegments|components.apiml.apiml.storage.infinispan.numSegments|ZWE_configs_apiml_storage_infinispan_numSegments ZWE_configs_storage_infinispan_numSegments
ZWE_configs_storage_infinispan_revocationStore_maxCount|ZWE_configs_apiml_storage_infinispan_revocationStore_maxCount|components.apiml.apiml.storage.infinispan.revocationStore.maxCount|
ZWE_components_caching_service_storage_infinispan_revocationStore_maxCount|ZWE_configs_apiml_storage_infinispan_revocationStore_maxCount|components.apiml.apiml.storage.infinispan.revocationStore.maxCount|ZWE_configs_apiml_storage_infinispan_revocationStore_maxCount ZWE_configs_storage_infinispan_revocationStore_maxCount
ZWE_configs_storage_infinispan_revocationStore_sizeWarningThreshold|ZWE_configs_apiml_storage_infinispan_revocationStore_sizeWarningThreshold|components.apiml.apiml.storage.infinispan.revocationStore.sizeWarningThreshold|
ZWE_components_caching_service_storage_infinispan_revocationStore_sizeWarningThreshold|ZWE_configs_apiml_storage_infinispan_revocationStore_sizeWarningThreshold|components.apiml.apiml.storage.infinispan.revocationStore.sizeWarningThreshold|ZWE_configs_apiml_storage_infinispan_revocationStore_sizeWarningThreshold ZWE_configs_storage_infinispan_revocationStore_sizeWarningThreshold
ZWE_components_gateway_sslDebug|ZWE_configs_sslDebug|components.apiml.sslDebug|
ZWE_components_discovery_sslDebug|ZWE_configs_sslDebug|components.apiml.sslDebug|ZWE_configs_sslDebug ZWE_components_gateway_sslDebug
ZWE_configs_storage_infinispan_jgroups_host|ZWE_configs_apiml_storage_infinispan_jgroups_host|components.apiml.apiml.storage.infinispan.jgroups.host|
ZWE_components_caching_service_storage_infinispan_jgroups_host|ZWE_configs_apiml_storage_infinispan_jgroups_host|components.apiml.apiml.storage.infinispan.jgroups.host|ZWE_configs_apiml_storage_infinispan_jgroups_host ZWE_configs_storage_infinispan_jgroups_host
ZWE_configs_storage_infinispan_jgroups_port|ZWE_configs_apiml_storage_infinispan_jgroups_port|components.apiml.apiml.storage.infinispan.jgroups.port|
ZWE_components_caching_service_storage_infinispan_jgroups_port|ZWE_configs_apiml_storage_infinispan_jgroups_port|components.apiml.apiml.storage.infinispan.jgroups.port|ZWE_configs_apiml_storage_infinispan_jgroups_port ZWE_configs_storage_infinispan_jgroups_port
ZWE_configs_storage_infinispan_jgroups_keyExchange_port|ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_port|components.apiml.apiml.storage.infinispan.jgroups.keyExchange.port|
ZWE_components_caching_service_storage_infinispan_jgroups_keyExchange_port|ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_port|components.apiml.apiml.storage.infinispan.jgroups.keyExchange.port|ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_port ZWE_configs_storage_infinispan_jgroups_keyExchange_port
ZWE_configs_storage_infinispan_jgroups_keyExchange_socketTimeout|ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_socketTimeout|components.apiml.apiml.storage.infinispan.jgroups.keyExchange.socketTimeout|
ZWE_components_caching_service_storage_infinispan_jgroups_keyExchange_socketTimeout|ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_socketTimeout|components.apiml.apiml.storage.infinispan.jgroups.keyExchange.socketTimeout|ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_socketTimeout ZWE_configs_storage_infinispan_jgroups_keyExchange_socketTimeout
ZWE_configs_storage_infinispan_jgroups_tcp_diag_enabled|ZWE_configs_apiml_storage_infinispan_jgroups_tcp_diag_enabled|components.apiml.apiml.storage.infinispan.jgroups.tcp.diag.enabled|
ZWE_components_caching_service_storage_infinispan_jgroups_tcp_diag_enabled|ZWE_configs_apiml_storage_infinispan_jgroups_tcp_diag_enabled|components.apiml.apiml.storage.infinispan.jgroups.tcp.diag.enabled|ZWE_configs_apiml_storage_infinispan_jgroups_tcp_diag_enabled ZWE_configs_storage_infinispan_jgroups_tcp_diag_enabled
ZWE_components_gateway_server_maxConnectionsPerRoute|ZWE_configs_server_maxConnectionsPerRoute|components.apiml.server.maxConnectionsPerRoute|
ZWE_components_gateway_server_maxTotalConnections|ZWE_configs_server_maxTotalConnections|components.apiml.server.maxTotalConnections|
ZWE_components_gateway_server_webSocket_asyncWriteTimeout|ZWE_configs_server_webSocket_asyncWriteTimeout|components.apiml.server.webSocket.asyncWriteTimeout|
ZWE_components_gateway_server_webSocket_connectTimeout|ZWE_configs_server_webSocket_connectTimeout|components.apiml.server.webSocket.connectTimeout|
ZWE_components_gateway_server_webSocket_maxIdleTimeout|ZWE_configs_server_webSocket_maxIdleTimeout|components.apiml.server.webSocket.maxIdleTimeout|
ZWE_components_gateway_server_webSocket_requestBufferSize|ZWE_configs_server_webSocket_requestBufferSize|components.apiml.server.webSocket.requestBufferSize|
ZWE_components_gateway_apiml_security_oidc_aud|ZWE_configs_apiml_security_oidc_aud|components.apiml.apiml.security.oidc.aud|
ZWE_DEPRECATED_CONFIGURATION_KEYS
}

warn_deprecated_configuration_keys

# Port of the service (components.apiml.port, with the deprecated components.gateway.port fallback).
# Resolved once: -Dapiml.service.port and the default zss endpoint URLs must agree on the port, or the
# authorization, SAF and mapper calls go to a port the service does not listen on.
APIML_SERVICE_PORT="${ZWE_configs_port:-${ZWE_components_gateway_port:-7554}}"

# Pass the loader path only when there is something to load
LOADER_PATH_OPTS=""
if [ -n "${APIML_LOADER_PATH}" ]; then
    LOADER_PATH_OPTS="-Dloader.path=${APIML_LOADER_PATH}"
fi

# Setup spring profiles
if [ -n "${ZWE_configs_spring_profiles_active:-${ZWE_components_gateway_spring_profiles_active}}" ]; then
        ZWE_configs_spring_profiles_active="${ZWE_configs_spring_profiles_active:-${ZWE_components_gateway_spring_profiles_active}}"
    fi

# Log debug only to file
DEBUG_ONLY_TO_FILE="false"
if [ "${ZWE_configs_logging_toFile_debugOnly:-false}" = "true" ]; then
    DEBUG_ONLY_TO_FILE="true"
fi

# Log to file
LOG_TO_FILE="false"
if [ "${ZWE_configs_logging_toFile_enabled:-false}" = "true" ]; then
    LOG_TO_FILE="true"
fi

# Logging level
add_profile "${ZWE_configs_logging_level:-${ZWE_components_gateway_logging_level:-info}}"

DEBUG_FEATURES="gateway discovery authentication caching catalog wiretap"

if [ "${ZWE_configs_debug:-${ZWE_components_gateway_debug:-false}}" = "true" ]; then
    add_profile "debug"
    LOG_TO_FILE="true"
else
    ENABLED_DEBUG_FEATURES=""
    for feature in ${DEBUG_FEATURES}; do
        eval "feature_enabled=\${ZWE_configs_logging_debug_${feature}:-false}"
        if [ "${feature_enabled}" = "true" ]; then
            ENABLED_DEBUG_FEATURES="${ENABLED_DEBUG_FEATURES} ${feature}"
        fi
    done

    if [ -n "${ENABLED_DEBUG_FEATURES}" ]; then
        add_profile "debug-common"
        LOG_TO_FILE="true"
        for feature in ${ENABLED_DEBUG_FEATURES}; do
            add_profile "debug-${feature}"
        done
    fi
fi

if [ "${DEBUG_ONLY_TO_FILE}" = "true" ] && [ "${LOG_TO_FILE}" = "false" ]; then
    DEBUG_ONLY_TO_FILE="false"
    echo "APIML logging debug only to file was enabled, but logging to file disabled. The option is ignored."
fi

# Per-logger log levels, entries in the logger=level format are passed as -Dlogging.level.<logger>=<level>
LOGGING_LEVEL_OPTS=""
for entry in $(echo "${ZWE_configs_logging_loggerLevels:-}" | tr ',' ' '); do
    case "${entry}" in
        ?*=?*) LOGGING_LEVEL_OPTS="${LOGGING_LEVEL_OPTS} -Dlogging.level.${entry}" ;;
        *) echo "Ignoring invalid logger level entry '${entry}', expected format is <logger>=<level>" ;;
    esac
done

# Cookie name for unique cookie support
if [ "${ZWE_configs_apiml_security_auth_uniqueCookie:-${ZWE_components_gateway_apiml_security_auth_uniqueCookie:-false}}" = "true" ]; then
    cookieName="apimlAuthenticationToken.${ZWE_zowe_cookieIdentifier}"
fi

# AT-TLS server profile
if [ "${ATTLS_SERVER_ENABLED}" = "true" ]; then
    add_profile "attlsServer"
    ZWE_configs_server_ssl_enabled="false"
    ZWE_configs_apiml_service_corsEnabled=true
fi

# AT-TLS client profile
if [ "${ATTLS_CLIENT_ENABLED}" = "true" ]; then
    add_profile "attlsClient"
    ZWE_configs_apiml_service_corsEnabled=true
fi

# External protocol determination
if [ "${ZWE_configs_server_ssl_enabled:-${ZWE_components_gateway_server_ssl_enabled:-${ZWE_components_discovery_server_ssl_enabled:-true}}}" = "true" ] || [ "$ATTLS_SERVER_ENABLED" = "true" ]; then
    externalProtocol="https"
else
    externalProtocol="http"
fi

# External URL
if [ -n "${externalProtocol}" ] && [ -n "${ZWE_zowe_externalDomains_0}" ] && [ -n "${ZWE_zowe_externalPort}" ]; then
    EXTERNAL_URL="-Dapiml.service.externalUrl=${externalProtocol}://${ZWE_zowe_externalDomains_0}:${ZWE_zowe_externalPort}"
fi

# Gateway-specific library path
if [ -n "${ZWE_GATEWAY_LIBRARY_PATH}" ]; then
    LIBPATH="$LIBPATH":"${ZWE_GATEWAY_LIBRARY_PATH}"
fi

INFINISPAN_VTHREADS=${ZWE_configs_apiml_storage_infinispan_useVirtualThreads:-${ZWE_configs_storage_infinispan_useVirtualThreads:-${ZWE_components_caching_service_storage_infinispan_useVirtualThreads:-false}}}
if [ "${INFINISPAN_VTHREADS}" = "true" ] && [ "$(uname)" = "OS/390" ]; then
    echo "Warning: Virtual Threads enabled can result to not working Caching Service"
fi
VIRTUAL_THREADS_OPTS="${VIRTUAL_THREADS_OPTS:--Dorg.infinispan.threads.virtual=${INFINISPAN_VTHREADS} -Djgroups.thread.virtual=${INFINISPAN_VTHREADS}}"

# Start OpenTelemetry
if [ "$ZWE_configs_telemetry_enabled" = "true" ]; then
    DISABLE_OTEL=false
else
    DISABLE_OTEL=true
fi

if [ -n "${ZWE_configs_telemetry_attributes_deployment_environment_name}" ]; then
    OTEL_ATTRIBUTES="-Dotel.resource.attributes.deployment.environment.name=${ZWE_configs_telemetry_attributes_deployment_environment_name}"
fi
if [ -n "${ZWE_configs_telemetry_service_name}" ]; then
    OTEL_ATTRIBUTES="$OTEL_ATTRIBUTES -Dotel.resource.attributes.service.name=${ZWE_configs_telemetry_service_name}"
fi
if [ -n "${ZWE_configs_telemetry_service_namespace}" ]; then
    OTEL_ATTRIBUTES="$OTEL_ATTRIBUTES -Dotel.resource.attributes.service.namespace=${ZWE_configs_telemetry_service_namespace}"
fi
if [ -n "${ZWE_configs_telemetry_attributes_zos_sysplex_name}" ]; then
    OTEL_ATTRIBUTES="$OTEL_ATTRIBUTES -Dotel.resource.attributes.zos.sysplex.name=${ZWE_configs_telemetry_attributes_zos_sysplex_name}"
fi
if [ -n "${ZWE_configs_telemetry_attributes_zos_smf_id}" ]; then
    OTEL_ATTRIBUTES="$OTEL_ATTRIBUTES -Dotel.resource.attributes.zos.smf.id=${ZWE_configs_telemetry_attributes_zos_smf_id}"
fi
if [ -n "${ZWE_configs_telemetry_attributes_mainframe_lpar_name}" ]; then
    OTEL_ATTRIBUTES="$OTEL_ATTRIBUTES -Dotel.resource.attributes.mainframe.lpar.name=${ZWE_configs_telemetry_attributes_mainframe_lpar_name}"
fi
# End OpenTelemetry

APIML_CODE=AG
_BPXK_AUTOCVT=OFF
_BPX_JOBNAME=${ZWE_zowe_job_prefix}${APIML_CODE} ${JAVA_BIN_DIR}java \
    -Xms${ZWE_configs_heap_init:-${ZWE_components_gateway_heap_init:-32}}m -Xmx${ZWE_configs_heap_max:-${ZWE_components_gateway_heap_max:-512}}m \
    -XX:+ExitOnOutOfMemoryError \
    ${QUICK_START} \
    ${SHARED_CLASSES_OPTS} \
    ${ADD_OPENS} \
    ${VIRTUAL_THREADS_OPTS} \
    ${LOGBACK} \
    ${LOGGING_LEVEL_OPTS} \
    ${JVM_SECURITY_PROPERTIES} \
    ${EXTERNAL_URL} \
    ${EUREKA_IP_ADDRESS} \
    ${OTEL_ATTRIBUTES} \
    ${CUSTOM_JVM_OPTS} \
    -Dapiml.catalog.customStyle.backgroundColor=${ZWE_configs_apiml_catalog_customStyle_backgroundColor:-${ZWE_components_api_catalog_apiml_catalog_customStyle_backgroundColor:-}} \
    -Dapiml.catalog.customStyle.docLink=${ZWE_configs_apiml_catalog_customStyle_docLink:-${ZWE_components_api_catalog_apiml_catalog_customStyle_docLink:-}} \
    -Dapiml.catalog.customStyle.fontFamily=${ZWE_configs_apiml_catalog_customStyle_fontFamily:-${ZWE_components_api_catalog_apiml_catalog_customStyle_fontFamily:-}} \
    -Dapiml.catalog.customStyle.headerColor=${ZWE_configs_apiml_catalog_customStyle_headerColor:-${ZWE_components_api_catalog_apiml_catalog_customStyle_headerColor:-}} \
    -Dapiml.catalog.customStyle.logo=${ZWE_configs_apiml_catalog_customStyle_logo:-${ZWE_components_api_catalog_apiml_catalog_customStyle_logo:-}} \
    -Dapiml.catalog.customStyle.textColor=${ZWE_configs_apiml_catalog_customStyle_textColor:-${ZWE_components_api_catalog_apiml_catalog_customStyle_textColor:-}} \
    -Dapiml.catalog.customStyle.titlesColor=${ZWE_configs_apiml_catalog_customStyle_titlesColor:-${ZWE_components_api_catalog_apiml_catalog_customStyle_titlesColor:-}} \
    -Dapiml.catalog.hide.serviceInfo=${ZWE_configs_apiml_catalog_hide_serviceInfo:-${ZWE_components_api_catalog_apiml_catalog_hide_serviceInfo:-false}} \
    -Dapiml.connection.idleConnectionTimeoutSeconds=${ZWE_configs_apiml_connection_idleConnectionTimeoutSeconds:-${ZWE_components_gateway_apiml_connection_idleConnectionTimeoutSeconds:-5}} \
    -Dapiml.connection.timeout=${ZWE_configs_apiml_connection_timeout:-${ZWE_components_gateway_apiml_connection_timeout:-60000}} \
    -Dapiml.connection.timeToLive=${ZWE_configs_apiml_connection_timeToLive:-${ZWE_components_gateway_apiml_connection_timeToLive:-10000}} \
    -Dapiml.discovery.allPeersUrls=${ZWE_DISCOVERY_SERVICES_LIST} \
    -Dapiml.discovery.password=${discoveryPassword} \
    -Dapiml.discovery.serviceIdPrefixReplacer=${ZWE_configs_apiml_discovery_serviceIdPrefixReplacer:-${ZWE_components_discovery_apiml_discovery_serviceIdPrefixReplacer}} \
    -Dapiml.discovery.staticApiDefinitionsDirectories=${ZWE_STATIC_DEFINITIONS_DIR:-} \
    -Dapiml.discovery.userid=${discoveryUserid} \
    -Dapiml.gateway.cachePeriodSec=${ZWE_configs_apiml_gateway_registry_cachePeriodSec:-${ZWE_components_gateway_apiml_gateway_registry_cachePeriodSec:-120}} \
    -Dapiml.gateway.cookieNameForRateLimit=${cookieName:-apimlAuthenticationToken} \
    -Dapiml.gateway.maxSimultaneousRequests=${ZWE_configs_apiml_gateway_registry_maxSimultaneousRequests:-${ZWE_components_gateway_apiml_gateway_registry_maxSimultaneousRequests:-20}} \
    -Dapiml.gateway.rateLimiterCapacity=${ZWE_configs_apiml_gateway_rateLimiterCapacity:-${ZWE_components_gateway_apiml_gateway_rateLimiterCapacity:-20}} \
    -Dapiml.gateway.rateLimiterRefillDuration=${ZWE_configs_apiml_gateway_rateLimiterRefillDuration:-${ZWE_components_gateway_apiml_gateway_rateLimiterRefillDuration:-1}} \
    -Dapiml.gateway.rateLimiterTokens=${ZWE_configs_apiml_gateway_rateLimiterTokens:-${ZWE_components_gateway_apiml_gateway_rateLimiterTokens:-20}} \
    -Dapiml.gateway.refresh-interval-ms=${ZWE_configs_apiml_gateway_registry_refreshIntervalMs:-${ZWE_components_gateway_apiml_gateway_registry_refreshIntervalMs:-30000}} \
    -Dapiml.gateway.registry.enabled=${ZWE_configs_apiml_gateway_registry_enabled:-${ZWE_components_gateway_apiml_gateway_registry_enabled:-false}} \
    -Dapiml.gateway.registry.metadata-key-allow-list=${ZWE_configs_apiml_gateway_registry_metadataKeyAllowList:-${ZWE_components_gateway_apiml_gateway_registry_metadataKeyAllowList:-}} \
    -Dapiml.gateway.servicesToDisableRetry=${ZWE_configs_apiml_gateway_servicesToDisableRetry:-${ZWE_components_gateway_apiml_gateway_servicesToDisableRetry:-}} \
    -Dapiml.gateway.servicesToLimitRequestRate=${ZWE_configs_apiml_gateway_servicesToLimitRequestRate:-${ZWE_components_gateway_apiml_gateway_servicesToLimitRequestRate:-}} \
    -Dapiml.health.protected=${ZWE_configs_apiml_health_protected:-${ZWE_components_gateway_apiml_health_protected:-true}} \
    -Dapiml.internal-discovery.address=${ZWE_configs_internal_discovery_address:-${ZWE_configs_zowe_network_server_listenAddresses:-${ZWE_zowe_network_server_listenAddresses:-"0.0.0.0"}}} \
    -Dapiml.internal-discovery.port=${ZWE_configs_apiml_internal_discovery_port:-${ZWE_configs_internal_discovery_port:-${ZWE_components_discovery_port:-7553}}} \
    -Dapiml.logs.location=${ZWE_zowe_logDirectory} \
    -Dapiml.logging.toFile.enabled=${LOG_TO_FILE:-false} \
    -Dapiml.logging.toFile.debugOnly=${DEBUG_ONLY_TO_FILE:-false} \
    -Dapiml.security.allowedDomains=${ZWE_ALLOWED_DOMAINS} \
    -Dapiml.security.allowTokenRefresh=${ZWE_configs_apiml_security_allowtokenrefresh:-${ZWE_components_gateway_apiml_security_allowtokenrefresh:-false}} \
    -Dapiml.security.auth.cookieProperties.cookieName=${cookieName:-apimlAuthenticationToken} \
    -Dapiml.security.auth.jwt.customAuthHeader=${ZWE_configs_apiml_security_auth_jwt_customAuthHeader:-${ZWE_components_gateway_apiml_security_auth_jwt_customAuthHeader:-}} \
    -Dapiml.security.auth.passticket.customAuthHeader=${ZWE_configs_apiml_security_auth_passticket_customAuthHeader:-${ZWE_components_gateway_apiml_security_auth_passticket_customAuthHeader:-}} \
    -Dapiml.security.auth.passticket.customUserHeader=${ZWE_configs_apiml_security_auth_passticket_customUserHeader:-${ZWE_components_gateway_apiml_security_auth_passticket_customUserHeader:-}} \
    -Dapiml.security.auth.provider=${ZWE_configs_apiml_security_auth_provider:-${ZWE_components_gateway_apiml_security_auth_provider:-zosmf}} \
    -Dapiml.security.auth.tokenProperties.expirationInSeconds=${ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds:-${ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds:-28800}} \
    -Dapiml.security.auth.zosmf.jwtAutoconfiguration=${ZWE_configs_apiml_security_auth_zosmf_jwtAutoconfiguration:-${ZWE_components_gateway_apiml_security_auth_zosmf_jwtAutoconfiguration:-jwt}} \
    -Dapiml.security.auth.zosmf.serviceId=${ZWE_configs_apiml_security_auth_zosmf_serviceId:-${ZWE_components_gateway_apiml_security_auth_zosmf_serviceId:-ibmzosmf}} \
    -Dapiml.security.authorization.endpoint.enabled=${ZWE_configs_apiml_security_authorization_endpoint_enabled:-${ZWE_components_gateway_apiml_security_authorization_endpoint_enabled:-false}} \
    -Dapiml.security.authorization.endpoint.url=${ZWE_configs_apiml_security_authorization_endpoint_url:-${ZWE_components_gateway_apiml_security_authorization_endpoint_url:-"${internalProtocol:-https}://${ZWE_haInstance_hostname:-localhost}:${APIML_SERVICE_PORT}/zss/api/v1/saf-auth"}} \
    -Dapiml.security.authorization.provider=${ZWE_configs_apiml_security_authorization_provider:-${ZWE_components_gateway_apiml_security_authorization_provider:-"native"}} \
    -Dapiml.security.authorization.resourceClass=${ZWE_configs_apiml_security_authorization_resourceClass:-${ZWE_components_gateway_apiml_security_authorization_resourceClass:-ZOWE}} \
    -Dapiml.security.authorization.resourceNamePrefix=${ZWE_configs_apiml_security_authorization_resourceNamePrefix:-${ZWE_components_gateway_apiml_security_authorization_resourceNamePrefix:-APIML.}} \
    -Dapiml.security.domains.allowAnyApiDocUrl=${ZWE_configs_apiml_security_domains_allowAnyApiDocUrl:-${ZWE_components_api_catalog_apiml_security_domains_allowAnyApiDocUrl:-false}} \
    -Dapiml.security.domains.onlyWarn=${ZWE_configs_apiml_security_domains_onlyWarn:-${ZWE_components_discovery_apiml_security_domains_onlyWarn:-false}} \
    -Dapiml.security.domains.portValidationDisabled=${ZWE_configs_apiml_security_domains_portValidationDisabled:-${ZWE_components_discovery_apiml_security_domains_portValidationDisabled:-false}} \
    -Dapiml.security.enableStrictUrlValidation=${ZWE_configs_apiml_security_enableStrictUrlValidation:-${ZWE_components_gateway_apiml_security_enableStrictUrlValidation:-true}} \
    -Dapiml.security.forwardHeader.trustedProxies="${ZWE_configs_apiml_security_forwardHeader_trustedProxies:-${ZWE_components_gateway_apiml_security_forwardHeader_trustedProxies:-}}" \
    -Dapiml.security.jwtInitializerTimeout=${ZWE_configs_apiml_security_jwtInitializerTimeout:-${ZWE_components_gateway_apiml_security_jwtInitializerTimeout:-5}} \
    -Dapiml.security.jwtVerificationKeyAliases="${ZWE_configs_apiml_security_jwtVerificationKeyAliases:-${ZWE_components_gateway_apiml_security_jwtVerificationKeyAliases:-}}" \
    -Dapiml.security.oidc.enabled=${ZWE_configs_apiml_security_oidc_enabled:-${ZWE_components_gateway_apiml_security_oidc_enabled:-false}} \
    -Dapiml.security.oidc.identityMapperUrl=${ZWE_configs_apiml_security_oidc_identityMapperUrl:-${ZWE_components_gateway_apiml_security_oidc_identityMapperUrl:-"${internalProtocol:-https}://${ZWE_haInstance_hostname:-localhost}:${APIML_SERVICE_PORT}/zss/api/v1/certificate/dn"}} \
    -Dapiml.security.oidc.identityMapperUser=${ZWE_configs_apiml_security_oidc_identityMapperUser:-${ZWE_components_gateway_apiml_security_oidc_identityMapperUser:-${ZWE_zowe_setup_security_users_zowe:-ZWESVUSR}}} \
    -Dapiml.security.oidc.jwks.refreshInternalHours=${ZWE_configs_apiml_security_oidc_jwks_refreshInternalHours:-${ZWE_components_gateway_apiml_security_oidc_jwks_refreshInternalHours:-1}} \
    -Dapiml.security.oidc.jwks.uri=${ZWE_configs_apiml_security_oidc_jwks_uri:-${ZWE_components_gateway_apiml_security_oidc_jwks_uri:-}} \
    -Dapiml.security.oidc.aud=${ZWE_configs_apiml_security_oidc_aud:-${ZWE_components_gateway_apiml_security_oidc_aud:-}} \
    -Dapiml.security.oidc.registry=${ZWE_configs_apiml_security_oidc_registry:-${ZWE_components_gateway_apiml_security_oidc_registry:-}} \
    -Dapiml.security.oidc.userIdField=${ZWE_configs_apiml_security_oidc_userIdField:-${ZWE_components_gateway_apiml_security_oidc_userIdField:-"sub"}} \
    -Dapiml.security.oidc.userInfo.uri=${ZWE_configs_apiml_security_oidc_userInfo_uri:-${ZWE_components_gateway_apiml_security_oidc_userInfo_uri:-}} \
    -Dapiml.security.oidc.validationType=${ZWE_configs_apiml_security_oidc_validationType:-${ZWE_components_gateway_apiml_security_oidc_validationType:-"JWK"}} \
    -Dapiml.security.personalAccessToken.enabled=${ZWE_configs_apiml_security_personalAccessToken_enabled:-${ZWE_components_gateway_apiml_security_personalAccessToken_enabled:-false}} \
    -Dapiml.security.personalAccessToken.maxScopes=${ZWE_configs_apiml_security_personalAccessToken_maxScopes:-${ZWE_components_gateway_apiml_security_personalAccessToken_maxScopes:-64}} \
    -Dapiml.security.personalAccessToken.cutoverDate=${ZWE_configs_apiml_security_personalAccessToken_cutoverDate:-${ZWE_components_gateway_apiml_security_personalAccessToken_cutoverDate:-}} \
    -Dapiml.security.personalAccessToken.cutoverSkewAllowanceSeconds=${ZWE_configs_apiml_security_personalAccessToken_cutoverSkewAllowanceSeconds:-${ZWE_components_gateway_apiml_security_personalAccessToken_cutoverSkewAllowanceSeconds:-300}} \
    -Dapiml.security.personalAccessToken.revocationLookupBatchKeys=${ZWE_configs_apiml_security_personalAccessToken_revocationLookupBatchKeys:-${ZWE_components_gateway_apiml_security_personalAccessToken_revocationLookupBatchKeys:-66}} \
    -Dapiml.security.personalAccessToken.revokeRuleSkewAllowanceMillis=${ZWE_configs_apiml_security_personalAccessToken_revokeRuleSkewAllowanceMillis:-${ZWE_components_gateway_apiml_security_personalAccessToken_revokeRuleSkewAllowanceMillis:-60000}} \
    -Dapiml.security.rauditx.oidcSourceUserPaths=${ZWE_configs_apiml_security_rauditx_oidcSourceUserPaths:-${ZWE_components_gateway_apiml_security_rauditx_oidcSourceUserPaths:-sub}} \
    -Dapiml.security.rauditx.onOidcUserIsMapped=${ZWE_configs_apiml_security_rauditx_onOidcUserIsMapped:-${ZWE_components_gateway_apiml_security_rauditx_onOidcUserIsMapped:-false}} \
    -Dapiml.security.saf.provider=${ZWE_configs_apiml_security_saf_provider:-${ZWE_components_gateway_apiml_security_saf_provider:-"rest"}} \
    -Dapiml.security.saf.urls.authenticate=${ZWE_configs_apiml_security_saf_urls_authenticate:-${ZWE_components_gateway_apiml_security_saf_urls_authenticate:-"${internalProtocol:-https}://${ZWE_haInstance_hostname:-localhost}:${APIML_SERVICE_PORT}/zss/api/v1/saf/authenticate"}} \
    -Dapiml.security.saf.urls.verify=${ZWE_configs_apiml_security_saf_urls_verify:-${ZWE_components_gateway_apiml_security_saf_urls_verify:-"${internalProtocol:-https}://${ZWE_haInstance_hostname:-localhost}:${APIML_SERVICE_PORT}/zss/api/v1/saf/verify"}} \
    -Dapiml.security.secFetch.enabled=${ZWE_configs_apiml_security_secFetch_enabled:-${ZWE_components_gateway_apiml_security_secFetch_enabled:-true}} \
    -Dapiml.security.ssl.nonStrictVerifySslCertificatesOfServices=${nonStrictVerifySslCertificatesOfServices} \
    -Dapiml.security.ssl.verifySslCertificatesOfServices=${verifySslCertificatesOfServices} \
    -Dapiml.security.useInternalMapper=${ZWE_configs_apiml_security_useInternalMapper:-${ZWE_components_gateway_apiml_security_useInternalMapper:-true}} \
    -Dapiml.security.x509.acceptForwardedCert=${ZWE_configs_apiml_security_x509_acceptForwardedCert:-${ZWE_components_gateway_apiml_security_x509_acceptForwardedCert:-false}} \
    -Dapiml.security.x509.certificatesUrls=${ZWE_configs_apiml_security_x509_certificatesUrls:-${ZWE_configs_apiml_security_x509_certificatesUrl:-${ZWE_components_gateway_apiml_security_x509_certificatesUrls:-${ZWE_components_gateway_apiml_security_x509_certificatesUrl}}}} \
    -Dapiml.security.x509.enabled=${ZWE_configs_apiml_security_x509_enabled:-${ZWE_components_gateway_apiml_security_x509_enabled:-false}} \
    -Dapiml.security.x509.externalMapperUrl=${ZWE_configs_apiml_security_x509_externalMapperUrl:-${ZWE_components_gateway_apiml_security_x509_externalMapperUrl:-"${internalProtocol:-https}://${ZWE_haInstance_hostname:-localhost}:${APIML_SERVICE_PORT}/zss/api/v1/certificate/x509/map"}} \
    -Dapiml.security.x509.externalMapperUser=${ZWE_configs_apiml_security_x509_externalMapperUser:-${ZWE_components_gateway_apiml_security_x509_externalMapperUser:-${ZWE_zowe_setup_security_users_zowe:-ZWESVUSR}}} \
    -Dapiml.security.x509.registry.allowedUsers=${ZWE_configs_apiml_security_x509_registry_allowedUsers:-${ZWE_components_gateway_apiml_security_x509_registry_allowedUsers:-}} \
    -Dapiml.security.zosmf.applid=${ZWE_zOSMF_applId:-IZUDFLT} \
    -Dapiml.service.apimlId=${ZWE_configs_apimlId:-${ZWE_components_gateway_apimlId:-}} \
    -Dapiml.service.corsAllowedMethods=${ZWE_configs_apiml_service_corsAllowedMethods:-${ZWE_components_gateway_apiml_service_corsAllowedMethods:-GET,HEAD,POST,PATCH,DELETE,PUT,OPTIONS}} \
    -Dapiml.service.corsEnabled=${ZWE_configs_apiml_service_corsEnabled:-${ZWE_components_gateway_apiml_service_corsEnabled:-false}} \
    -Dapiml.service.corsDefaultAllowedOrigins=${ZWE_configs_apiml_service_corsDefaultAllowedOrigins:-${ZWE_components_gateway_apiml_service_corsDefaultAllowedOrigins:-}} \
    -Dapiml.service.corsDefaultAllowedHeaders=${ZWE_configs_apiml_service_corsDefaultAllowedHeaders:-${ZWE_components_gateway_apiml_service_corsDefaultAllowedHeaders:-}} \
    -Dapiml.service.forwardClientCertEnabled=${ZWE_configs_apiml_security_x509_enabled:-${ZWE_components_gateway_apiml_security_x509_enabled:-false}} \
    -Dapiml.service.hostname=${ZWE_haInstance_hostname:-localhost} \
    -Dapiml.service.port=${APIML_SERVICE_PORT} \
    -Dapiml.service.ssl.ciphers=${ZWE_configs_apiml_service_ssl_ciphers:-${client_ciphers}} \
    -Dapiml.service.ssl.enabled-protocols=${ZWE_configs_apiml_service_ssl_enabled_protocols:-${client_enabled_protocols}} \
    -Dapiml.service.ssl.key-alias="${client_key_alias}" \
    -Dapiml.service.ssl.key-password="${client_key_pass}" \
    -Dapiml.service.ssl.key-store-password="${client_keystore_pass}" \
    -Dapiml.service.ssl.key-store-type="${client_keystore_type}" \
    -Dapiml.service.ssl.key-store="${client_keystore_location}" \
    -Dapiml.service.ssl.protocol=${ZWE_configs_apiml_service_ssl_protocol:-${server_protocol}} \
    -Dapiml.service.ssl.trust-store-password="${client_truststore_pass}" \
    -Dapiml.service.ssl.trust-store-type="${client_truststore_type}" \
    -Dapiml.service.ssl.trust-store="${client_truststore_location}" \
    -Dapiml.service.ssl.trust-store-required=${ZWE_configs_apiml_service_ssl_trust_store_required:-false} \
    -Dapiml.zoweManifest=${ZWE_zowe_runtimeDirectory}/manifest.json \
    -Dcaching.storage.infinispan.initialHosts=${ZWE_configs_apiml_storage_infinispan_initialHosts:-${ZWE_configs_storage_infinispan_initialHosts:-${ZWE_components_caching_service_storage_infinispan_initialHosts:-}}} \
    -Dcaching.storage.infinispan.standalone=${ZWE_configs_apiml_storage_infinispan_standalone:-${ZWE_configs_storage_infinispan_standalone:-${ZWE_components_caching_service_storage_infinispan_standalone:-false}}} \
    -Dcaching.storage.mode=${ZWE_configs_apiml_storage_mode:-${ZWE_configs_storage_mode:-${ZWE_components_caching_service_storage_mode:-infinispan}}} \
    -Dcaching.storage.maxQueryKeys=${ZWE_configs_apiml_storage_maxQueryKeys:-${ZWE_configs_storage_maxQueryKeys:-${ZWE_components_caching_service_storage_maxQueryKeys:-66}}} \
    -Dcaching.storage.infinispan.distributedSyncTimeoutSecs=${ZWE_configs_apiml_storage_infinispan_distributedSyncTimeoutSecs:-${ZWE_configs_storage_infinispan_distributedSyncTimeoutSecs:-${ZWE_components_caching_service_storage_infinispan_distributedSyncTimeoutSecs:-360}}} \
    -Dcaching.storage.infinispan.numSegments=${ZWE_configs_apiml_storage_infinispan_numSegments:-${ZWE_configs_storage_infinispan_numSegments:-${ZWE_components_caching_service_storage_infinispan_numSegments:-256}}} \
    -Dcaching.storage.infinispan.revocationStore.maxCount=${ZWE_configs_apiml_storage_infinispan_revocationStore_maxCount:-${ZWE_configs_storage_infinispan_revocationStore_maxCount:-${ZWE_components_caching_service_storage_infinispan_revocationStore_maxCount:-100000}}} \
    -Dcaching.storage.infinispan.revocationStore.sizeWarningThreshold=${ZWE_configs_apiml_storage_infinispan_revocationStore_sizeWarningThreshold:-${ZWE_configs_storage_infinispan_revocationStore_sizeWarningThreshold:-${ZWE_components_caching_service_storage_infinispan_revocationStore_sizeWarningThreshold:-50000}}} \
    -Dapiml.registry.client.serviceUrl.defaultZone=${ZWE_DISCOVERY_SERVICES_LIST} \
    -Dapiml.registry.ownership.mapping="${ZWE_configs_apiml_registry_ownership_mapping:-}" \
    -Dapiml.registry.ownership.mode=${ZWE_configs_apiml_registry_ownership_mode:-warn} \
    -Dapiml.registry.ownership.peers="${ZWE_configs_apiml_registry_ownership_peers:-}" \
    -Dfile.encoding=UTF-8 \
    -Dibm.serversocket.recover=true \
    -Djava.io.tmpdir=${TMPDIR:-/tmp} \
    -Djava.library.path=${LIBPATH} \
    -Djava.protocol.handler.pkgs=com.ibm.crypto.provider \
    -Djavax.net.debug=${ZWE_configs_sslDebug:-${ZWE_components_gateway_sslDebug:-${ZWE_components_discovery_sslDebug:-""}}} \
    -Djdk.tls.client.cipherSuites=${client_ciphers} \
    -Djgroups.bind.address=${ZWE_configs_apiml_storage_infinispan_jgroups_host:-${ZWE_configs_storage_infinispan_jgroups_host:-${ZWE_components_caching_service_storage_infinispan_jgroups_host:-${ZWE_haInstance_hostname:-localhost}}}} \
    -Djgroups.bind.port=${ZWE_configs_apiml_storage_infinispan_jgroups_port:-${ZWE_configs_storage_infinispan_jgroups_port:-${ZWE_components_caching_service_storage_infinispan_jgroups_port:-7600}}} \
    -Djgroups.keyExchange.port=${ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_port:-${ZWE_configs_storage_infinispan_jgroups_keyExchange_port:-${ZWE_components_caching_service_storage_infinispan_jgroups_keyExchange_port:-7601}}} \
    -Djgroups.keyExchange.socketTimeout=${ZWE_configs_apiml_storage_infinispan_jgroups_keyExchange_socketTimeout:-${ZWE_configs_storage_infinispan_jgroups_keyExchange_socketTimeout:-${ZWE_components_caching_service_storage_infinispan_jgroups_keyExchange_socketTimeout:-5000}}} \
    -Djgroups.tcp.diag.enabled=${ZWE_configs_apiml_storage_infinispan_jgroups_tcp_diag_enabled:-${ZWE_configs_storage_infinispan_jgroups_tcp_diag_enabled:-${ZWE_components_caching_service_storage_infinispan_jgroups_tcp_diag_enabled:-false}}} \
    ${LOADER_PATH_OPTS} \
    -Dotel.exporter.otlp.endpoint="${ZWE_configs_telemetry_exporter_endpoint:-http://localhost:4318}" \
    -Dotel.exporter.otlp.protocol="${ZWE_configs_telemetry_exporter_protocol:-http/protobuf}" \
    -Dotel.logs.exporter="${ZWE_configs_telemetry_logs_exporter:-otlp}" \
    -Dotel.metrics.exporter="${ZWE_configs_telemetry_metrics_exporter:-otlp}" \
    -Dotel.sdk.disabled=${DISABLE_OTEL} \
    -Dotel.traces.exporter="${ZWE_configs_telemetry_traces_exporter:-otlp}" \
    -Dserver.address=${ZWE_configs_zowe_network_server_listenAddresses:-${ZWE_zowe_network_server_listenAddresses:-"0.0.0.0"}} \
    -Dserver.maxConnectionsPerRoute=${ZWE_configs_server_maxConnectionsPerRoute:-${ZWE_components_gateway_server_maxConnectionsPerRoute:-100}} \
    -Dserver.maxTotalConnections=${ZWE_configs_server_maxTotalConnections:-${ZWE_components_gateway_server_maxTotalConnections:-1000}} \
    -Dserver.ssl.ciphers=${server_ciphers} \
    -Dserver.ssl.enabled-protocols=${server_enabled_protocols} \
    -Dserver.ssl.enabled=${ZWE_configs_server_ssl_enabled:-${ZWE_components_gateway_server_ssl_enabled:-${ZWE_components_discovery_server_ssl_enabled:-true}}} \
    -Dserver.ssl.keyAlias="${key_alias}" \
    -Dserver.ssl.keyPassword="${key_pass}" \
    -Dserver.ssl.keyStore="${keystore_location}" \
    -Dserver.ssl.keyStorePassword="${keystore_pass}" \
    -Dserver.ssl.keyStoreType="${keystore_type}" \
    -Dserver.ssl.protocol=${server_protocol} \
    -Dserver.ssl.trustStore="${truststore_location}" \
    -Dserver.ssl.trustStorePassword="${truststore_pass}" \
    -Dserver.ssl.trustStoreType="${truststore_type}" \
    -Dserver.webSocket.asyncWriteTimeout=${ZWE_configs_server_webSocket_asyncWriteTimeout:-${ZWE_components_gateway_server_webSocket_asyncWriteTimeout:-60000}} \
    -Dserver.webSocket.connectTimeout=${ZWE_configs_server_webSocket_connectTimeout:-${ZWE_components_gateway_server_webSocket_connectTimeout:-45000}} \
    -Dserver.webSocket.maxIdleTimeout=${ZWE_configs_server_webSocket_maxIdleTimeout:-${ZWE_components_gateway_server_webSocket_maxIdleTimeout:-3600000}} \
    -Dspring.cloud.gateway.server.webflux.httpclient.websocket.max-frame-payload-length=${ZWE_configs_server_webSocket_requestBufferSize:-${ZWE_components_gateway_server_webSocket_requestBufferSize:-8192}} \
    -Dspring.profiles.active=${ZWE_configs_spring_profiles_active:-} \
    -jar "${JAR_FILE}" &

pid=$!
echo "pid=${pid}"

wait %1
