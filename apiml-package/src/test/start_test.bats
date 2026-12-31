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
    unset JVM_SECURITY_PROPERTIES_OVERRIDE
    unset LIBRARY_PATH
    unset ZWE_DISCOVERY_SHARED_LIBS
    unset ZWE_GATEWAY_SHARED_LIBS
    unset ZWE_components_discovery_port
    unset ZWE_components_gateway_debug
    unset ZWE_components_gateway_port
    unset ZWE_components_discovery_server_ssl_enabled
    unset ZWE_configs_port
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

@test "apiml-start: Catalog mappings from APIML settings override the api-catalog component settings including explicit false" {
    catalog_settings ZWE_components_api_catalog_apiml_catalog
    capture_mapping_arguments "${CATALOG_SETTINGS[@]}" \
        ZWE_configs_apiml_catalog_customStyle_logo=/apiml/logo.svg \
        ZWE_configs_apiml_catalog_hide_serviceInfo=false
    assert_mapping_argument apiml.catalog.customStyle.logo /apiml/logo.svg
    assert_mapping_argument apiml.catalog.hide.serviceInfo false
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

@test "apiml-start: APIML settings take precedence over Gateway registry component settings" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_gateway_registry_maxSimultaneousRequests=73 \
        ZWE_components_gateway_apiml_gateway_registry_refreshIntervalMs=9876 \
        ZWE_components_gateway_apiml_gateway_registry_metadataKeyAllowList=gateway.key \
        ZWE_configs_apiml_gateway_registry_maxSimultaneousRequests=51 \
        ZWE_configs_apiml_gateway_registry_refreshIntervalMs=8765 \
        ZWE_configs_apiml_gateway_registry_metadataKeyAllowList=apiml.key
    assert_mapping_argument apiml.gateway.maxSimultaneousRequests 51
    assert_mapping_argument apiml.gateway.refresh-interval-ms 8765
    assert_mapping_argument apiml.gateway.registry.metadata-key-allow-list apiml.key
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

@test "apiml-start: Discovery mappings use the legacy Discovery component settings" {
    capture_mapping_arguments \
        ZWE_components_discovery_apiml_discovery_serviceIdPrefixReplacer=component-replacer \
        ZWE_components_discovery_apiml_security_domains_onlyWarn=true \
        ZWE_components_discovery_apiml_security_domains_portValidationDisabled=true \
        ZWE_components_discovery_port=17553
    assert_mapping_argument apiml.discovery.serviceIdPrefixReplacer component-replacer
    assert_mapping_argument apiml.security.domains.onlyWarn true
    assert_mapping_argument apiml.security.domains.portValidationDisabled true
    assert_mapping_argument apiml.internal-discovery.port 17553
}

@test "apiml-start: Discovery mappings fall back to APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_apiml_discovery_serviceIdPrefixReplacer=config-replacer \
        ZWE_configs_apiml_security_domains_onlyWarn=true \
        ZWE_configs_apiml_security_domains_portValidationDisabled=true \
        ZWE_configs_internal_discovery_port=18553
    assert_mapping_argument apiml.discovery.serviceIdPrefixReplacer config-replacer
    assert_mapping_argument apiml.security.domains.onlyWarn true
    assert_mapping_argument apiml.security.domains.portValidationDisabled true
    assert_mapping_argument apiml.internal-discovery.port 18553
}

@test "apiml-start: Discovery APIML mappings override the Discovery component settings including explicit false" {
    capture_mapping_arguments \
        ZWE_components_discovery_apiml_discovery_serviceIdPrefixReplacer=component-replacer \
        ZWE_components_discovery_apiml_security_domains_onlyWarn=true \
        ZWE_components_discovery_apiml_security_domains_portValidationDisabled=true \
        ZWE_components_discovery_port=19553 \
        ZWE_configs_apiml_discovery_serviceIdPrefixReplacer=config-replacer \
        ZWE_configs_apiml_security_domains_onlyWarn=false \
        ZWE_configs_apiml_security_domains_portValidationDisabled=false \
        ZWE_configs_internal_discovery_port=28553
    assert_mapping_argument apiml.discovery.serviceIdPrefixReplacer config-replacer
    assert_mapping_argument apiml.security.domains.onlyWarn false
    assert_mapping_argument apiml.security.domains.portValidationDisabled false
    assert_mapping_argument apiml.internal-discovery.port 28553
}

@test "apiml-start: Discovery mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument apiml.discovery.serviceIdPrefixReplacer ''
    assert_mapping_argument apiml.security.domains.onlyWarn false
    assert_mapping_argument apiml.security.domains.portValidationDisabled false
    assert_mapping_argument apiml.internal-discovery.port 7553
}

@test "apiml-start: Caching mappings use the legacy Caching Service component settings" {
    capture_mapping_arguments \
        ZWE_components_caching_service_storage_infinispan_initialHosts=localhost[7099] \
        ZWE_components_caching_service_storage_infinispan_standalone=true \
        ZWE_components_caching_service_storage_mode=infinispan \
        ZWE_components_caching_service_storage_maxQueryKeys=12 \
        ZWE_components_caching_service_storage_infinispan_distributedSyncTimeoutSecs=99 \
        ZWE_components_caching_service_storage_infinispan_numSegments=64 \
        ZWE_components_caching_service_storage_infinispan_revocationStore_maxCount=1000 \
        ZWE_components_caching_service_storage_infinispan_revocationStore_sizeWarningThreshold=500
    assert_mapping_argument caching.storage.infinispan.initialHosts 'localhost[7099]'
    assert_mapping_argument caching.storage.infinispan.standalone true
    assert_mapping_argument caching.storage.mode infinispan
    assert_mapping_argument caching.storage.maxQueryKeys 12
    assert_mapping_argument caching.storage.infinispan.distributedSyncTimeoutSecs 99
    assert_mapping_argument caching.storage.infinispan.numSegments 64
    assert_mapping_argument caching.storage.infinispan.revocationStore.maxCount 1000
    assert_mapping_argument caching.storage.infinispan.revocationStore.sizeWarningThreshold 500
}

@test "apiml-start: Caching mappings fall back to APIML settings" {
    capture_mapping_arguments \
        ZWE_configs_storage_infinispan_initialHosts=localhost[7100] \
        ZWE_configs_storage_infinispan_standalone=true \
        ZWE_configs_storage_mode=infinispan \
        ZWE_configs_storage_maxQueryKeys=24 \
        ZWE_configs_storage_infinispan_distributedSyncTimeoutSecs=199 \
        ZWE_configs_storage_infinispan_numSegments=128 \
        ZWE_configs_storage_infinispan_revocationStore_maxCount=2000 \
        ZWE_configs_storage_infinispan_revocationStore_sizeWarningThreshold=1000
    assert_mapping_argument caching.storage.infinispan.initialHosts 'localhost[7100]'
    assert_mapping_argument caching.storage.infinispan.standalone true
    assert_mapping_argument caching.storage.mode infinispan
    assert_mapping_argument caching.storage.maxQueryKeys 24
    assert_mapping_argument caching.storage.infinispan.distributedSyncTimeoutSecs 199
    assert_mapping_argument caching.storage.infinispan.numSegments 128
    assert_mapping_argument caching.storage.infinispan.revocationStore.maxCount 2000
    assert_mapping_argument caching.storage.infinispan.revocationStore.sizeWarningThreshold 1000
}

@test "apiml-start: APIML settings override the legacy Caching Service component settings" {
    capture_mapping_arguments \
        ZWE_components_caching_service_storage_infinispan_standalone=false \
        ZWE_configs_storage_infinispan_standalone=true
    assert_mapping_argument caching.storage.infinispan.standalone true
}

@test "apiml-start: JGroups mappings use the legacy Caching Service component settings" {
    capture_mapping_arguments \
        ZWE_components_caching_service_storage_infinispan_jgroups_host=10.0.0.1 \
        ZWE_components_caching_service_storage_infinispan_jgroups_port=7700 \
        ZWE_components_caching_service_storage_infinispan_jgroups_keyExchange_port=7701 \
        ZWE_components_caching_service_storage_infinispan_jgroups_keyExchange_socketTimeout=6000 \
        ZWE_components_caching_service_storage_infinispan_jgroups_tcp_diag_enabled=true
    assert_mapping_argument jgroups.bind.address 10.0.0.1
    assert_mapping_argument jgroups.bind.port 7700
    assert_mapping_argument jgroups.keyExchange.port 7701
    assert_mapping_argument jgroups.keyExchange.socketTimeout 6000
    assert_mapping_argument jgroups.tcp.diag.enabled true
}

@test "apiml-start: JGroups mappings fall back to APIML settings and defaults" {
    capture_mapping_arguments \
        ZWE_configs_storage_infinispan_jgroups_host=10.0.0.2 \
        ZWE_configs_storage_infinispan_jgroups_port=7800 \
        ZWE_configs_storage_infinispan_jgroups_keyExchange_port=7801 \
        ZWE_configs_storage_infinispan_jgroups_keyExchange_socketTimeout=7000 \
        ZWE_configs_storage_infinispan_jgroups_tcp_diag_enabled=true
    assert_mapping_argument jgroups.bind.address 10.0.0.2
    assert_mapping_argument jgroups.bind.port 7800
    assert_mapping_argument jgroups.keyExchange.port 7801
    assert_mapping_argument jgroups.keyExchange.socketTimeout 7000
    assert_mapping_argument jgroups.tcp.diag.enabled true
}

@test "apiml-start: Caching storage mappings retain defaults when unset" {
    capture_mapping_arguments
    assert_mapping_argument caching.storage.infinispan.initialHosts ''
    assert_mapping_argument caching.storage.infinispan.standalone false
    assert_mapping_argument caching.storage.mode infinispan
    assert_mapping_argument caching.storage.maxQueryKeys 66
    assert_mapping_argument caching.storage.infinispan.distributedSyncTimeoutSecs 360
    assert_mapping_argument caching.storage.infinispan.numSegments 256
    assert_mapping_argument caching.storage.infinispan.revocationStore.maxCount 100000
    assert_mapping_argument caching.storage.infinispan.revocationStore.sizeWarningThreshold 50000
    assert_mapping_argument jgroups.bind.address localhost
    assert_mapping_argument jgroups.bind.port 7600
    assert_mapping_argument jgroups.keyExchange.port 7601
    assert_mapping_argument jgroups.keyExchange.socketTimeout 5000
    assert_mapping_argument jgroups.tcp.diag.enabled false
}

@test "apiml-start: Virtual threads use the legacy Caching Service component setting" {
    capture_mapping_arguments ZWE_components_caching_service_storage_infinispan_useVirtualThreads=true
    assert_mapping_argument org.infinispan.threads.virtual true
    assert_mapping_argument jgroups.thread.virtual true
}

@test "apiml-start: Virtual threads fall back to the APIML setting and default to false" {
    capture_mapping_arguments ZWE_configs_storage_infinispan_useVirtualThreads=true
    assert_mapping_argument org.infinispan.threads.virtual true
    assert_mapping_argument jgroups.thread.virtual true

    capture_mapping_arguments
    assert_mapping_argument org.infinispan.threads.virtual false
    assert_mapping_argument jgroups.thread.virtual false
}

################################################################################
# Precedence, deprecated fallbacks and deprecation warnings (#2296)
################################################################################

# Prints the number of WARN lines emitted by the last capture_mapping_arguments run.
assert_deprecation_warning_count() {
    local expected="$1"
    local count
    count=$(printf '%s\n' "${output}" | grep -c -- "^WARN: ") || true
    if [ "${count}" -ne "${expected}" ]; then
        echo "expected ${expected} deprecation warning(s), got ${count}"
        printf '%s\n' "${output}" | grep -- "^WARN: " || true
        return 1
    fi
}

# Asserts that exactly one deprecation warning names the deprecated variable,
# the preferred variable and the components.apiml.* key.
assert_deprecation_warning() {
    local deprecated="$1"
    local preferred="$2"
    local key="$3"
    local count
    count=$(printf '%s\n' "${output}" | grep -c -- "WARN: The configuration key ${deprecated} is deprecated. Use ${preferred} (${key}) instead.") || true
    if [ "${count}" -ne 1 ]; then
        echo "expected exactly one deprecation warning for ${deprecated}, got ${count}"
        printf '%s\n' "${output}" | grep -- "^WARN: " || true
        return 1
    fi
}

@test "apiml-start: apiml.security.auth.provider prefers components.apiml when both namespaces are set" {
    capture_mapping_arguments \
        ZWE_configs_apiml_security_auth_provider=saf \
        ZWE_components_gateway_apiml_security_auth_provider=zosmf
    assert_mapping_argument apiml.security.auth.provider saf
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.auth.provider falls back to the deprecated gateway setting with one warning" {
    capture_mapping_arguments ZWE_components_gateway_apiml_security_auth_provider=saf
    assert_mapping_argument apiml.security.auth.provider saf
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_gateway_apiml_security_auth_provider \
        ZWE_configs_apiml_security_auth_provider \
        components.apiml.apiml.security.auth.provider
}

@test "apiml-start: apiml.security.auth.provider keeps its default when neither namespace is set" {
    capture_mapping_arguments
    assert_mapping_argument apiml.security.auth.provider zosmf
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.auth.tokenProperties.expirationInSeconds prefers components.apiml when both namespaces are set" {
    capture_mapping_arguments \
        ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds=3600 \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds=7200
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 3600
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.auth.tokenProperties.expirationInSeconds falls back to the deprecated gateway setting with one warning" {
    capture_mapping_arguments ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds=7200
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 7200
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds \
        ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds \
        components.apiml.apiml.security.auth.tokenProperties.expirationInSeconds
}

@test "apiml-start: apiml.security.auth.tokenProperties.expirationInSeconds keeps its default when neither namespace is set" {
    capture_mapping_arguments
    assert_mapping_argument apiml.security.auth.tokenProperties.expirationInSeconds 28800
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.oidc.aud uses the APIML setting" {
    capture_mapping_arguments ZWE_configs_apiml_security_oidc_aud=apiml-config
    assert_mapping_argument apiml.security.oidc.aud apiml-config
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.oidc.aud prefers components.apiml when both namespaces are set" {
    capture_mapping_arguments \
        ZWE_configs_apiml_security_oidc_aud=apiml-config \
        ZWE_components_gateway_apiml_security_oidc_aud=apiml-gateway
    assert_mapping_argument apiml.security.oidc.aud apiml-config
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.oidc.aud falls back to the deprecated gateway setting with one warning" {
    capture_mapping_arguments ZWE_components_gateway_apiml_security_oidc_aud=apiml-gateway
    assert_mapping_argument apiml.security.oidc.aud apiml-gateway
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_gateway_apiml_security_oidc_aud \
        ZWE_configs_apiml_security_oidc_aud \
        components.apiml.apiml.security.oidc.aud
}

@test "apiml-start: apiml.security.oidc.aud is empty when neither namespace is set" {
    capture_mapping_arguments
    assert_mapping_argument apiml.security.oidc.aud ''
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.forwardHeader.trustedProxies prefers components.apiml when both namespaces are set" {
    capture_mapping_arguments \
        ZWE_configs_apiml_security_forwardHeader_trustedProxies=10.0.0.1 \
        ZWE_components_gateway_apiml_security_forwardHeader_trustedProxies=192.168.0.1
    assert_mapping_argument apiml.security.forwardHeader.trustedProxies 10.0.0.1
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.security.forwardHeader.trustedProxies falls back to the deprecated gateway setting with one warning" {
    capture_mapping_arguments ZWE_components_gateway_apiml_security_forwardHeader_trustedProxies=192.168.0.1
    assert_mapping_argument apiml.security.forwardHeader.trustedProxies 192.168.0.1
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_gateway_apiml_security_forwardHeader_trustedProxies \
        ZWE_configs_apiml_security_forwardHeader_trustedProxies \
        components.apiml.apiml.security.forwardHeader.trustedProxies
}

@test "apiml-start: apiml.security.forwardHeader.trustedProxies keeps its default when neither namespace is set" {
    capture_mapping_arguments
    assert_mapping_argument apiml.security.forwardHeader.trustedProxies ""
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.storage.maxQueryKeys prefers the schema path over both deprecated fallbacks" {
    capture_mapping_arguments \
        ZWE_configs_apiml_storage_maxQueryKeys=88 \
        ZWE_configs_storage_maxQueryKeys=77 \
        ZWE_components_caching_service_storage_maxQueryKeys=55
    assert_mapping_argument caching.storage.maxQueryKeys 88
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.storage.maxQueryKeys uses the deprecated ZWE_configs_storage_* path with one warning" {
    capture_mapping_arguments ZWE_configs_storage_maxQueryKeys=77
    assert_mapping_argument caching.storage.maxQueryKeys 77
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_configs_storage_maxQueryKeys \
        ZWE_configs_apiml_storage_maxQueryKeys \
        components.apiml.apiml.storage.maxQueryKeys
}

@test "apiml-start: apiml.storage.maxQueryKeys uses the legacy caching-service setting with one warning" {
    capture_mapping_arguments ZWE_components_caching_service_storage_maxQueryKeys=55
    assert_mapping_argument caching.storage.maxQueryKeys 55
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_caching_service_storage_maxQueryKeys \
        ZWE_configs_apiml_storage_maxQueryKeys \
        components.apiml.apiml.storage.maxQueryKeys
}

@test "apiml-start: apiml.storage.maxQueryKeys warns only for the deprecated key that supplied the value" {
    capture_mapping_arguments \
        ZWE_configs_storage_maxQueryKeys=77 \
        ZWE_components_caching_service_storage_maxQueryKeys=55
    assert_mapping_argument caching.storage.maxQueryKeys 77
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_configs_storage_maxQueryKeys \
        ZWE_configs_apiml_storage_maxQueryKeys \
        components.apiml.apiml.storage.maxQueryKeys
}

@test "apiml-start: apiml.storage.maxQueryKeys keeps its default when nothing is set" {
    capture_mapping_arguments
    assert_mapping_argument caching.storage.maxQueryKeys 66
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.internal.discovery.port prefers the schema path over both deprecated fallbacks" {
    capture_mapping_arguments \
        ZWE_configs_apiml_internal_discovery_port=18553 \
        ZWE_configs_internal_discovery_port=17553 \
        ZWE_components_discovery_port=16553
    assert_mapping_argument apiml.internal-discovery.port 18553
    assert_deprecation_warning_count 0
}

@test "apiml-start: apiml.internal.discovery.port uses the deprecated ZWE_configs_internal_discovery_port with one warning" {
    capture_mapping_arguments ZWE_configs_internal_discovery_port=17553
    assert_mapping_argument apiml.internal-discovery.port 17553
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_configs_internal_discovery_port \
        ZWE_configs_apiml_internal_discovery_port \
        components.apiml.apiml.internal.discovery.port
}

@test "apiml-start: apiml.internal.discovery.port uses the legacy discovery port with one warning" {
    capture_mapping_arguments ZWE_components_discovery_port=16553
    assert_mapping_argument apiml.internal-discovery.port 16553
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_discovery_port \
        ZWE_configs_apiml_internal_discovery_port \
        components.apiml.apiml.internal.discovery.port
}

@test "apiml-start: apiml.internal.discovery.port keeps the default when nothing is set" {
    capture_mapping_arguments
    assert_mapping_argument apiml.internal-discovery.port 7553
    assert_deprecation_warning_count 0
}

@test "apiml-start: the default zss URLs use components.apiml.port" {
    capture_mapping_arguments ZWE_configs_port=8000
    assert_mapping_argument apiml.service.port 8000
    assert_mapping_argument apiml.security.authorization.endpoint.url https://localhost:8000/zss/api/v1/saf-auth
    assert_mapping_argument apiml.security.oidc.identityMapperUrl https://localhost:8000/zss/api/v1/certificate/dn
    assert_mapping_argument apiml.security.saf.urls.authenticate https://localhost:8000/zss/api/v1/saf/authenticate
    assert_mapping_argument apiml.security.saf.urls.verify https://localhost:8000/zss/api/v1/saf/verify
    assert_mapping_argument apiml.security.x509.externalMapperUrl https://localhost:8000/zss/api/v1/certificate/x509/map
    assert_deprecation_warning_count 0
}

@test "apiml-start: the default zss URLs follow the deprecated gateway port with one warning" {
    capture_mapping_arguments ZWE_components_gateway_port=9000
    assert_mapping_argument apiml.service.port 9000
    assert_mapping_argument apiml.security.authorization.endpoint.url https://localhost:9000/zss/api/v1/saf-auth
    assert_mapping_argument apiml.security.x509.externalMapperUrl https://localhost:9000/zss/api/v1/certificate/x509/map
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_gateway_port \
        ZWE_configs_port \
        components.apiml.port
}

@test "apiml-start: components.apiml.port wins over the deprecated gateway port for the default zss URLs" {
    capture_mapping_arguments ZWE_components_gateway_port=9000 ZWE_configs_port=8000
    assert_mapping_argument apiml.service.port 8000
    assert_mapping_argument apiml.security.saf.urls.verify https://localhost:8000/zss/api/v1/saf/verify
    assert_deprecation_warning_count 0
}

@test "apiml-start: the default zss URLs keep port 7554 when no port is set" {
    capture_mapping_arguments
    assert_mapping_argument apiml.service.port 7554
    assert_mapping_argument apiml.security.authorization.endpoint.url https://localhost:7554/zss/api/v1/saf-auth
}

@test "apiml-start: server.ssl.enabled falls back to the deprecated discovery setting with one warning" {
    capture_mapping_arguments ZWE_components_discovery_server_ssl_enabled=false
    assert_mapping_argument server.ssl.enabled false
    assert_deprecation_warning_count 1
    assert_deprecation_warning \
        ZWE_components_discovery_server_ssl_enabled \
        ZWE_configs_server_ssl_enabled \
        components.apiml.server.ssl.enabled
}

@test "apiml-start: no deprecated key set prints no WARN line at all" {
    run "${APIML_DIR}/start.sh"
    [ "$status" -eq 0 ]
    if printf '%s\n' "${output}" | grep -q -- "^WARN: "; then
        echo "unexpected deprecation warning:"
        printf '%s\n' "${output}" | grep -- "^WARN: "
        return 1
    fi

    capture_mapping_arguments
    assert_deprecation_warning_count 0
}

# zwe (internal/start/component) reads start.sh into one string and converts it to EBCDIC with
# String.fromCharCode.apply(). QuickJS limits apply() to 65535 arguments, so a larger start.sh fails
# with "InternalError: too many arguments" before it runs. zwe also adds a cd/source prefix that
# contains the component and runtime paths, so keep a margin below the limit.
@test "apiml-start: start.sh stays below the size zwe can launch" {
    size=$(wc -c < "${APIML_DIR}/start.sh")
    if [ "${size}" -ge 60000 ]; then
        echo "start.sh is ${size} bytes; keep it below 60000. Move tables or functions into a sourced script under scripts/."
        return 1
    fi
}

@test "apiml-start: no -D line in start.sh reads a legacy component namespace before ZWE_configs_*" {
    run awk '
        /^[[:space:]]*-D/ {
            legacy = match($0, /ZWE_components_(gateway|discovery|caching_service|api_catalog)_/)
            configs = match($0, /ZWE_configs_/)
            if (legacy > 0 && configs > 0) {
                both++
                if (legacy < configs) {
                    print FILENAME ":" FNR ": " $0
                    violations++
                }
            }
        }
        END {
            printf "checked=%d violations=%d\n", both, violations + 0
            exit (violations + 0 > 0)
        }
    ' "${APIML_DIR}/start.sh"
    [ "$status" -eq 0 ]
    printf '%s\n' "${output}" | grep -q -- "violations=0"
    checked=$(printf '%s\n' "${output}" | sed -n 's/.*checked=\([0-9]*\).*/\1/p' | tail -1)
    [ "${checked}" -ge 90 ]
}

@test "apiml-start: apiml.service.ssl.trust-store-required is mapped and defaults to false" {
    capture_mapping_arguments
    assert_mapping_argument apiml.service.ssl.trust-store-required false
}

@test "apiml-start: registry ownership mode is mapped and defaults to warn, the mapping to empty" {
    capture_mapping_arguments
    assert_mapping_argument apiml.registry.ownership.mode warn
    assert_mapping_argument apiml.registry.ownership.mapping ""
}

@test "apiml-start: registry ownership properties use the schema variables" {
    capture_mapping_arguments ZWE_configs_apiml_registry_ownership_mode=enforce \
        'ZWE_configs_apiml_registry_ownership_mapping=CN=service-a,OU=api,O=Zowe=>servicea'
    assert_mapping_argument apiml.registry.ownership.mode enforce
    assert_mapping_argument apiml.registry.ownership.mapping 'CN=service-a,OU=api,O=Zowe=>servicea'
}

@test "apiml-start: registry ownership peers is mapped and defaults to empty" {
    capture_mapping_arguments
    assert_mapping_argument apiml.registry.ownership.peers ""
}

@test "apiml-start: registry ownership peers uses the schema variable" {
    capture_mapping_arguments \
        'ZWE_configs_apiml_registry_ownership_peers=CN=peer-a,OU=api,O=Zowe;CN=peer-b,OU=api,O=Zowe'
    assert_mapping_argument apiml.registry.ownership.peers 'CN=peer-a,OU=api,O=Zowe;CN=peer-b,OU=api,O=Zowe'
}

@test "apiml-start: registry capacity limits are mapped and default to 1000 instances and 256 metadata entries" {
    capture_mapping_arguments
    assert_mapping_argument apiml.registry.maxInstancesPerApp 1000
    assert_mapping_argument apiml.registry.maxMetadataEntries 256
}

@test "apiml-start: registry capacity limits use the schema variables" {
    capture_mapping_arguments ZWE_configs_apiml_registry_maxInstancesPerApp=25 \
        ZWE_configs_apiml_registry_maxMetadataEntries=40
    assert_mapping_argument apiml.registry.maxInstancesPerApp 25
    assert_mapping_argument apiml.registry.maxMetadataEntries 40
}

@test "apiml-start: an empty registry capacity limit falls back to the default" {
    capture_mapping_arguments ZWE_configs_apiml_registry_maxInstancesPerApp= \
        ZWE_configs_apiml_registry_maxMetadataEntries=
    assert_mapping_argument apiml.registry.maxInstancesPerApp 1000
    assert_mapping_argument apiml.registry.maxMetadataEntries 256
}

@test "apiml-start: apiml.service.ssl.trust-store-required uses the schema variable" {
    capture_mapping_arguments ZWE_configs_apiml_service_ssl_trust_store_required=true
    assert_mapping_argument apiml.service.ssl.trust-store-required true
}

@test "apiml-start: zOSMF.applId uses the exact-case ZWE_zOSMF_applId over the wrong-case name" {
    capture_mapping_arguments ZWE_zOSMF_applId=APP1 ZWE_zosmf_applId=WRONG
    assert_mapping_argument apiml.security.zosmf.applid APP1
}

@test "apiml-start: zOSMF.applId ignores the wrong-case name ZWE_zosmf_applId" {
    capture_mapping_arguments ZWE_zosmf_applId=WRONG
    assert_mapping_argument apiml.security.zosmf.applid IZUDFLT
}

@test "apiml-start: start.sh header names the deprecated pre-schema keys' own zowe.yaml paths" {
    header=$(grep '^#' "${APIML_DIR}/start.sh")
    if printf '%s\n' "${header}" | grep -Eq \
        'ZWE_configs_storage_\* \(components\.apiml\.apiml|ZWE_configs_internal_discovery_port \(components\.apiml\.apiml'; then
        echo "header maps a deprecated pre-schema key to the preferred path in parentheses:"
        printf '%s\n' "${header}" | grep -E \
            'ZWE_configs_storage_\* \(components\.apiml\.apiml|ZWE_configs_internal_discovery_port \(components\.apiml\.apiml'
        return 1
    fi
    for expected in \
        'ZWE_configs_storage_* (components.apiml.storage.' \
        'ZWE_configs_internal_discovery_port (components.apiml.internal.discovery.port'; do
        if ! printf '%s\n' "${header}" | grep -Fq -- "${expected}"; then
            echo "header does not name the deprecated key's own zowe.yaml path: ${expected}"
            return 1
        fi
    done
}

@test "apiml-start: launches the self-contained apiml.jar from LAUNCH_COMPONENT" {
    capture_mapping_arguments
    jar_file=$(grep -A1 -x -- '-jar' "${TEST_TEMP_DIR}/java-arguments" | sed -n '2p')
    [ "${jar_file}" = "${TEST_TEMP_DIR}/apiml.jar" ]
}

@test "apiml-start: launches bin/apiml.jar in the component layout" {
    component_root="$(cd "${TEST_TEMP_DIR}" && pwd -P)/component"
    mkdir -p "${component_root}/bin"
    cp "${APIML_DIR}/start.sh" "${component_root}/bin/start.sh"
    cp "${PROJECT_ROOT}/scripts/apiml-common-scripts.sh" \
        "${PROJECT_ROOT}/scripts/parse_jvm_args.sh" \
        "${PROJECT_ROOT}/scripts/apiml-deprecated-configuration-keys.sh" \
        "${component_root}/bin/"
    : > "${component_root}/bin/apiml.jar"

    cat > "${ZWE_java_home}/bin/java" << 'MOCK_JAVA'
#!/bin/sh
printf '%s\n' "$@" > "${JAVA_ARGUMENTS_FILE}"
MOCK_JAVA
    chmod +x "${ZWE_java_home}/bin/java"

    cd "${component_root}"
    # env -i leaves LAUNCH_COMPONENT unset so start.sh resolves the installed component layout
    run env -i PATH="${PATH}" \
        JAVA_ARGUMENTS_FILE="${TEST_TEMP_DIR}/java-arguments" \
        ZWE_java_home="${ZWE_java_home}" \
        "${component_root}/bin/start.sh"
    [ "$status" -eq 0 ]
    [ -f "${TEST_TEMP_DIR}/java-arguments" ]

    jar_file=$(grep -A1 -x -- '-jar' "${TEST_TEMP_DIR}/java-arguments" | sed -n '2p')
    [ "${jar_file}" = "${component_root}/bin/apiml.jar" ]
}

@test "apiml-start: passes no loader path off z/OS without shared libraries" {
    capture_mapping_arguments
    ! grep -q -- '^-Dloader.path=' "${TEST_TEMP_DIR}/java-arguments"
    # apiml.jar is still started with -jar; its Main-Class is the Spring Boot JarLauncher, which
    # does not read -Dloader.path or LOADER_PATH.
    [ "$(grep -A1 -x -- '-jar' "${TEST_TEMP_DIR}/java-arguments" | sed -n '2p')" = "${TEST_TEMP_DIR}/apiml.jar" ]
    ! grep -qx -- '-cp' "${TEST_TEMP_DIR}/java-arguments"
    ! grep -qx -- 'org.springframework.boot.loader.launch.JarLauncher' "${TEST_TEMP_DIR}/java-arguments"
}

@test "apiml-start: ignores shared libraries on the loader path off z/OS" {
    mkdir -p "${TEST_TEMP_DIR}/shared-gateway/my-ext" "${TEST_TEMP_DIR}/shared-discovery/other-ext"
    : > "${TEST_TEMP_DIR}/shared-gateway/my-ext/my-ext.jar"
    : > "${TEST_TEMP_DIR}/shared-discovery/other-ext/other-ext.jar"
    capture_mapping_arguments \
        ZWE_GATEWAY_SHARED_LIBS="${TEST_TEMP_DIR}/shared-gateway" \
        ZWE_DISCOVERY_SHARED_LIBS="${TEST_TEMP_DIR}/shared-discovery"
    ! grep -q -- '^-Dloader.path=' "${TEST_TEMP_DIR}/java-arguments"
}

@test "apiml-start: starts the jar through JarLauncher with IRRRacf.jar on the class path on z/OS with shared libraries" {
    mkdir -p "${TEST_TEMP_DIR}/zos-bin" "${TEST_TEMP_DIR}/shared-gateway/my-ext" "${TEST_TEMP_DIR}/shared-discovery/other-ext"
    printf '#!/bin/sh\necho OS/390\n' > "${TEST_TEMP_DIR}/zos-bin/uname"
    chmod +x "${TEST_TEMP_DIR}/zos-bin/uname"
    export PATH="${TEST_TEMP_DIR}/zos-bin:${PATH}"
    : > "${TEST_TEMP_DIR}/shared-gateway/my-ext/my-ext.jar"
    : > "${TEST_TEMP_DIR}/shared-discovery/other-ext/other-ext.jar"

    capture_mapping_arguments \
        ZWE_GATEWAY_SHARED_LIBS="${TEST_TEMP_DIR}/shared-gateway" \
        ZWE_DISCOVERY_SHARED_LIBS="${TEST_TEMP_DIR}/shared-discovery"

    class_path=$(grep -A1 -x -- '-cp' "${TEST_TEMP_DIR}/java-arguments" | sed -n '2p')
    [ "${class_path}" = "${TEST_TEMP_DIR}/apiml.jar:/usr/include/java_classes/IRRRacf.jar" ]
    ! echo "${class_path}" | grep -q 'shared-gateway'
    ! echo "${class_path}" | grep -q 'shared-discovery'
    [ "$(grep -A2 -x -- '-cp' "${TEST_TEMP_DIR}/java-arguments" | sed -n '3p')" = "org.springframework.boot.loader.launch.JarLauncher" ]
    ! grep -q -- '^-Dloader.path' "${TEST_TEMP_DIR}/java-arguments"
    ! grep -qx -- '-jar' "${TEST_TEMP_DIR}/java-arguments"
}

@test "apiml-start: warns once about a leftover gateway extension and still starts" {
    mkdir -p "${TEST_TEMP_DIR}/shared-gateway/my-ext" "${TEST_TEMP_DIR}/shared-gateway/another-ext"
    : > "${TEST_TEMP_DIR}/shared-gateway/my-ext/one.jar"
    : > "${TEST_TEMP_DIR}/shared-gateway/my-ext/two.jar"
    : > "${TEST_TEMP_DIR}/shared-gateway/another-ext/three.jar"
    capture_mapping_arguments ZWE_GATEWAY_SHARED_LIBS="${TEST_TEMP_DIR}/shared-gateway"
    [ "$(echo "${output}" | grep -c "WARNING")" = "2" ]
    echo "${output}" | grep -q "WARNING.*my-ext in ${TEST_TEMP_DIR}/shared-gateway"
    echo "${output}" | grep -q "WARNING.*another-ext in ${TEST_TEMP_DIR}/shared-gateway"
}

@test "apiml-start: warns once about a leftover discovery extension and still starts" {
    mkdir -p "${TEST_TEMP_DIR}/shared-discovery/other-ext"
    : > "${TEST_TEMP_DIR}/shared-discovery/other-ext/one.jar"
    capture_mapping_arguments ZWE_DISCOVERY_SHARED_LIBS="${TEST_TEMP_DIR}/shared-discovery"
    [ "$(echo "${output}" | grep -c "WARNING")" = "1" ]
    echo "${output}" | grep -q "WARNING.*other-ext in ${TEST_TEMP_DIR}/shared-discovery"
}

@test "apiml-start: warns about an extension jar directly in the shared libraries directory" {
    mkdir -p "${TEST_TEMP_DIR}/shared libs/gateway"
    : > "${TEST_TEMP_DIR}/shared libs/gateway/loose.jar"
    capture_mapping_arguments ZWE_GATEWAY_SHARED_LIBS="${TEST_TEMP_DIR}/shared libs/gateway"
    [ "$(echo "${output}" | grep -c "WARNING")" = "1" ]
    echo "${output}" | grep -q "WARNING.*gateway in ${TEST_TEMP_DIR}/shared libs/gateway"
}

@test "apiml-start: prints no warning without leftover extension jars" {
    mkdir -p "${TEST_TEMP_DIR}/empty-gateway" "${TEST_TEMP_DIR}/empty-gateway/not-a-jar"
    : > "${TEST_TEMP_DIR}/empty-gateway/not-a-jar/readme.txt"

    capture_mapping_arguments ZWE_GATEWAY_SHARED_LIBS="${TEST_TEMP_DIR}/empty-gateway"
    ! echo "${output}" | grep -q "WARNING"

    capture_mapping_arguments ZWE_DISCOVERY_SHARED_LIBS="${TEST_TEMP_DIR}/missing-discovery"
    ! echo "${output}" | grep -q "WARNING"

    capture_mapping_arguments
    ! echo "${output}" | grep -q "WARNING"
}

@test "apiml-start: class path contains IRRRacf.jar and starts through JarLauncher on z/OS" {
    mkdir -p "${TEST_TEMP_DIR}/zos-bin"
    printf '#!/bin/sh\necho OS/390\n' > "${TEST_TEMP_DIR}/zos-bin/uname"
    chmod +x "${TEST_TEMP_DIR}/zos-bin/uname"
    export PATH="${TEST_TEMP_DIR}/zos-bin:${PATH}"

    capture_mapping_arguments

    [ "$(grep -A1 -x -- '-cp' "${TEST_TEMP_DIR}/java-arguments" | sed -n '2p')" = "${TEST_TEMP_DIR}/apiml.jar:/usr/include/java_classes/IRRRacf.jar" ]
    [ "$(grep -A2 -x -- '-cp' "${TEST_TEMP_DIR}/java-arguments" | sed -n '3p')" = "org.springframework.boot.loader.launch.JarLauncher" ]
    ! grep -q -- '^-Dloader' "${TEST_TEMP_DIR}/java-arguments"
    ! grep -qx -- '-jar' "${TEST_TEMP_DIR}/java-arguments"
}

@test "apiml-start: anonymous rate limit defaults and no trusted proxies" {
    capture_mapping_arguments
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousCapacity 100
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousTokens 100
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousRefillDuration 1
    assert_mapping_argument apiml.security.forwardHeader.trustedProxies ''
    assert_deprecation_warning_count 0
}

@test "apiml-start: anonymous rate limit settings prefer components.apiml when both namespaces are set" {
    capture_mapping_arguments \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousCapacity=90 \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousTokens=20 \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousRefillDuration=3 \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousCapacity=50 \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousTokens=15 \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousRefillDuration=7
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousCapacity 90
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousTokens 20
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousRefillDuration 3
    assert_deprecation_warning_count 0
}

@test "apiml-start: anonymous rate limit settings fall back to the deprecated gateway settings with one warning each" {
    capture_mapping_arguments \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousCapacity=50 \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousTokens=15 \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousRefillDuration=7
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousCapacity 50
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousTokens 15
    assert_mapping_argument apiml.gateway.rateLimiterAnonymousRefillDuration 7
    assert_deprecation_warning_count 3
    assert_deprecation_warning \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousCapacity \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousCapacity \
        components.apiml.apiml.gateway.rateLimiterAnonymousCapacity
    assert_deprecation_warning \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousTokens \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousTokens \
        components.apiml.apiml.gateway.rateLimiterAnonymousTokens
    assert_deprecation_warning \
        ZWE_components_gateway_apiml_gateway_rateLimiterAnonymousRefillDuration \
        ZWE_configs_apiml_gateway_rateLimiterAnonymousRefillDuration \
        components.apiml.apiml.gateway.rateLimiterAnonymousRefillDuration
}
