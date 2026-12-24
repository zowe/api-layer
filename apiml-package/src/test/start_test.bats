#!/usr/bin/env bats

################################################################################
# BATS tests for the thin APIML launcher (#5168 AC 5).
#
# The launcher passes JVM-level options only; every configuration value is read from
# the merged zowe.yaml by the Java loader (see apiml/src/test/java/org/zowe/apiml/config).
# These tests run apiml-package/src/main/resources/bin/start.sh with a mock JVM and
# assert what is left: heap, jvm.* options, the design Q7 launcher properties, the Q10
# warning and the guard that no other ZWE_configs_* variable is read.
#
# To run: bats apiml-package/src/test/start_test.bats
#
# SPDX-License-Identifier: EPL-2.0
################################################################################

setup() {
    BATS_TEST_DIRNAME="$(cd "$(dirname "$BATS_TEST_FILENAME")" && pwd)"
    PROJECT_ROOT="$(cd "${BATS_TEST_DIRNAME}/../../.." && pwd)"
    APIML_DIR="${PROJECT_ROOT}/apiml-package/src/main/resources/bin"
    SCRIPT_DIR="${PROJECT_ROOT}/scripts"
    TEST_TEMP_DIR="$(mktemp -d)"
    JAVA_ARGUMENTS="${TEST_TEMP_DIR}/java-arguments"
    JAVA_ENVIRONMENT="${TEST_TEMP_DIR}/java-environment"
    MERGED_CONFIG="${TEST_TEMP_DIR}/zowe-merged.yaml"

    printf 'components:\n  apiml:\n    apiml:\n      security:\n        auth:\n          provider: zosmf\n' > "${MERGED_CONFIG}"

    ZWE_java_home="${TEST_TEMP_DIR}/java"
    mkdir -p "${ZWE_java_home}/bin"
    cat > "${ZWE_java_home}/bin/java" << 'MOCK_JAVA'
#!/bin/sh
printf '%s\n' "$@" > "${JAVA_ARGUMENTS_FILE}"
env > "${JAVA_ENVIRONMENT_FILE}"
MOCK_JAVA
    chmod +x "${ZWE_java_home}/bin/java"
}

teardown() {
    if [ -n "${TEST_TEMP_DIR}" ] && [ -d "${TEST_TEMP_DIR}" ]; then
        rm -rf "${TEST_TEMP_DIR}"
    fi
}

# Run the launcher with a clean environment and a readable merged zowe.yaml so the Q10
# warning stays out of the way; extra arguments are env assignments for `env`.
capture_launcher() {
    : > "${JAVA_ARGUMENTS}"
    : > "${JAVA_ENVIRONMENT}"
    cd "${PROJECT_ROOT}"
    run env -i \
        PATH="${PATH}" \
        JAVA_ARGUMENTS_FILE="${JAVA_ARGUMENTS}" \
        JAVA_ENVIRONMENT_FILE="${JAVA_ENVIRONMENT}" \
        LAUNCH_COMPONENT="${TEST_TEMP_DIR}" \
        ZWE_java_home="${ZWE_java_home}" \
        ZWE_zowe_job_prefix=TEST \
        ZWE_CLI_PARAMETER_CONFIG="${MERGED_CONFIG}" \
        "$@" /bin/sh "${APIML_DIR}/start.sh"
    [ "${status}" -eq 0 ]
    [ -f "${JAVA_ARGUMENTS}" ]
}

assert_argument() {
    grep -Fxq -- "$1" "${JAVA_ARGUMENTS}"
}

################################################################################
# JVM selection and wrapper arguments
################################################################################

@test "start.sh: runs the JVM from ZWE_java_home with the apiml-lite.jar" {
    capture_launcher

    assert_argument "-jar"
    assert_argument "${TEST_TEMP_DIR}/apiml-lite.jar"
}

@test "start.sh: is valid POSIX shell" {
    run /bin/sh -n "${APIML_DIR}/start.sh"
    [ "${status}" -eq 0 ]

    run /bin/sh -n "${SCRIPT_DIR}/apiml-common-scripts.sh"
    [ "${status}" -eq 0 ]

    run /bin/sh -n "${SCRIPT_DIR}/parse_jvm_args.sh"
    [ "${status}" -eq 0 ]
}

@test "start.sh: sets _BPX_JOBNAME from ZWE_zowe_job_prefix and forces _BPXK_AUTOCVT=OFF" {
    capture_launcher

    grep -Eq '^_BPX_JOBNAME=TESTAG$' "${JAVA_ENVIRONMENT}"
    # The launcher assigns _BPXK_AUTOCVT=OFF as a shell variable, as the reference did
    # (start.sh:483) and does not export it on platforms that do not use it.
    ! grep -q '^_BPXK_AUTOCVT=' "${JAVA_ENVIRONMENT}"

    capture_launcher _BPXK_AUTOCVT=ON
    grep -Eq '^_BPXK_AUTOCVT=OFF$' "${JAVA_ENVIRONMENT}"
}

@test "start.sh: passes -XX:+ExitOnOutOfMemoryError" {
    capture_launcher

    assert_argument "-XX:+ExitOnOutOfMemoryError"
}

################################################################################
# Heap
################################################################################

@test "start.sh: defaults to -Xms32m and -Xmx512m" {
    capture_launcher

    assert_argument "-Xms32m"
    assert_argument "-Xmx512m"
}

@test "start.sh: reads the heap from ZWE_configs_heap_init and ZWE_configs_heap_max" {
    capture_launcher ZWE_configs_heap_init=128 ZWE_configs_heap_max=1024

    assert_argument "-Xms128m"
    assert_argument "-Xmx1024m"
}

@test "start.sh: uses the deprecated gateway heap values when the apiml ones are unset" {
    capture_launcher ZWE_components_gateway_heap_init=64 ZWE_components_gateway_heap_max=256

    assert_argument "-Xms64m"
    assert_argument "-Xmx256m"
}

@test "start.sh: ZWE_configs_heap_* wins over the deprecated gateway heap values" {
    capture_launcher ZWE_configs_heap_init=128 ZWE_configs_heap_max=1024 \
        ZWE_components_gateway_heap_init=64 ZWE_components_gateway_heap_max=256

    assert_argument "-Xms128m"
    assert_argument "-Xmx1024m"
}

################################################################################
# jvm.* options (scripts/parse_jvm_args.sh)
################################################################################

@test "start.sh: passes ZWE_configs_jvm_* options through to the JVM" {
    capture_launcher ZWE_configs_jvm_Xss=512k ZWE_configs_jvm_Dmy_custom_property=value

    assert_argument "-Xss512k"
    assert_argument "-Dmy.custom.property=value"
}

################################################################################
# Design Q7 launcher properties (jvm-system-properties.txt)
################################################################################

@test "start.sh: passes the constant JVM-level properties" {
    capture_launcher

    assert_argument "-Dfile.encoding=UTF-8"
    assert_argument "-Dibm.serversocket.recover=true"
    assert_argument "-Djava.protocol.handler.pkgs=com.ibm.crypto.provider"
}

@test "start.sh: -Djava.io.tmpdir defaults to /tmp and honors TMPDIR" {
    capture_launcher
    assert_argument "-Djava.io.tmpdir=/tmp"

    capture_launcher TMPDIR=/var/tmp
    assert_argument "-Djava.io.tmpdir=/var/tmp"
}

@test "start.sh: -Djava.library.path carries LIBPATH and ZWE_GATEWAY_LIBRARY_PATH" {
    capture_launcher JAVA_HOME=/opt/java ZWE_GATEWAY_LIBRARY_PATH=/opt/gateway/lib

    library_path="$(grep '^-Djava.library.path=' "${JAVA_ARGUMENTS}")"
    [[ "${library_path}" == *":/lib:/usr/lib:"* ]]
    [[ "${library_path}" == *"/opt/java/bin"* ]]
    [[ "${library_path}" == *"common-java-lib/bin/"* ]]
    [[ "${library_path}" == *"/opt/gateway/lib"* ]]
}

@test "start.sh: -Dloader.path is the common library directory plus the shared libraries" {
    capture_launcher

    assert_argument "-Dloader.path=../apiml-common-lib/bin/BOOT-INF/lib/"

    capture_launcher ZWE_GATEWAY_SHARED_LIBS=/shared/gateway ZWE_DISCOVERY_SHARED_LIBS=/shared/discovery
    assert_argument "-Dloader.path=/shared/discovery,/shared/gateway,../apiml-common-lib/bin/BOOT-INF/lib/"
}

@test "start.sh: -Djavax.net.debug is empty by default and reads ZWE_configs_sslDebug" {
    capture_launcher
    assert_argument "-Djavax.net.debug="

    capture_launcher ZWE_configs_sslDebug=ssl
    assert_argument "-Djavax.net.debug=ssl"
}

@test "start.sh: -Djavax.net.debug falls back to the deprecated gateway and discovery values" {
    capture_launcher ZWE_components_gateway_sslDebug=handshake
    assert_argument "-Djavax.net.debug=handshake"

    capture_launcher ZWE_components_discovery_sslDebug=record
    assert_argument "-Djavax.net.debug=record"

    capture_launcher ZWE_configs_sslDebug=ssl ZWE_components_gateway_sslDebug=handshake
    assert_argument "-Djavax.net.debug=ssl"
}

@test "start.sh: -Djdk.tls.client.cipherSuites defaults to the reference default cipher list" {
    capture_launcher

    cipher_suites="$(grep '^-Djdk.tls.client.cipherSuites=' "${JAVA_ARGUMENTS}")"
    [[ "${cipher_suites}" == *"TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,"* ]]
    [[ "${cipher_suites}" == *",TLS_EMPTY_RENEGOTIATION_INFO_SCSV" ]]
}

@test "start.sh: -Djdk.tls.client.cipherSuites reads the client ciphers with the reference fallbacks" {
    capture_launcher ZWE_zowe_network_client_tls_ciphers=TLS_AES_128_GCM_SHA256
    assert_argument "-Djdk.tls.client.cipherSuites=TLS_AES_128_GCM_SHA256"

    capture_launcher ZWE_components_gateway_zowe_network_client_tls_ciphers=TLS_AES_256_GCM_SHA384
    assert_argument "-Djdk.tls.client.cipherSuites=TLS_AES_256_GCM_SHA384"

    capture_launcher ZWE_configs_zowe_network_server_tls_ciphers=TLS_AES_128_GCM_SHA256
    assert_argument "-Djdk.tls.client.cipherSuites=TLS_AES_128_GCM_SHA256"

    capture_launcher ZWE_zowe_network_client_tls_ciphers=TLS_AES_128_GCM_SHA256 \
        ZWE_configs_zowe_network_client_tls_ciphers=TLS_AES_256_GCM_SHA384
    assert_argument "-Djdk.tls.client.cipherSuites=TLS_AES_256_GCM_SHA384"
}

@test "start.sh: -Djava.security.properties is passed only when JVM_SECURITY_PROPERTIES_OVERRIDE=true" {
    capture_launcher
    ! grep -q '^-Djava.security.properties' "${JAVA_ARGUMENTS}"

    capture_launcher JVM_SECURITY_PROPERTIES_OVERRIDE=true
    assert_argument "-Djava.security.properties=../apiml-common-lib/bin/jvm.security.override.properties"
}

################################################################################
# Design Q2: no configuration -D lines from the launcher
################################################################################

@test "start.sh: passes no configuration property even when ZWE_configs_* variables are set" {
    capture_launcher \
        ZWE_configs_apiml_security_auth_provider=saf \
        ZWE_configs_apiml_security_auth_uniqueCookie=true \
        ZWE_configs_port=7556 \
        ZWE_configs_server_ssl_enabled=false \
        ZWE_configs_logging_level=debug \
        ZWE_configs_spring_profiles_active=base \
        ZWE_configs_apimlId=apiml2 \
        ZWE_configs_apiml_storage_mode=infinispan \
        ZWE_zowe_externalDomains_0=example.com \
        ZWE_zowe_externalPort=7554 \
        ZWE_zowe_cookieIdentifier=ZWEUNIQUE \
        ZWE_zowe_logDirectory=/var/zowe/logs \
        ZWE_haInstance_hostname=example.com \
        ZWE_DISCOVERY_SERVICES_LIST=https://example.com:7553/eureka/ \
        ZWE_ALLOWED_DOMAINS=example.com \
        ZWE_STATIC_DEFINITIONS_DIR=/static \
        ZWE_components_gateway_port=7554

    allowed=" $(printf '%s ' file.encoding ibm.serversocket.recover java.io.tmpdir \
        java.library.path java.protocol.handler.pkgs javax.net.debug \
        jdk.tls.client.cipherSuites loader.path java.security.properties) "
    unexpected=""
    while IFS= read -r argument; do
        case "${argument}" in
            -D*) property="${argument#-D}"
                 property="${property%%=*}"
                 case "${allowed}" in
                     *" ${property} "*) ;;
                     *) unexpected="${unexpected} ${argument}" ;;
                 esac
                 ;;
        esac
    done < "${JAVA_ARGUMENTS}"
    [ -z "${unexpected}" ]
}

################################################################################
# Design Q10: warning when no merged zowe.yaml is readable
################################################################################

@test "start.sh: warns once when neither merged configuration variable is set" {
    run bash -c "cd '${PROJECT_ROOT}' && env -i PATH='${PATH}' \
        JAVA_ARGUMENTS_FILE='${JAVA_ARGUMENTS}' \
        JAVA_ENVIRONMENT_FILE='${JAVA_ENVIRONMENT}' \
        LAUNCH_COMPONENT='${TEST_TEMP_DIR}' \
        ZWE_java_home='${ZWE_java_home}' \
        ZWE_zowe_job_prefix=TEST \
        /bin/sh '${APIML_DIR}/start.sh' 2>&1 >/dev/null"
    [ "${status}" -eq 0 ]
    [ "$(printf '%s\n' "${output}" | grep -c '^WARN: Neither ZWE_HA_INSTANCE_CONFIG nor ZWE_CLI_PARAMETER_CONFIG')" -eq 1 ]
    [ -f "${JAVA_ARGUMENTS}" ]
}

@test "start.sh: warns when the merged configuration variable points to a missing file" {
    run bash -c "cd '${PROJECT_ROOT}' && env -i PATH='${PATH}' \
        JAVA_ARGUMENTS_FILE='${JAVA_ARGUMENTS}' \
        JAVA_ENVIRONMENT_FILE='${JAVA_ENVIRONMENT}' \
        LAUNCH_COMPONENT='${TEST_TEMP_DIR}' \
        ZWE_java_home='${ZWE_java_home}' \
        ZWE_CLI_PARAMETER_CONFIG='${TEST_TEMP_DIR}/does-not-exist.yaml' \
        /bin/sh '${APIML_DIR}/start.sh' 2>&1 >/dev/null"
    [ "${status}" -eq 0 ]
    [ "$(printf '%s\n' "${output}" | grep -c '^WARN: Neither ZWE_HA_INSTANCE_CONFIG nor ZWE_CLI_PARAMETER_CONFIG')" -eq 1 ]
}

@test "start.sh: prints no Q10 warning when ZWE_CLI_PARAMETER_CONFIG is readable" {
    run bash -c "cd '${PROJECT_ROOT}' && env -i PATH='${PATH}' \
        JAVA_ARGUMENTS_FILE='${JAVA_ARGUMENTS}' \
        JAVA_ENVIRONMENT_FILE='${JAVA_ENVIRONMENT}' \
        LAUNCH_COMPONENT='${TEST_TEMP_DIR}' \
        ZWE_java_home='${ZWE_java_home}' \
        ZWE_CLI_PARAMETER_CONFIG='${MERGED_CONFIG}' \
        /bin/sh '${APIML_DIR}/start.sh' 2>&1 >/dev/null"
    [ "${status}" -eq 0 ]
    ! printf '%s\n' "${output}" | grep -q '^WARN:'
}

@test "start.sh: prints no Q10 warning when ZWE_HA_INSTANCE_CONFIG is readable" {
    run bash -c "cd '${PROJECT_ROOT}' && env -i PATH='${PATH}' \
        JAVA_ARGUMENTS_FILE='${JAVA_ARGUMENTS}' \
        JAVA_ENVIRONMENT_FILE='${JAVA_ENVIRONMENT}' \
        LAUNCH_COMPONENT='${TEST_TEMP_DIR}' \
        ZWE_java_home='${ZWE_java_home}' \
        ZWE_HA_INSTANCE_CONFIG='${MERGED_CONFIG}' \
        /bin/sh '${APIML_DIR}/start.sh' 2>&1 >/dev/null"
    [ "${status}" -eq 0 ]
    ! printf '%s\n' "${output}" | grep -q '^WARN:'
}

################################################################################
# AC 5 guard: no ZWE_configs_* variable is read except the JVM-level ones
################################################################################

@test "start.sh: reads no ZWE_configs_* variable other than the JVM-level allowlist" {
    actual="$(grep -hv '^[[:space:]]*#' \
        "${APIML_DIR}/start.sh" \
        "${SCRIPT_DIR}/apiml-common-scripts.sh" \
        "${SCRIPT_DIR}/parse_jvm_args.sh" \
        | grep -o 'ZWE_configs_[A-Za-z0-9_]*' | sort -u)"
    expected="$(printf '%s\n' \
        ZWE_configs_heap_init \
        ZWE_configs_heap_max \
        ZWE_configs_jvm_ \
        ZWE_configs_sslDebug \
        ZWE_configs_zowe_network_client_tls_ciphers \
        ZWE_configs_zowe_network_server_tls_ciphers | sort -u)"
    [ "${actual}" = "${expected}" ]
}

@test "apiml-common-scripts.sh: derives no configuration" {
    ! grep -v '^[[:space:]]*#' "${SCRIPT_DIR}/apiml-common-scripts.sh" | grep -q 'ZWE_configs_'
    ! grep -v '^[[:space:]]*#' "${SCRIPT_DIR}/apiml-common-scripts.sh" | grep -q 'ZWE_components_'
}

################################################################################
# Helpers kept from the #5166 launcher (now JVM-level values only)
################################################################################

@test "apiml-common-scripts: ADD_OPENS opens the Java modules for reflection" {
    . "${SCRIPT_DIR}/apiml-common-scripts.sh"
    [[ "${ADD_OPENS}" == *"--add-opens=java.base/java.lang=ALL-UNNAMED"* ]]
    [[ "${ADD_OPENS}" == *"--add-opens=java.base/javax.net.ssl=ALL-UNNAMED"* ]]
}

@test "start.sh: passes the module opens to the JVM" {
    capture_launcher
    assert_argument "--add-opens=java.base/java.lang=ALL-UNNAMED"
    assert_argument "--add-opens=java.base/java.util=ALL-UNNAMED"
}

@test "apiml-common-scripts: JAVA_BIN_DIR is set from ZWE_java_home" {
    export ZWE_java_home="/custom/java"
    . "${SCRIPT_DIR}/apiml-common-scripts.sh"
    [ "${JAVA_BIN_DIR}" = "/custom/java/bin/" ]
}

@test "apiml-common-scripts: sets QUICK_START and SHARED_CLASSES_OPTS on z/OS" {
    uname() {
        echo "OS/390"
    }
    export -f uname
    . "${SCRIPT_DIR}/apiml-common-scripts.sh"
    [ "${QUICK_START}" = "-Xquickstart" ]
    [ "${SHARED_CLASSES_OPTS}" = "-Xshareclasses:name=apiml_shared_classes,nonfatal,silent" ]
}

@test "apiml-common-scripts: sets LIBPATH with the Java and common library paths" {
    export JAVA_HOME="/opt/java"
    unset LIBRARY_PATH
    . "${SCRIPT_DIR}/apiml-common-scripts.sh"
    [[ "${LIBPATH}" == *":/lib"* ]]
    [[ "${LIBPATH}" == *":/usr/lib"* ]]
    [[ "${LIBPATH}" == *"/opt/java/bin"* ]]
    [[ "${LIBPATH}" == *"/opt/java/lib/s390x/j9vm"* ]]
    [[ "${LIBPATH}" == *"../common-java-lib/bin/"* ]]
}

@test "apiml-common-scripts: uses CMMN_LB and LIBRARY_PATH overrides" {
    export CMMN_LB="/custom/lib/path"
    export LIBRARY_PATH="/custom/native"
    . "${SCRIPT_DIR}/apiml-common-scripts.sh"
    [ "${COMMON_LIB}" = "/custom/lib/path" ]
    [[ "${LIBPATH}" == *"/custom/native"* ]]
}

@test "parse_jvm_args: expands ZWE_configs_jvm_* variables" {
    export ZWE_configs_jvm_Xss="512k"
    export ZWE_configs_jvm_XX_UseG1GC="true"
    . "${SCRIPT_DIR}/parse_jvm_args.sh"
    [[ "${CUSTOM_JVM_OPTS}" == *"-Xss512k"* ]]
    [[ "${CUSTOM_JVM_OPTS}" == *"-XX:+UseG1GC"* ]]
}
