#!/usr/bin/env bats

################################################################################
# BATS tests for APIML start.sh and related scripts
# Check README.MD in PROJECT_ROOT}/scripts
# To run these tests:
#   1. Install BATS: brew install bats-core (macOS) or apt install bats (Linux)
#   2. Run: bats scripts/test/start_test.bats
#
# SPDX-License-Identifier: EPL-2.0
################################################################################

# Setup function runs before each test
setup() {
    # Get the project root directory
    BATS_TEST_DIRNAME="$(cd "$(dirname "$BATS_TEST_FILENAME")" && pwd)"
    PROJECT_ROOT="$(cd "${BATS_TEST_DIRNAME}/../../../" && pwd)"
    APIML_DIR="${PROJECT_ROOT}/apiml-package/src/main/resources/bin"

    # Create a temporary directory for test artifacts
    TEST_TEMP_DIR="$(mktemp -d)"

    export LAUNCH_COMPONENT="${TEST_TEMP_DIR}"

    # Set up minimal required environment variables for sourcing scripts
    export ZWE_java_home="${TEST_TEMP_DIR}/java"
    mkdir -p "${ZWE_java_home}/bin"

    # Create a mock java binary that returns version info
    cat > "${ZWE_java_home}/bin/java" << 'MOCK_JAVAP'
#!/bin/bash
# bash required to safely capture arguments
FULL_COMMAND=$(printf '%q ' "$0" "$@")

echo "Java command executed: $FULL_COMMAND"
MOCK_JAVAP
    chmod +x "${ZWE_java_home}/bin/java"

    export ZWE_zowe_workspaceDirectory="${TEST_TEMP_DIR}/workspace"
    export ZWE_zowe_runtimeDirectory="${TEST_TEMP_DIR}/runtime"
    export ZWE_zowe_logDirectory="${TEST_TEMP_DIR}/logs"
    export ZWE_STATIC_DEFINITIONS_DIR="${TEST_TEMP_DIR}/static-defs"
    export ZWE_zowe_certificate_keystore_file="${TEST_TEMP_DIR}/keystore.p12"
    export ZWE_zowe_certificate_keystore_password="password"
    export ZWE_zowe_certificate_keystore_alias="localhost"
    export ZWE_zowe_certificate_truststore_file="${TEST_TEMP_DIR}/truststore.p12"
    export ZWE_zowe_certificate_truststore_password="password"
    export ZWE_zowe_externalDomains_0="localhost"
    export ZWE_zowe_externalPort="7554"
    export ZWE_zowe_job_prefix="ZWE"

    # Create necessary directories
    mkdir -p "${ZWE_zowe_workspaceDirectory}"
    mkdir -p "${ZWE_zowe_runtimeDirectory}"
    mkdir -p "${ZWE_zowe_logDirectory}"
}

# Teardown function runs after each test
teardown() {
    # Clean up temporary directory
    if [ -n "${TEST_TEMP_DIR}" ] && [ -d "${TEST_TEMP_DIR}" ]; then
        rm -rf "${TEST_TEMP_DIR}"
    fi

    # Unset test environment variables
    unset ATTLS_SERVER_ENABLED
    unset ATTLS_CLIENT_ENABLED
    unset CMMN_LB
    unset JVM_SECURITY_PROPERTIES_OVERRIDE
    unset LIBRARY_PATH
    unset ZWE_components_discovery_port
    unset ZWE_components_gateway_debug
    unset ZWE_configs_certificate_keystore_file
    unset ZWE_configs_certificate_keystore_type
    unset ZWE_configs_certificate_truststore_file
    unset ZWE_configs_debug
    unset ZWE_configs_jvm_Xss
    unset ZWE_configs_jvm_Xmn
    unset ZWE_configs_jvm_XX_UseG1GC
    unset ZWE_configs_jvm_XX_MaxGCPauseMillis
    unset ZWE_configs_jvm_Dmy_custom_property
    unset ZWE_configs_jvm_Denable_feature
    unset ZWE_configs_logging_debug
    unset ZWE_configs_logging_debug_gateway
    unset ZWE_configs_logging_debug_authentication
    unset ZWE_configs_logging_debug_discovery
    unset ZWE_configs_logging_debug_caching
    unset ZWE_configs_logging_debug_catalog
    unset ZWE_configs_logging_debug_wiretap
    unset ZWE_configs_logging_toFile_enabled
    unset ZWE_configs_logging_toFile_debugOnly
    unset ZWE_configs_spring_profiles_active
    unset ZWE_DISCOVERY_SERVICES_LIST
    unset ZWE_haInstance_hostname
    unset ZWE_java_home
    unset ZWE_zowe_certificate_keystore_type
    unset ZWE_zowe_verifyCertificates
    unset ZWE_zowe_network_server_tls_attls
    unset ZWE_zowe_network_client_tls_attls
}

################################################################################
# Tests for start.sh
################################################################################

# Capture the actual arguments supplied to Java without inheriting local configuration.
capture_mapping_arguments() {
    cat > "${ZWE_java_home}/bin/java" << 'MOCK_JAVA'
#!/bin/sh
printf '%s\n' "$@" > "${JAVA_ARGUMENTS_FILE}"
MOCK_JAVA
    cd "${PROJECT_ROOT}"
    run env -i PATH="${PATH}" \
        JAVA_ARGUMENTS_FILE="${TEST_TEMP_DIR}/java-arguments" \
        LAUNCH_COMPONENT="${TEST_TEMP_DIR}" \
        ZWE_java_home="${ZWE_java_home}" \
        "$@" "${APIML_DIR}/start.sh"
    [ "$status" -eq 0 ]
    [ -f "${TEST_TEMP_DIR}/java-arguments" ]
}

assert_mapping_argument() {
    grep -Fxq -- "-D$1=$2" "${TEST_TEMP_DIR}/java-arguments"
}

catalog_settings() {
    local prefix="$1"
    CATALOG_SETTINGS=(
        "${prefix}_customStyle_backgroundColor=#003366"
        "${prefix}_customStyle_docLink=https://example.org/docs"
        "${prefix}_customStyle_fontFamily=Arial"
        "${prefix}_customStyle_headerColor=#112233"
        "${prefix}_customStyle_logo=/brand/logo.svg"
        "${prefix}_customStyle_textColor=#445566"
        "${prefix}_customStyle_titlesColor=#778899"
        "${prefix}_hide_serviceInfo=true"
        "${prefix}_search_cache_failureTtlSeconds=45"
        "${prefix}_search_cache_maximumSize=321"
        "${prefix}_search_cache_timeoutSeconds=7"
        "${prefix}_search_cache_ttlSeconds=90"
        "${prefix}_search_maximumOperationsPerService=3"
        "${prefix}_search_maximumResults=25"
        "${prefix}_search_timeoutSeconds=6"
    )
}

assert_catalog_settings() {
    assert_mapping_argument apiml.catalog.customStyle.backgroundColor '#003366'
    assert_mapping_argument apiml.catalog.customStyle.docLink https://example.org/docs
    assert_mapping_argument apiml.catalog.customStyle.fontFamily Arial
    assert_mapping_argument apiml.catalog.customStyle.headerColor '#112233'
    assert_mapping_argument apiml.catalog.customStyle.logo /brand/logo.svg
    assert_mapping_argument apiml.catalog.customStyle.textColor '#445566'
    assert_mapping_argument apiml.catalog.customStyle.titlesColor '#778899'
    assert_mapping_argument apiml.catalog.hide.serviceInfo true
    assert_mapping_argument apiml.catalog.search.cache.failureTtlSeconds 45
    assert_mapping_argument apiml.catalog.search.cache.maximumSize 321
    assert_mapping_argument apiml.catalog.search.cache.timeoutSeconds 7
    assert_mapping_argument apiml.catalog.search.cache.ttlSeconds 90
    assert_mapping_argument apiml.catalog.search.maximumOperationsPerService 3
    assert_mapping_argument apiml.catalog.search.maximumResults 25
    assert_mapping_argument apiml.catalog.search.timeoutSeconds 6
}

@test "apiml-start: Catalog mappings use the api-catalog component settings" {
    catalog_settings ZWE_components_api_catalog_apiml_catalog
    capture_mapping_arguments "${CATALOG_SETTINGS[@]}"
    assert_catalog_settings
}

@test "apiml-start: Catalog mappings fall back to APIML settings" {
    catalog_settings ZWE_configs_apiml_catalog
    capture_mapping_arguments "${CATALOG_SETTINGS[@]}"
    assert_catalog_settings
}

@test "apiml-start: Catalog component mappings override APIML settings including explicit false" {
    catalog_settings ZWE_components_api_catalog_apiml_catalog
    capture_mapping_arguments "${CATALOG_SETTINGS[@]}" \
        ZWE_configs_apiml_catalog_customStyle_logo=/fallback/logo.svg \
        ZWE_configs_apiml_catalog_hide_serviceInfo=true \
        ZWE_components_api_catalog_apiml_catalog_hide_serviceInfo=false
    assert_mapping_argument apiml.catalog.customStyle.logo /brand/logo.svg
    assert_mapping_argument apiml.catalog.hide.serviceInfo false
}

@test "apiml-start: Catalog search mappings default when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.catalog.search.cache.failureTtlSeconds 30
    assert_mapping_argument apiml.catalog.search.cache.maximumSize 200
    assert_mapping_argument apiml.catalog.search.cache.timeoutSeconds 5
    assert_mapping_argument apiml.catalog.search.cache.ttlSeconds 60
    assert_mapping_argument apiml.catalog.search.maximumOperationsPerService 10
    assert_mapping_argument apiml.catalog.search.maximumResults 50
    assert_mapping_argument apiml.catalog.search.timeoutSeconds 8
}

@test "apiml-start: empty Catalog search component settings fall through to APIML settings" {
    capture_mapping_arguments \
        ZWE_components_api_catalog_apiml_catalog_search_maximumResults= \
        ZWE_components_api_catalog_apiml_catalog_search_cache_ttlSeconds= \
        ZWE_components_api_catalog_apiml_catalog_search_timeoutSeconds= \
        ZWE_configs_apiml_catalog_search_maximumResults=25 \
        ZWE_configs_apiml_catalog_search_cache_ttlSeconds=90 \
        ZWE_configs_apiml_catalog_search_timeoutSeconds=6
    assert_mapping_argument apiml.catalog.search.maximumResults 25
    assert_mapping_argument apiml.catalog.search.cache.ttlSeconds 90
    assert_mapping_argument apiml.catalog.search.timeoutSeconds 6
}

mcp_discovery_settings() {
    local prefix="$1"
    MCP_DISCOVERY_SETTINGS=(
        "${prefix}_mcp_discovery_certificate_keyAlias=mcpuser"
        "${prefix}_mcp_discovery_certificate_keystore=/brand/mcp.keystore.p12"
        "${prefix}_mcp_discovery_certificate_keystorePassword=mcpsecret"
        "${prefix}_mcp_discovery_certificate_keystoreType=PKCS12"
        "${prefix}_mcp_discovery_enabled=true"
        "${prefix}_mcp_discovery_refreshInterval=5m"
    )
}

assert_mcp_discovery_settings() {
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keyAlias mcpuser
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keystore /brand/mcp.keystore.p12
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keystorePassword mcpsecret
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keystoreType PKCS12
    assert_mapping_argument apiml.catalog.mcp.discovery.enabled true
    assert_mapping_argument apiml.catalog.mcp.discovery.refreshInterval 5m
}

@test "apiml-start: Catalog MCP discovery mappings use the api-catalog component settings" {
    mcp_discovery_settings ZWE_components_api_catalog_apiml_catalog
    capture_mapping_arguments "${MCP_DISCOVERY_SETTINGS[@]}"
    assert_mcp_discovery_settings
}

@test "apiml-start: Catalog MCP discovery mappings fall back to APIML settings" {
    mcp_discovery_settings ZWE_configs_apiml_catalog
    capture_mapping_arguments "${MCP_DISCOVERY_SETTINGS[@]}"
    assert_mcp_discovery_settings
}

@test "apiml-start: Catalog MCP discovery component mappings override APIML settings" {
    mcp_discovery_settings ZWE_components_api_catalog_apiml_catalog
    capture_mapping_arguments "${MCP_DISCOVERY_SETTINGS[@]}" \
        ZWE_configs_apiml_catalog_mcp_discovery_enabled=false \
        ZWE_configs_apiml_catalog_mcp_discovery_refreshInterval=30m \
        ZWE_configs_apiml_catalog_mcp_discovery_certificate_keyAlias=fallbackalias
    assert_mapping_argument apiml.catalog.mcp.discovery.enabled true
    assert_mapping_argument apiml.catalog.mcp.discovery.refreshInterval 5m
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keyAlias mcpuser
}

@test "apiml-start: Catalog MCP discovery mappings retain defaults when unset" {
    capture_mapping_arguments \
        ZWE_configs_certificate_keystore_file=/brand/catalog.p12 \
        ZWE_configs_certificate_keystore_password=catalogsecret \
        ZWE_configs_certificate_keystore_type=PKCS12
    assert_mapping_argument apiml.catalog.mcp.discovery.enabled false
    assert_mapping_argument apiml.catalog.mcp.discovery.refreshInterval 10m
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keystore /brand/catalog.p12
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keystorePassword catalogsecret
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keystoreType PKCS12
    assert_mapping_argument apiml.catalog.mcp.discovery.certificate.keyAlias ''
}

@test "apiml-start: registry mappings use Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_gateway_registry_maxSimultaneousRequests=73 \
        ZWE_components_gateway_apiml_gateway_registry_refreshIntervalMs=9876 \
        ZWE_components_gateway_apiml_gateway_registry_metadataKeyAllowList=audit.key,example.key
    assert_mapping_argument apiml.gateway.maxSimultaneousRequests 73
    assert_mapping_argument apiml.gateway.refresh-interval-ms 9876
    assert_mapping_argument apiml.gateway.registry.metadata-key-allow-list audit.key,example.key
}

@test "apiml-start: registry mappings fall back to APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_gateway_registry_maxSimultaneousRequests=51 \
        ZWE_configs_apiml_gateway_registry_refreshIntervalMs=8765 \
        ZWE_configs_apiml_gateway_registry_metadataKeyAllowList=apiml.key
    assert_mapping_argument apiml.gateway.maxSimultaneousRequests 51
    assert_mapping_argument apiml.gateway.refresh-interval-ms 8765
    assert_mapping_argument apiml.gateway.registry.metadata-key-allow-list apiml.key
}

@test "apiml-start: Gateway registry mappings take precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_gateway_registry_maxSimultaneousRequests=73 \
        ZWE_components_gateway_apiml_gateway_registry_refreshIntervalMs=9876 \
        ZWE_components_gateway_apiml_gateway_registry_metadataKeyAllowList=gateway.key \
        ZWE_configs_apiml_gateway_registry_maxSimultaneousRequests=51 \
        ZWE_configs_apiml_gateway_registry_refreshIntervalMs=8765 \
        ZWE_configs_apiml_gateway_registry_metadataKeyAllowList=apiml.key
    assert_mapping_argument apiml.gateway.maxSimultaneousRequests 73
    assert_mapping_argument apiml.gateway.refresh-interval-ms 9876
    assert_mapping_argument apiml.gateway.registry.metadata-key-allow-list gateway.key
}

@test "apiml-start: Catalog and registry mappings retain defaults when unset" {
    capture_mapping_arguments
    for setting in backgroundColor docLink fontFamily headerColor logo textColor titlesColor; do
        assert_mapping_argument "apiml.catalog.customStyle.${setting}" ''
    done
    assert_mapping_argument apiml.catalog.hide.serviceInfo false
    assert_mapping_argument apiml.gateway.maxSimultaneousRequests 20
    assert_mapping_argument apiml.gateway.refresh-interval-ms 30000
    assert_mapping_argument apiml.gateway.registry.metadata-key-allow-list ''
}

@test "apiml-start: When apiml.debug=true, then debug profile is active and logging to file enabled" {
    export ZWE_configs_debug=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.debug=true, then feature level debug is overridden" {
    export ZWE_configs_debug=true
    export ZWE_configs_logging_debug_gateway=true
    export ZWE_configs_logging_debug_authentication=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.debug=false, then feature level debug is enabled" {
    export ZWE_configs_logging_debug_gateway=true
    export ZWE_configs_logging_debug_authentication=true
    export ZWE_configs_logging_debug_discovery=true
    export ZWE_configs_logging_debug_caching=true
    export ZWE_configs_logging_debug_catalog=true
    export ZWE_configs_logging_debug_wiretap=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-gateway,debug-discovery,debug-authentication,debug-caching,debug-catalog,debug-wiretap" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.debug is unset, then feature level debug is enabled" {
    export ZWE_configs_logging_debug_gateway=true
    export ZWE_configs_logging_debug_authentication=true
    export ZWE_configs_logging_debug_discovery=true
    export ZWE_configs_logging_debug_caching=true
    export ZWE_configs_logging_debug_catalog=true
    export ZWE_configs_logging_debug_wiretap=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-gateway,debug-discovery,debug-authentication,debug-caching,debug-catalog,debug-wiretap" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.logging.logging.debug.gateway=true, then gateway debug is enabled" {
    export ZWE_configs_logging_debug_gateway=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-gateway" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.logging.logging.debug.discovery=true, then discovery debug is enabled" {
    export ZWE_configs_logging_debug_discovery=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-discovery" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.logging.logging.debug.authentication=true, then authentication debug is enabled" {
    export ZWE_configs_logging_debug_authentication=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-authentication" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.logging.logging.debug.caching=true, then caching debug is enabled" {
    export ZWE_configs_logging_debug_caching=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-caching" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.logging.logging.debug.catalog=true, then catalog debug is enabled" {
    export ZWE_configs_logging_debug_catalog=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-catalog" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.logging.logging.debug combination is enabled, then the features level debug are enabled" {
    export ZWE_configs_logging_debug_gateway=false
    export ZWE_configs_logging_debug_authentication=true
    export ZWE_configs_logging_debug_discovery=false
    export ZWE_configs_logging_debug_caching=true
    export ZWE_configs_logging_debug_catalog=false
    export ZWE_configs_logging_debug_wiretap=false
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-authentication,debug-caching" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: When apiml.logging.logging.toFile.enabled=true, then the property is set and no message about debugOnly" {
    export ZWE_configs_logging_toFile_enabled=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]

    [[ ! "$output" =~ "APIML logging debug only to file was enabled, but logging to file disabled. The option is ignored." ]]
}

@test "apiml-start: When When apiml.logging.logging.toFile.enabled=false, then property is set and no message about debugOnly" {
    export ZWE_configs_logging_toFile_enabled=false

    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${logToFile}" = "false" ]
    [ "${onlyDebugToFile}" = "false" ]

    [[ ! "$output" =~ "APIML logging debug only to file was enabled, but logging to file disabled. The option is ignored." ]]
}

@test "apiml-start: When When apiml.logging.logging.toFile.debugOnly=true, then print a message and disable both" {
    export ZWE_configs_logging_toFile_debugOnly=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${logToFile}" = "false" ]
    [ "${onlyDebugToFile}" = "false" ]

    [[ "$output" =~ "APIML logging debug only to file was enabled, but logging to file disabled. The option is ignored." ]]
}

@test "apiml-start: When apiml logging to file is enabled and debugOnly enabled, then no message about debugOnly" {
    export ZWE_configs_logging_toFile_enabled=true
    export ZWE_configs_logging_toFile_debugOnly=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "true" ]

    [[ ! "$output" =~ "APIML logging debug only to file was enabled, but logging to file disabled. The option is ignored." ]]
}



@test "apiml-start: Default configuration: info, no file" {
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info" ]
    [ "${logToFile}" = "false" ]
    [ "${onlyDebugToFile}" = "false" ]
}

@test "apiml-start: Common configuration: debug enabled with logging debug to file only" {
    export ZWE_configs_debug=true
    export ZWE_configs_logging_toFile_debugOnly=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "true" ]
}

@test "apiml-start: Common configuration: gateway and authentication debug with logging debug to file only" {
    export ZWE_configs_logging_debug_gateway=true
    export ZWE_configs_logging_debug_authentication=true
    export ZWE_configs_logging_toFile_debugOnly=true
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')

    [ "${profiles}" = "info,debug-common,debug-gateway,debug-authentication" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "true" ]
}

@test "apiml-start: When apiml.debug not set and single logger level is overridden, then property is set" {
    export ZWE_configs_logging_loggerLevels=org.zowe.apiml.security.HttpsFactory=TRACE
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')
    loggersLevel=$(printf '%s\n' "$output" | tr ' ' '\n' | grep -- '-Dlogging.level' | tr '\n' ' ')

    [ "${profiles}" = "info" ]
    [ "${logToFile}" = "false" ]
    [ "${onlyDebugToFile}" = "false" ]
    [ "${loggersLevel}" = "-Dlogging.level.org.zowe.apiml.security.HttpsFactory=TRACE " ]
}

@test "apiml-start: When apiml.debug not set and multiple logger level is overridden, then property is set" {
    export ZWE_configs_logging_loggerLevels=org.zowe.apiml.security.HttpsFactory=TRACE,org.zowe.apiml.security.HttpsFactory=ERROR,org.apache.http=INFO
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')
    loggersLevel=$(printf '%s\n' "$output" | tr ' ' '\n' | grep -- '-Dlogging.level' | tr '\n' ' ')

    [ "${profiles}" = "info" ]
    [ "${logToFile}" = "false" ]
    [ "${onlyDebugToFile}" = "false" ]
    [ "${loggersLevel}" = "-Dlogging.level.org.zowe.apiml.security.HttpsFactory=TRACE -Dlogging.level.org.zowe.apiml.security.HttpsFactory=ERROR -Dlogging.level.org.apache.http=INFO " ]
}

@test "apiml-start: When apiml.debug=true and multiple logger level is overridden, then property is set" {
    export ZWE_configs_debug=true
    export ZWE_configs_logging_loggerLevels=org.zowe.apiml.security.HttpsFactory=TRACE,org.zowe.apiml.security.HttpsFactory=ERROR,org.apache.http=INFO
    run "${APIML_DIR}/start.sh"

    [ "$status" -eq 0 ]

    profiles=$(printf '%s\n' "$output" | sed -n 's/.*-Dspring\.profiles\.active=\([^ "]*\).*/\1/p' | sed 's/\\,/,/g')
    logToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.enabled=\([^ "]*\).*/\1/p')
    onlyDebugToFile=$(printf '%s\n' "$output" | sed -n 's/.*-Dapiml\.logging\.toFile\.debugOnly=\([^ "]*\).*/\1/p')
    loggersLevel=$(printf '%s\n' "$output" | tr ' ' '\n' | grep -- '-Dlogging.level' | tr '\n' ' ')

    [ "${profiles}" = "info,debug" ]
    [ "${logToFile}" = "true" ]
    [ "${onlyDebugToFile}" = "false" ]
    [ "${loggersLevel}" = "-Dlogging.level.org.zowe.apiml.security.HttpsFactory=TRACE -Dlogging.level.org.zowe.apiml.security.HttpsFactory=ERROR -Dlogging.level.org.apache.http=INFO " ]
}

@test "apiml-start: JWT expiration defaults to 28800 seconds" {
    capture_mapping_arguments
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 28800
}

@test "apiml-start: JWT expiration uses the Gateway component setting" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds=3600
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 3600
}

@test "apiml-start: JWT expiration falls back to the APIML component setting" {
    capture_mapping_arguments \
        ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds=1800
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 1800
}

@test "apiml-start: Gateway JWT expiration takes precedence over APIML setting" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds=3600 \
        ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds=1800
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 3600
}

@test "apiml-start: empty Gateway JWT expiration falls back to the APIML setting" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds= \
        ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds=1800
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 1800
}

@test "apiml-start: anonymous rate limit defaults and no trusted proxies" {
    capture_mapping_arguments
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousCapacity 100
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousTokens 100
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousRefillDuration 1
    assert_mapping_argument apiml.security.forwardHeader.trustedProxies ''
}

@test "apiml-start: rate limit and trusted proxy settings use Gateway overrides independently" {
    capture_mapping_arguments \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousCapacity=90 \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousTokens=20 \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousRefillDuration=3 \
        ZWE_configs_apiml_security_forwardHeader_trustedProxies=localhost \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousCapacity=50 \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousRefillDuration=7 \
        'ZWE_components_gateway_apiml_security_forwardHeader_trustedProxies=192[.]0[.]2[.](1|2)'
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousCapacity 50
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousTokens 20
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousRefillDuration 7
    assert_mapping_argument apiml.security.forwardHeader.trustedProxies '192[.]0[.]2[.](1|2)'
}

@test "gateway-start: standalone Gateway forwards anonymous rate limit settings" {
    APIML_DIR="${PROJECT_ROOT}/gateway-package/src/main/resources/bin"
    capture_mapping_arguments \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousCapacity=60 \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousTokens=15 \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousRefillDuration=4
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousCapacity 60
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousTokens 15
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousRefillDuration 4
}

@test "apiml-start: MCP mappings use Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_allowedMethods=tools/list,tools/call \
        ZWE_components_gateway_apiml_mcp_maxRequestBodySize=2048
    assert_mapping_argument apiml.mcp.allowedMethods tools/list,tools/call
    assert_mapping_argument apiml.mcp.maxRequestBodySize 2048
}

@test "apiml-start: MCP mappings fall back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_allowedMethods=tools/list \
        ZWE_configs_apiml_mcp_maxRequestBodySize=4096
    assert_mapping_argument apiml.mcp.allowedMethods tools/list
    assert_mapping_argument apiml.mcp.maxRequestBodySize 4096
}

@test "apiml-start: Gateway MCP mappings take precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_allowedMethods=tools/list \
        ZWE_components_gateway_apiml_mcp_maxRequestBodySize=2048 \
        ZWE_configs_apiml_mcp_allowedMethods=tools/call \
        ZWE_configs_apiml_mcp_maxRequestBodySize=4096
    assert_mapping_argument apiml.mcp.allowedMethods tools/list
    assert_mapping_argument apiml.mcp.maxRequestBodySize 2048
}

@test "apiml-start: MCP mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.allowedMethods ''
    assert_mapping_argument apiml.mcp.maxRequestBodySize 1048576
}

@test "apiml-start: MCP response size mapping uses Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_maxResponseBodySize=65536
    assert_mapping_argument apiml.mcp.maxResponseBodySize 65536
}

@test "apiml-start: MCP response size mapping falls back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_maxResponseBodySize=131072
    assert_mapping_argument apiml.mcp.maxResponseBodySize 131072
}

@test "apiml-start: MCP response size mapping retains the default when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.maxResponseBodySize 10485760
}

@test "apiml-start: MCP authorization mapping uses Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_authorization_enabled=true
    assert_mapping_argument apiml.mcp.authorization.enabled true
}

@test "apiml-start: MCP authorization mapping falls back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_authorization_enabled=true
    assert_mapping_argument apiml.mcp.authorization.enabled true
}

@test "apiml-start: MCP authorization mapping is disabled by default" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.authorization.enabled false
}

@test "apiml-start: MCP aggregation mappings use Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_aggregation_enabled=true \
        ZWE_components_gateway_apiml_mcp_aggregation_sessionTimeout=15m \
        ZWE_components_gateway_apiml_mcp_aggregation_maxSessions=50 \
        ZWE_components_gateway_apiml_mcp_aggregation_separator=- \
        ZWE_components_gateway_apiml_mcp_aggregation_backendTimeout=5s
    assert_mapping_argument apiml.mcp.aggregation.enabled true
    assert_mapping_argument apiml.mcp.aggregation.sessionTimeout 15m
    assert_mapping_argument apiml.mcp.aggregation.maxSessions 50
    assert_mapping_argument apiml.mcp.aggregation.separator -
    assert_mapping_argument apiml.mcp.aggregation.backendTimeout 5s
}

@test "apiml-start: MCP aggregation mappings fall back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_aggregation_enabled=true \
        ZWE_configs_apiml_mcp_aggregation_sessionTimeout=20m \
        ZWE_configs_apiml_mcp_aggregation_maxSessions=75 \
        ZWE_configs_apiml_mcp_aggregation_separator=. \
        ZWE_configs_apiml_mcp_aggregation_backendTimeout=8s
    assert_mapping_argument apiml.mcp.aggregation.enabled true
    assert_mapping_argument apiml.mcp.aggregation.sessionTimeout 20m
    assert_mapping_argument apiml.mcp.aggregation.maxSessions 75
    assert_mapping_argument apiml.mcp.aggregation.separator .
    assert_mapping_argument apiml.mcp.aggregation.backendTimeout 8s
}

@test "apiml-start: Gateway MCP aggregation mappings take precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_aggregation_enabled=true \
        ZWE_components_gateway_apiml_mcp_aggregation_maxSessions=50 \
        ZWE_configs_apiml_mcp_aggregation_enabled=false \
        ZWE_configs_apiml_mcp_aggregation_maxSessions=75
    assert_mapping_argument apiml.mcp.aggregation.enabled true
    assert_mapping_argument apiml.mcp.aggregation.maxSessions 50
}

@test "apiml-start: MCP aggregation mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.aggregation.enabled false
    assert_mapping_argument apiml.mcp.aggregation.sessionTimeout 30m
    assert_mapping_argument apiml.mcp.aggregation.maxSessions 1000
    assert_mapping_argument apiml.mcp.aggregation.separator __
    assert_mapping_argument apiml.mcp.aggregation.backendTimeout 10s
}

@test "apiml-start: MCP delegation actor claim mapping uses Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_delegation_actorClaim=true
    assert_mapping_argument apiml.mcp.delegation.actorClaim true
}

@test "apiml-start: MCP delegation actor claim mapping falls back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_delegation_actorClaim=true
    assert_mapping_argument apiml.mcp.delegation.actorClaim true
}

@test "apiml-start: Gateway MCP delegation actor claim mapping takes precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_delegation_actorClaim=true \
        ZWE_configs_apiml_mcp_delegation_actorClaim=false
    assert_mapping_argument apiml.mcp.delegation.actorClaim true
}

@test "apiml-start: MCP delegation actor claim mapping retains its default when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.delegation.actorClaim false
}

@test "apiml-start: MCP limits mappings use Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_limits_enabled=true \
        ZWE_components_gateway_apiml_mcp_limits_callsPerMinute=25 \
        ZWE_components_gateway_apiml_mcp_limits_maxConcurrentCalls=4
    assert_mapping_argument apiml.mcp.limits.enabled true
    assert_mapping_argument apiml.mcp.limits.callsPerMinute 25
    assert_mapping_argument apiml.mcp.limits.maxConcurrentCalls 4
}

@test "apiml-start: MCP limits mappings fall back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_limits_enabled=true \
        ZWE_configs_apiml_mcp_limits_callsPerMinute=30 \
        ZWE_configs_apiml_mcp_limits_maxConcurrentCalls=5
    assert_mapping_argument apiml.mcp.limits.enabled true
    assert_mapping_argument apiml.mcp.limits.callsPerMinute 30
    assert_mapping_argument apiml.mcp.limits.maxConcurrentCalls 5
}

@test "apiml-start: Gateway MCP limits mappings take precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_limits_enabled=true \
        ZWE_components_gateway_apiml_mcp_limits_callsPerMinute=25 \
        ZWE_configs_apiml_mcp_limits_enabled=false \
        ZWE_configs_apiml_mcp_limits_callsPerMinute=30
    assert_mapping_argument apiml.mcp.limits.enabled true
    assert_mapping_argument apiml.mcp.limits.callsPerMinute 25
}

@test "apiml-start: MCP limits mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.limits.enabled false
    assert_mapping_argument apiml.mcp.limits.callsPerMinute 60
    assert_mapping_argument apiml.mcp.limits.maxConcurrentCalls 10
}

@test "apiml-start: MCP pinning mappings use Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_pinning_mode=enforce \
        ZWE_components_gateway_apiml_mcp_pinning_file=/var/pins/mcp-pins.json \
        ZWE_components_gateway_apiml_mcp_pinning_trustOnFirstUse=false
    assert_mapping_argument apiml.mcp.pinning.mode enforce
    assert_mapping_argument apiml.mcp.pinning.file /var/pins/mcp-pins.json
    assert_mapping_argument apiml.mcp.pinning.trustOnFirstUse false
}

@test "apiml-start: MCP pinning mappings fall back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_pinning_mode=warn \
        ZWE_configs_apiml_mcp_pinning_file=/var/pins/apiml-pins.json \
        ZWE_configs_apiml_mcp_pinning_trustOnFirstUse=false
    assert_mapping_argument apiml.mcp.pinning.mode warn
    assert_mapping_argument apiml.mcp.pinning.file /var/pins/apiml-pins.json
    assert_mapping_argument apiml.mcp.pinning.trustOnFirstUse false
}

@test "apiml-start: Gateway MCP pinning mappings take precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_pinning_mode=enforce \
        ZWE_components_gateway_apiml_mcp_pinning_file=/var/pins/gateway-pins.json \
        ZWE_configs_apiml_mcp_pinning_mode=warn \
        ZWE_configs_apiml_mcp_pinning_file=/var/pins/apiml-pins.json
    assert_mapping_argument apiml.mcp.pinning.mode enforce
    assert_mapping_argument apiml.mcp.pinning.file /var/pins/gateway-pins.json
}

@test "apiml-start: MCP pinning mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.pinning.mode off
    assert_mapping_argument apiml.mcp.pinning.file ""
    assert_mapping_argument apiml.mcp.pinning.trustOnFirstUse true
}

@test "apiml-start: MCP policy mappings use Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_policy_enabled=true \
        ZWE_components_gateway_apiml_mcp_policy_file=/var/policy/mcp-policy.yml
    assert_mapping_argument apiml.mcp.policy.enabled true
    assert_mapping_argument apiml.mcp.policy.file /var/policy/mcp-policy.yml
}

@test "apiml-start: MCP policy mappings fall back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_policy_enabled=true \
        ZWE_configs_apiml_mcp_policy_file=/var/policy/apiml-mcp-policy.yml
    assert_mapping_argument apiml.mcp.policy.enabled true
    assert_mapping_argument apiml.mcp.policy.file /var/policy/apiml-mcp-policy.yml
}

@test "apiml-start: Gateway MCP policy mappings take precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_policy_enabled=true \
        ZWE_components_gateway_apiml_mcp_policy_file=/var/policy/gateway-policy.yml \
        ZWE_configs_apiml_mcp_policy_enabled=false \
        ZWE_configs_apiml_mcp_policy_file=/var/policy/apiml-policy.yml
    assert_mapping_argument apiml.mcp.policy.enabled true
    assert_mapping_argument apiml.mcp.policy.file /var/policy/gateway-policy.yml
}

@test "apiml-start: MCP policy mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.policy.enabled false
    assert_mapping_argument apiml.mcp.policy.file ""
}

@test "apiml-start: MCP argument audit mappings use Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_audit_arguments_enabled=true \
        ZWE_components_gateway_apiml_mcp_audit_arguments_redactKeys=secret,password \
        ZWE_components_gateway_apiml_mcp_audit_arguments_maxValueLength=128 \
        ZWE_components_gateway_apiml_mcp_audit_arguments_maxLength=2048
    assert_mapping_argument apiml.mcp.audit.arguments.enabled true
    assert_mapping_argument apiml.mcp.audit.arguments.redactKeys secret,password
    assert_mapping_argument apiml.mcp.audit.arguments.maxValueLength 128
    assert_mapping_argument apiml.mcp.audit.arguments.maxLength 2048
}

@test "apiml-start: MCP argument audit mappings fall back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_audit_arguments_enabled=true \
        ZWE_configs_apiml_mcp_audit_arguments_redactKeys=apikey \
        ZWE_configs_apiml_mcp_audit_arguments_maxValueLength=64 \
        ZWE_configs_apiml_mcp_audit_arguments_maxLength=1024
    assert_mapping_argument apiml.mcp.audit.arguments.enabled true
    assert_mapping_argument apiml.mcp.audit.arguments.redactKeys apikey
    assert_mapping_argument apiml.mcp.audit.arguments.maxValueLength 64
    assert_mapping_argument apiml.mcp.audit.arguments.maxLength 1024
}

@test "apiml-start: Gateway MCP argument audit mappings take precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_audit_arguments_enabled=true \
        ZWE_components_gateway_apiml_mcp_audit_arguments_redactKeys=clientsecret \
        ZWE_components_gateway_apiml_mcp_audit_arguments_maxValueLength=32 \
        ZWE_configs_apiml_mcp_audit_arguments_enabled=false \
        ZWE_configs_apiml_mcp_audit_arguments_redactKeys=apikey \
        ZWE_configs_apiml_mcp_audit_arguments_maxValueLength=64
    assert_mapping_argument apiml.mcp.audit.arguments.enabled true
    assert_mapping_argument apiml.mcp.audit.arguments.redactKeys clientsecret
    assert_mapping_argument apiml.mcp.audit.arguments.maxValueLength 32
}

@test "apiml-start: MCP argument audit mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.audit.arguments.enabled false
    assert_mapping_argument apiml.mcp.audit.arguments.redactKeys "password,passwd,pwd,secret,token,apikey,authorization,cookie,credential,credentials,passphrase,pin,privatekey,clientsecret"
    assert_mapping_argument apiml.mcp.audit.arguments.maxValueLength 256
    assert_mapping_argument apiml.mcp.audit.arguments.maxLength 4096
}

@test "apiml-start: MCP OpenAPI cache TTL mapping uses Gateway component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_openapi_cacheTtl=5m
    assert_mapping_argument apiml.mcp.openapi.cacheTtl 5m
}

@test "apiml-start: MCP OpenAPI cache TTL mapping falls back to the APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_mcp_openapi_cacheTtl=15m
    assert_mapping_argument apiml.mcp.openapi.cacheTtl 15m
}

@test "apiml-start: Gateway MCP OpenAPI cache TTL mapping takes precedence over APIML settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_mcp_openapi_cacheTtl=5m \
        ZWE_configs_apiml_mcp_openapi_cacheTtl=15m
    assert_mapping_argument apiml.mcp.openapi.cacheTtl 5m
}

@test "apiml-start: MCP OpenAPI cache TTL mapping retains the default when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.mcp.openapi.cacheTtl 10m
}
