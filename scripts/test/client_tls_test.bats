#!/usr/bin/env bats

# SPDX-License-Identifier: EPL-2.0
# Exercise the real launchers with a mock Java executable; no TLS material is loaded.

setup() {
    PROJECT_ROOT="$(cd "${BATS_TEST_DIRNAME}/../.." && pwd)"
    TEST_TEMP_DIR="$(mktemp -d)"
    mkdir -p "${TEST_TEMP_DIR}/java/bin" "${TEST_TEMP_DIR}/workspace" \
        "${TEST_TEMP_DIR}/runtime" "${TEST_TEMP_DIR}/logs"
    cat > "${TEST_TEMP_DIR}/java/bin/java" << 'MOCK_JAVA'
#!/bin/sh
printf '%s\n' "$@" > "${JAVA_ARGUMENTS_FILE}"
MOCK_JAVA
    chmod +x "${TEST_TEMP_DIR}/java/bin/java"
    COMPONENTS=(apiml)
    cd "${PROJECT_ROOT}"
}

teardown() {
    rm -rf "${TEST_TEMP_DIR}"
}

capture_arguments() {
    local component="$1"
    shift
    : > "${TEST_TEMP_DIR}/java-arguments"
    run env -i PATH="${PATH}" \
        JAVA_ARGUMENTS_FILE="${TEST_TEMP_DIR}/java-arguments" \
        LAUNCH_COMPONENT="${TEST_TEMP_DIR}" \
        ZWE_java_home="${TEST_TEMP_DIR}/java" \
        ZWE_zowe_workspaceDirectory="${TEST_TEMP_DIR}/workspace" \
        ZWE_zowe_runtimeDirectory="${TEST_TEMP_DIR}/runtime" \
        ZWE_zowe_logDirectory="${TEST_TEMP_DIR}/logs" \
        ZWE_zowe_certificate_keystore_file="${TEST_TEMP_DIR}/server-keystore.p12" \
        ZWE_zowe_certificate_keystore_alias=server-alias \
        ZWE_zowe_certificate_keystore_password=server-keystore-password \
        ZWE_zowe_certificate_key_password=server-key-password \
        ZWE_zowe_certificate_truststore_file="${TEST_TEMP_DIR}/server-truststore.p12" \
        ZWE_zowe_certificate_truststore_password=server-truststore-password \
        ZWE_zowe_externalDomains_0=localhost \
        ZWE_zowe_externalPort=7554 \
        ZWE_zowe_job_prefix=TEST \
        "$@" /bin/sh "${PROJECT_ROOT}/${component}-package/src/main/resources/bin/start.sh"
    [ "$status" -eq 0 ]
    [ -f "${TEST_TEMP_DIR}/java-arguments" ]
}

assert_property() {
    grep -Fxq -- "-D$1=$2" "${TEST_TEMP_DIR}/java-arguments"
}

run_launcher() {
    local component="$1"
    shift
    : > "${TEST_TEMP_DIR}/java-arguments"
    run env -i PATH="${PATH}" \
        JAVA_ARGUMENTS_FILE="${TEST_TEMP_DIR}/java-arguments" \
        LAUNCH_COMPONENT="${TEST_TEMP_DIR}" \
        ZWE_java_home="${TEST_TEMP_DIR}/java" \
        ZWE_zowe_workspaceDirectory="${TEST_TEMP_DIR}/workspace" \
        ZWE_zowe_runtimeDirectory="${TEST_TEMP_DIR}/runtime" \
        ZWE_zowe_logDirectory="${TEST_TEMP_DIR}/logs" \
        ZWE_zowe_certificate_keystore_file="${TEST_TEMP_DIR}/server-keystore.p12" \
        ZWE_zowe_certificate_keystore_alias=server-alias \
        ZWE_zowe_certificate_keystore_password=server-keystore-password \
        ZWE_zowe_certificate_key_password=server-key-password \
        ZWE_zowe_certificate_truststore_file="${TEST_TEMP_DIR}/server-truststore.p12" \
        ZWE_zowe_certificate_truststore_password=server-truststore-password \
        ZWE_zowe_externalDomains_0=localhost \
        ZWE_zowe_externalPort=7554 \
        ZWE_zowe_job_prefix=TEST \
        "$@" /bin/sh "${PROJECT_ROOT}/${component}-package/src/main/resources/bin/start.sh"
}

assert_client_configuration() {
    assert_property apiml.service.ssl.key-alias "$1"
    assert_property apiml.service.ssl.key-password "$2"
    assert_property apiml.service.ssl.key-store "$3"
    assert_property apiml.service.ssl.key-store-type "$4"
    assert_property apiml.service.ssl.key-store-password "$5"
    assert_property apiml.service.ssl.trust-store "$6"
    assert_property apiml.service.ssl.trust-store-type "$7"
    assert_property apiml.service.ssl.trust-store-password "$8"
}

set_canonical_configuration() {
    CANONICAL_CONFIGURATION=(
        ZWE_configs_apiml_service_ssl_key_alias=client-alias
        "ZWE_configs_apiml_service_ssl_key_password=client key password"
        "ZWE_configs_apiml_service_ssl_key_store=${TEST_TEMP_DIR}/client keystore.jks"
        ZWE_configs_apiml_service_ssl_key_store_type=JKS
        "ZWE_configs_apiml_service_ssl_key_store_password=client keystore password"
        "ZWE_configs_apiml_service_ssl_trust_store=${TEST_TEMP_DIR}/client truststore.jks"
        ZWE_configs_apiml_service_ssl_trust_store_type=JKS
        "ZWE_configs_apiml_service_ssl_trust_store_password=client truststore password"
    )
}

set_legacy_configuration() {
    LEGACY_CONFIGURATION=(
        ZWE_configs_apiml_service_ssl_keystore_alias=legacy-alias
        "ZWE_configs_apiml_service_ssl_key_password=legacy key password"
        "ZWE_configs_apiml_service_ssl_keystore_file=${TEST_TEMP_DIR}/legacy keystore.jks"
        ZWE_configs_apiml_service_ssl_keystore_type=PKCS12
        "ZWE_configs_apiml_service_ssl_keystore_password=legacy keystore password"
        "ZWE_configs_apiml_service_ssl_truststore_file=${TEST_TEMP_DIR}/legacy truststore.jks"
        ZWE_configs_apiml_service_ssl_truststore_type=PKCS12
        "ZWE_configs_apiml_service_ssl_truststore_password=legacy truststore password"
    )
}

@test "client TLS: all launchers honor schema-declared settings without changing server identity" {
    set_canonical_configuration
    for component in "${COMPONENTS[@]}"; do
        capture_arguments "$component" "${CANONICAL_CONFIGURATION[@]}"
        assert_client_configuration client-alias "client key password" \
            "${TEST_TEMP_DIR}/client keystore.jks" JKS "client keystore password" \
            "${TEST_TEMP_DIR}/client truststore.jks" JKS "client truststore password"
        assert_property server.ssl.keyAlias server-alias
        assert_property server.ssl.keyStore "${TEST_TEMP_DIR}/server-keystore.p12"
        assert_property server.ssl.trustStore "${TEST_TEMP_DIR}/server-truststore.p12"
    done
}

@test "client TLS: all launchers retain legacy settings" {
    set_legacy_configuration
    for component in "${COMPONENTS[@]}"; do
        capture_arguments "$component" "${LEGACY_CONFIGURATION[@]}"
        assert_client_configuration legacy-alias "legacy key password" \
            "${TEST_TEMP_DIR}/legacy keystore.jks" PKCS12 "legacy keystore password" \
            "${TEST_TEMP_DIR}/legacy truststore.jks" PKCS12 "legacy truststore password"
    done
}

@test "client TLS: schema-declared settings take precedence over legacy settings" {
    set_canonical_configuration
    set_legacy_configuration
    for component in "${COMPONENTS[@]}"; do
        capture_arguments "$component" "${LEGACY_CONFIGURATION[@]}" "${CANONICAL_CONFIGURATION[@]}"
        assert_client_configuration client-alias "client key password" \
            "${TEST_TEMP_DIR}/client keystore.jks" JKS "client keystore password" \
            "${TEST_TEMP_DIR}/client truststore.jks" JKS "client truststore password"
    done
}

@test "client TLS: all launchers retain certificate fallback when client settings are absent" {
    for component in "${COMPONENTS[@]}"; do
        capture_arguments "$component"
        assert_client_configuration server-alias server-key-password \
            "${TEST_TEMP_DIR}/server-keystore.p12" PKCS12 server-keystore-password \
            "${TEST_TEMP_DIR}/server-truststore.p12" PKCS12 server-truststore-password
    done
}

@test "client TLS: dedicated certificate alias is preferred over server alias" {
    for component in "${COMPONENTS[@]}"; do
        capture_arguments "$component" ZWE_zowe_certificate_keystore_clientCertificateAlias=dedicated-client
        assert_property apiml.service.ssl.key-alias dedicated-client
        assert_property server.ssl.keyAlias server-alias
    done
}

@test "client TLS: empty schema-declared settings preserve legacy fallback" {
    set_legacy_configuration
    for component in "${COMPONENTS[@]}"; do
        capture_arguments "$component" "${LEGACY_CONFIGURATION[@]}" \
            ZWE_configs_apiml_service_ssl_key_alias= \
            ZWE_configs_apiml_service_ssl_key_store= \
            ZWE_configs_apiml_service_ssl_key_store_type= \
            ZWE_configs_apiml_service_ssl_key_store_password= \
            ZWE_configs_apiml_service_ssl_trust_store= \
            ZWE_configs_apiml_service_ssl_trust_store_type= \
            ZWE_configs_apiml_service_ssl_trust_store_password=
        assert_client_configuration legacy-alias "legacy key password" \
            "${TEST_TEMP_DIR}/legacy keystore.jks" PKCS12 "legacy keystore password" \
            "${TEST_TEMP_DIR}/legacy truststore.jks" PKCS12 "legacy truststore password"
    done
}

@test "discovery credentials: DISABLED without credentials refuses to start and names both keys" {
    run_launcher apiml ZWE_zowe_verifyCertificates=DISABLED

    [ "$status" -ne 0 ]
    [[ "$output" == *"components.apiml.apiml.discovery.userid"* ]]
    [[ "$output" == *"components.apiml.apiml.discovery.password"* ]]
    [ ! -s "${TEST_TEMP_DIR}/java-arguments" ]
}

@test "discovery credentials: DISABLED with an empty password variable refuses to start" {
    run_launcher apiml ZWE_zowe_verifyCertificates=DISABLED \
        ZWE_configs_apiml_discovery_userid=apimluser \
        ZWE_configs_apiml_discovery_password=

    [ "$status" -ne 0 ]
    [ ! -s "${TEST_TEMP_DIR}/java-arguments" ]
}

@test "discovery credentials: DISABLED with credentials passes them to the JVM" {
    run_launcher apiml ZWE_zowe_verifyCertificates=DISABLED \
        ZWE_configs_apiml_discovery_userid=apimluser \
        ZWE_configs_apiml_discovery_password=apiml-secret

    [ "$status" -eq 0 ]
    assert_property apiml.discovery.userid apimluser
    assert_property apiml.discovery.password apiml-secret
}

@test "discovery credentials: STRICT without credentials starts and passes no credentials" {
    run_launcher apiml ZWE_zowe_verifyCertificates=STRICT

    [ "$status" -eq 0 ]
    assert_property apiml.discovery.userid ""
    assert_property apiml.discovery.password ""
    ! grep -Fq -- "-Dapiml.discovery.userid=eureka" "${TEST_TEMP_DIR}/java-arguments"
    ! grep -Fq -- "-Dapiml.discovery.password=password" "${TEST_TEMP_DIR}/java-arguments"
}

@test "discovery credentials: NONSTRICT without credentials starts and passes no credentials" {
    run_launcher apiml ZWE_zowe_verifyCertificates=NONSTRICT

    [ "$status" -eq 0 ]
    assert_property apiml.discovery.userid ""
    assert_property apiml.discovery.password ""
    ! grep -Fq -- "-Dapiml.discovery.userid=eureka" "${TEST_TEMP_DIR}/java-arguments"
}

# The default cipher list (M-8): TLS 1.3 suites, forward-secret TLS 1.2 AES-GCM suites and the
# renegotiation signal. Static-RSA, static-ECDH and CBC suites are no longer offered by default.
DEFAULT_CIPHER_LIST="TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,TLS_DHE_RSA_WITH_AES_256_GCM_SHA384,TLS_DHE_DSS_WITH_AES_256_GCM_SHA384,TLS_DHE_RSA_WITH_AES_128_GCM_SHA256,TLS_DHE_DSS_WITH_AES_128_GCM_SHA256,TLS_AES_128_GCM_SHA256,TLS_AES_256_GCM_SHA384,TLS_EMPTY_RENEGOTIATION_INFO_SCSV"

@test "TLS ciphers: the default list offers only TLS 1.3 and forward-secret AES-GCM suites" {
    for component in "${COMPONENTS[@]}"; do
        capture_arguments "$component"
        assert_property server.ssl.ciphers "${DEFAULT_CIPHER_LIST}"
        assert_property apiml.service.ssl.ciphers "${DEFAULT_CIPHER_LIST}"
        assert_property jdk.tls.client.cipherSuites "${DEFAULT_CIPHER_LIST}"
        ! grep -Eq -- '^-D(server\.ssl\.ciphers|apiml\.service\.ssl\.ciphers|jdk\.tls\.client\.cipherSuites)=.*(TLS_RSA_|TLS_ECDH_|_CBC_)' \
            "${TEST_TEMP_DIR}/java-arguments"
    done
}

@test "TLS ciphers: an explicit server cipher list replaces the default for both sides" {
    explicit_list="TLS_RSA_WITH_AES_128_GCM_SHA256,TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256"
    capture_arguments apiml ZWE_configs_zowe_network_server_tls_ciphers="${explicit_list}"

    assert_property server.ssl.ciphers "${explicit_list}"
    assert_property apiml.service.ssl.ciphers "${explicit_list}"
    assert_property jdk.tls.client.cipherSuites "${explicit_list}"
}

@test "TLS ciphers: the zowe-level server cipher variable replaces the default" {
    capture_arguments apiml ZWE_zowe_network_server_tls_ciphers=TLS_RSA_WITH_AES_256_GCM_SHA384

    assert_property server.ssl.ciphers TLS_RSA_WITH_AES_256_GCM_SHA384
    assert_property jdk.tls.client.cipherSuites TLS_RSA_WITH_AES_256_GCM_SHA384
}

@test "TLS ciphers: an explicit client cipher list overrides the server list on the client side only" {
    capture_arguments apiml ZWE_configs_zowe_network_client_tls_ciphers=TLS_RSA_WITH_AES_128_GCM_SHA256

    assert_property server.ssl.ciphers "${DEFAULT_CIPHER_LIST}"
    assert_property apiml.service.ssl.ciphers TLS_RSA_WITH_AES_128_GCM_SHA256
    assert_property jdk.tls.client.cipherSuites TLS_RSA_WITH_AES_128_GCM_SHA256
}
