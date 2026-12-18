#!/usr/bin/env bats

################################################################################
# BATS tests for ZAAS start.sh
# Run from the repository root: bats zaas-package/src/test/start_test.bats
#
# SPDX-License-Identifier: EPL-2.0
################################################################################

setup() {
    PROJECT_ROOT="$(cd "${BATS_TEST_DIRNAME}/../../.." && pwd)"
    ZAAS_START="${PROJECT_ROOT}/zaas-package/src/main/resources/bin/start.sh"
    TEST_TEMP_DIR="$(mktemp -d)"
    mkdir -p "${TEST_TEMP_DIR}/java/bin"
    cat > "${TEST_TEMP_DIR}/java/bin/java" << 'MOCK_JAVA'
#!/bin/sh
printf '%s\n' "$@"
MOCK_JAVA
    chmod +x "${TEST_TEMP_DIR}/java/bin/java"
    cd "${PROJECT_ROOT}"
}

teardown() {
    rm -rf "${TEST_TEMP_DIR}"
}

assert_cookie_name() {
    expected_cookie_name=$1
    shift
    run env -i PATH="${PATH}" \
        LAUNCH_COMPONENT="${TEST_TEMP_DIR}" \
        ZWE_java_home="${TEST_TEMP_DIR}/java" \
        ZWE_zowe_cookieIdentifier="instance-A" \
        "$@" "${ZAAS_START}"

    [ "$status" -eq 0 ]
    cookie_argument=$(printf '%s\n' "$output" | sed -n '/^-Dapiml\.security\.auth\.cookieProperties\.cookieName=/p')
    [ "$cookie_argument" = "-Dapiml.security.auth.cookieProperties.cookieName=${expected_cookie_name}" ]
}

@test "zaas-start: defaults to the shared cookie name" {
    assert_cookie_name apimlAuthenticationToken
}

@test "zaas-start: inherits Gateway's unique cookie setting" {
    assert_cookie_name apimlAuthenticationToken.instance-A \
        ZWE_components_gateway_apiml_security_auth_uniqueCookie=true
}

@test "zaas-start: inherits Gateway's disabled unique cookie setting" {
    assert_cookie_name apimlAuthenticationToken \
        ZWE_components_gateway_apiml_security_auth_uniqueCookie=false
}

@test "zaas-start: explicit ZAAS false overrides Gateway true" {
    assert_cookie_name apimlAuthenticationToken \
        ZWE_components_gateway_apiml_security_auth_uniqueCookie=true \
        ZWE_configs_apiml_security_auth_uniqueCookie=false
}

@test "zaas-start: explicit ZAAS true overrides Gateway false" {
    assert_cookie_name apimlAuthenticationToken.instance-A \
        ZWE_components_gateway_apiml_security_auth_uniqueCookie=false \
        ZWE_configs_apiml_security_auth_uniqueCookie=true
}

@test "zaas-start: empty ZAAS setting inherits Gateway true" {
    assert_cookie_name apimlAuthenticationToken.instance-A \
        ZWE_components_gateway_apiml_security_auth_uniqueCookie=true \
        ZWE_configs_apiml_security_auth_uniqueCookie=
}

assert_expiration_in_seconds() {
    expected_expiration=$1
    shift
    run env -i PATH="${PATH}" \
        LAUNCH_COMPONENT="${TEST_TEMP_DIR}" \
        ZWE_java_home="${TEST_TEMP_DIR}/java" \
        "$@" "${ZAAS_START}"

    [ "$status" -eq 0 ]
    expiration_argument=$(printf '%s\n' "$output" | sed -n '/^-Dapiml\.security\.auth\.tokenProperties\.expirationInSeconds=/p')
    [ "${expiration_argument}" = "-Dapiml.security.auth.tokenProperties.expirationInSeconds=${expected_expiration}" ]
}

@test "zaas-start: defaults JWT expiration to 28800 seconds" {
    assert_expiration_in_seconds 28800
}

@test "zaas-start: inherits JWT expiration from the Gateway configuration" {
    assert_expiration_in_seconds 3600 \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds=3600
}

@test "zaas-start: explicit ZAAS JWT expiration overrides Gateway" {
    assert_expiration_in_seconds 1800 \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds=3600 \
        ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds=1800
}

@test "zaas-start: empty ZAAS JWT expiration inherits Gateway" {
    assert_expiration_in_seconds 3600 \
        ZWE_components_gateway_apiml_security_auth_tokenProperties_expirationInSeconds=3600 \
        ZWE_configs_apiml_security_auth_tokenProperties_expirationInSeconds=
}

assert_actor_claim() {
    expected_actor_claim=$1
    shift
    run env -i PATH="${PATH}" \
        LAUNCH_COMPONENT="${TEST_TEMP_DIR}" \
        ZWE_java_home="${TEST_TEMP_DIR}/java" \
        "$@" "${ZAAS_START}"

    [ "$status" -eq 0 ]
    actor_claim_argument=$(printf '%s\n' "$output" | sed -n '/^-Dapiml\.mcp\.delegation\.actorClaim=/p')
    [ "${actor_claim_argument}" = "-Dapiml.mcp.delegation.actorClaim=${expected_actor_claim}" ]
}

@test "zaas-start: defaults the MCP delegation actor claim to false" {
    assert_actor_claim false
}

@test "zaas-start: inherits the MCP delegation actor claim from the Gateway configuration" {
    assert_actor_claim true \
        ZWE_components_gateway_apiml_mcp_delegation_actorClaim=true
}

@test "zaas-start: explicit ZAAS MCP delegation actor claim overrides Gateway" {
    assert_actor_claim false \
        ZWE_components_gateway_apiml_mcp_delegation_actorClaim=true \
        ZWE_configs_apiml_mcp_delegation_actorClaim=false
}

@test "zaas-start: empty ZAAS MCP delegation actor claim inherits Gateway" {
    assert_actor_claim true \
        ZWE_components_gateway_apiml_mcp_delegation_actorClaim=true \
        ZWE_configs_apiml_mcp_delegation_actorClaim=
}
