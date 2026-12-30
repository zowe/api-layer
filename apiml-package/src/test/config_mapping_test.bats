#!/usr/bin/env bats

################################################################################
# BATS tests for scripts/check-config-mapping.py (#2296 AC 1, AC 3, AC 6).
# Run: bats apiml-package/src/test/config_mapping_test.bats
#
# SPDX-License-Identifier: EPL-2.0
################################################################################

setup() {
    BATS_TEST_DIRNAME="$(cd "$(dirname "$BATS_TEST_FILENAME")" && pwd)"
    PROJECT_ROOT="$(cd "${BATS_TEST_DIRNAME}/../../.." && pwd)"
    CHECKER="${PROJECT_ROOT}/scripts/check-config-mapping.py"
    SCHEMA="${PROJECT_ROOT}/apiml-package/src/main/resources/schemas/apiml-config.json"
    START_SH="${PROJECT_ROOT}/apiml-package/src/main/resources/bin/start.sh"
    ALLOWLIST="${PROJECT_ROOT}/apiml-package/src/test/resources/config-mapping-allowlist.txt"
    FIXTURES="${BATS_TEST_DIRNAME}/resources/config-mapping"
    TEST_TEMP_DIR="$(mktemp -d)"
}

teardown() {
    if [ -n "${TEST_TEMP_DIR}" ] && [ -d "${TEST_TEMP_DIR}" ]; then
        rm -rf "${TEST_TEMP_DIR}"
    fi
}

@test "config-mapping: real apiml-config.json, start.sh and allowlist pass" {
    run python3 "${CHECKER}"
    [ "${status}" -eq 0 ]
    [[ "${output}" == OK:* ]]
}

@test "config-mapping: real files pass when invoked with explicit paths" {
    run python3 "${CHECKER}" "${SCHEMA}" "${START_SH}" "${ALLOWLIST}"
    [ "${status}" -eq 0 ]
    [[ "${output}" == OK:* ]]
}

@test "config-mapping: AC 3 removing the -Dapiml.security.auth.provider line from start.sh fails and names the key" {
    grep -v -- '-Dapiml.security.auth.provider=' "${START_SH}" > "${TEST_TEMP_DIR}/start-without-provider.sh"
    run python3 "${CHECKER}" "${SCHEMA}" "${TEST_TEMP_DIR}/start-without-provider.sh" "${ALLOWLIST}"
    [ "${status}" -ne 0 ]
    [[ "${output}" == *"schema key apiml.security.auth.provider has no mapping"* ]]
}

@test "config-mapping: AC 3 fixture with the provider mapping removed fails and names the key" {
    run python3 "${CHECKER}" "${FIXTURES}/schema-provider.json" "${FIXTURES}/start-missing-provider.sh" "${ALLOWLIST}"
    [ "${status}" -ne 0 ]
    [[ "${output}" == *"apiml.security.auth.provider"* ]]
}

@test "config-mapping: AC 3 fixture with an added schema leaf without a mapping fails and names the leaf" {
    run python3 "${CHECKER}" "${FIXTURES}/schema-added-leaf.json" "${FIXTURES}/start-provider-only.sh" "${ALLOWLIST}"
    [ "${status}" -ne 0 ]
    [[ "${output}" == *"schema key apiml.service.extraLeaf has no mapping"* ]]
    [[ "${output}" != *"apiml.security.auth.provider"* ]]
}

@test "config-mapping: AC 3 fixture reading zOSMF.applId under the wrong-case name ZWE_zosmf_applid fails" {
    run python3 "${CHECKER}" "${FIXTURES}/schema-empty.json" "${FIXTURES}/start-wrong-case-zosmf-applid.sh" "${ALLOWLIST}"
    [ "${status}" -ne 0 ]
    [[ "${output}" == *"variable ZWE_zosmf_applid in start.sh is not in the allowlist"* ]]
}

@test "config-mapping: AC 3 fixture reading zOSMF.applId under the #4894 wrong-case name ZWE_zosmf_applId fails" {
    sed 's/ZWE_zosmf_applid/ZWE_zosmf_applId/g' "${FIXTURES}/start-wrong-case-zosmf-applid.sh" \
        > "${TEST_TEMP_DIR}/start-wrong-case-zosmf-applId.sh"
    run python3 "${CHECKER}" "${FIXTURES}/schema-empty.json" "${TEST_TEMP_DIR}/start-wrong-case-zosmf-applId.sh" "${ALLOWLIST}"
    [ "${status}" -ne 0 ]
    [[ "${output}" == *"variable ZWE_zosmf_applId in start.sh is not in the allowlist"* ]]
}

@test "config-mapping: exact case matching keeps ZWE_zOSMF_applId allowlisted and ZWE_zosmf_applId out" {
    grep -Fxq "ZWE_zOSMF_applId global derived by zwe from zOSMF.applId (exact case; #4894)" "${ALLOWLIST}"
    ! grep -Eq "^ZWE_zosmf_appl(Id|id) " "${ALLOWLIST}"
}

@test "config-mapping: fixture reading a ZWE_configs_* variable without a schema leaf fails" {
    run python3 "${CHECKER}" "${FIXTURES}/schema-empty.json" "${FIXTURES}/start-orphan-configs-variable.sh" "${ALLOWLIST}"
    [ "${status}" -ne 0 ]
    [[ "${output}" == *"variable ZWE_configs_apiml_service_unknownLeaf in start.sh has no schema leaf"* ]]
}

@test "config-mapping: comments and heredoc bodies in start.sh are not treated as variable reads" {
    run python3 "${CHECKER}" "${FIXTURES}/schema-provider.json" "${FIXTURES}/start-provider-only.sh" "${ALLOWLIST}"
    [ "${status}" -eq 0 ]
    [[ "${output}" == OK:* ]]
}

@test "config-mapping: a << arithmetic shift does not hide the mappings that follow it" {
    run python3 "${CHECKER}" "${FIXTURES}/schema-provider.json" "${FIXTURES}/start-arithmetic-shift.sh" "${ALLOWLIST}"
    [ "${status}" -eq 0 ]
    [[ "${output}" == OK:* ]]
}

@test "config-mapping: allowlist rejects an unknown category" {
    printf 'SOME_variable made-up-category reason here\n' > "${TEST_TEMP_DIR}/allowlist.txt"
    run python3 "${CHECKER}" "${FIXTURES}/schema-empty.json" "${FIXTURES}/start-missing-provider.sh" "${TEST_TEMP_DIR}/allowlist.txt"
    [ "${status}" -ne 0 ]
    [[ "${output}" == *"unknown category 'made-up-category'"* ]]
}

@test "config-mapping: AC 6 start.sh header classifies the non-zowe.yaml variables it reads" {
    for variable in ZWE_ALLOWED_DOMAINS ZWE_STATIC_DEFINITIONS_DIR ZWE_GATEWAY_SHARED_LIBS \
        ZWE_DISCOVERY_SHARED_LIBS ZWE_DISCOVERY_SERVICES_LIST ZWE_GATEWAY_LIBRARY_PATH \
        QUICK_START LAUNCH_COMPONENT TMPDIR LIBPATH; do
        classification=$(grep -E "^# - ${variable}( |/|$)" "${START_SH}" \
            | grep -E -- "origin pending SME confirmation|internal-computed|derived by zwe from|deprecated ->" || true)
        if [ -z "${classification}" ]; then
            echo "missing header classification for ${variable}"
            return 1
        fi
    done
}
