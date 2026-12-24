#!/usr/bin/env bats

################################################################################
# BATS tests for the APIML shell scripts that stay JVM-level (#5168 AC 5).
#
# scripts/parse_jvm_args.sh (jvm.* options) and the JVM-level variables of
# scripts/apiml-common-scripts.sh (library paths, module opens, java.security
# properties, the JVM binary directory and the z/OS JVM options).
#
# Configuration derivations (TLS, keystores, AT-TLS, logging, discovery, storage,
# catalog, gateway) are covered by the Java tests in
# apiml/src/test/java/org/zowe/apiml/config.
#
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
    PROJECT_ROOT="$(cd "${BATS_TEST_DIRNAME}/../.." && pwd)"
    SCRIPTS_DIR="${PROJECT_ROOT}/scripts"
    LAUNCH_COMPONENT="${PROJECT_ROOT}/scripts"
    # Create a temporary directory for test artifacts
    TEST_TEMP_DIR="$(mktemp -d)"

    export JAVA_HOME="${TEST_TEMP_DIR}/java"
    mkdir -p "${JAVA_HOME}/bin"

    export ZWE_zowe_workspaceDirectory="${TEST_TEMP_DIR}/workspace"
    export ZWE_zowe_runtimeDirectory="${TEST_TEMP_DIR}/runtime"
    export ZWE_zowe_logDirectory="${TEST_TEMP_DIR}/logs"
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
    unset ZWE_configs_jvm_Xss
    unset ZWE_configs_jvm_Xmn
    unset ZWE_configs_jvm_XX_UseG1GC
    unset ZWE_configs_jvm_XX_MaxGCPauseMillis
    unset ZWE_configs_jvm_Dmy_custom_property
    unset ZWE_configs_jvm_Denable_feature
    unset CMMN_LB
    unset LIBRARY_PATH
    unset JVM_SECURITY_PROPERTIES_OVERRIDE
    unset ZWE_java_home
}

################################################################################
# Tests for parse_jvm_args.sh
################################################################################

@test "parse_jvm_args: handles -Xss option" {
    export ZWE_configs_jvm_Xss="512k"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-Xss512k"* ]]
}

@test "parse_jvm_args: handles -Xmn option" {
    export ZWE_configs_jvm_Xmn="256m"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-Xmn256m"* ]]
}

@test "parse_jvm_args: handles -Xverbosegclog /verbousloggc.xml" {
    export ZWE_configs_jvm_Xverbosegclog=":/verbousloggc.xml"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-Xverbosegclog:/verbousloggc.xml"* ]]
}

@test "parse_jvm_args: handles -XX:+UseG1GC (empty value)" {
    export ZWE_configs_jvm_XX_UseG1GC=""

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-XX:+UseG1GC"* ]]
}

@test "parse_jvm_args: handles -XX:+UseG1GC (true value)" {
    export ZWE_configs_jvm_XX_UseG1GC="true"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-XX:+UseG1GC"* ]]
}

@test "parse_jvm_args: handles -XX:-UseG1GC (false value)" {
    export ZWE_configs_jvm_XX_UseG1GC="false"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-XX:-UseG1GC"* ]]
}

@test "parse_jvm_args: handles -XX:MaxGCPauseMillis=200" {
    export ZWE_configs_jvm_XX_MaxGCPauseMillis="200"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-XX:MaxGCPauseMillis=200"* ]]
}

@test "parse_jvm_args: converts underscores to dots for -D properties" {
    export ZWE_configs_jvm_Dmy_custom_property="value"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-Dmy.custom.property=value"* ]]
}

@test "parse_jvm_args: handles -D property without value" {
    export ZWE_configs_jvm_Denable_feature=""

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-Denable.feature"* ]]
}

@test "parse_jvm_args: handles - property" {
    export ZWE_configs_jvm_agentpath=":/u/users/cai/sysview/runtime/cnm4h00/CNM4JVMD/libgsvoagt4.so"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-agentpath:/u/users/cai/sysview/runtime/cnm4h00/CNM4JVMD/libgsvoagt4.so"* ]]
}

@test "parse_jvm_args: handles multiple JVM options" {
    export ZWE_configs_jvm_Xss="512k"
    export ZWE_configs_jvm_Xmn="256m"
    export ZWE_configs_jvm_XX_UseG1GC="true"

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [[ "$CUSTOM_JVM_OPTS" == *"-Xss512k"* ]]
    [[ "$CUSTOM_JVM_OPTS" == *"-Xmn256m"* ]]
    [[ "$CUSTOM_JVM_OPTS" == *"-XX:+UseG1GC"* ]]
}

@test "parse_jvm_args: CUSTOM_JVM_OPTS is empty when no ZWE_configs_jvm_ vars set" {
    # Ensure no ZWE_configs_jvm_ variables are set
    for var in $(env | grep "^ZWE_configs_jvm_" | cut -d= -f1); do
        unset "$var"
    done

    . "${SCRIPTS_DIR}/parse_jvm_args.sh"

    [ -z "$CUSTOM_JVM_OPTS" ]
}

################################################################################
# Tests for apiml-common-scripts.sh - JVM-level variables only
################################################################################

@test "apiml-common-scripts: sets default COMMON_LIB path" {
    unset CMMN_LB

    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [ "$COMMON_LIB" = "../apiml-common-lib/bin/BOOT-INF/lib/" ]
}

@test "apiml-common-scripts: uses custom COMMON_LIB path via CMMN_LB" {
    export CMMN_LB="/custom/lib/path"

    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [ "$COMMON_LIB" = "/custom/lib/path" ]
}

@test "apiml-common-scripts: sets default LIBRARY_PATH" {
    unset LIBRARY_PATH

    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [ "$LIBRARY_PATH" = "../common-java-lib/bin/" ]
}

@test "apiml-common-scripts: JVM_SECURITY_PROPERTIES empty by default" {
    unset JVM_SECURITY_PROPERTIES_OVERRIDE

    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [ -z "$JVM_SECURITY_PROPERTIES" ]
}

@test "apiml-common-scripts: JVM_SECURITY_PROPERTIES set when override enabled" {
    export JVM_SECURITY_PROPERTIES_OVERRIDE="true"

    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [ "$JVM_SECURITY_PROPERTIES" = "-Djava.security.properties=../apiml-common-lib/bin/jvm.security.override.properties" ]
}

@test "apiml-common-scripts: JAVA_BIN_DIR set from ZWE_java_home" {
    export ZWE_java_home="/custom/java"

    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [ "$JAVA_BIN_DIR" = "/custom/java/bin/" ]
}

@test "apiml-common-scripts: sets SHARED_CLASSES_OPTS and QUICK_START when runs on zOS" {
    uname() {
        echo "OS/390"
    }
    export -f uname
    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"
    [ "$QUICK_START" = "-Xquickstart" ]
    [ "$SHARED_CLASSES_OPTS" = "-Xshareclasses:name=apiml_shared_classes,nonfatal,silent" ]
}

@test "apiml-common-scripts: sets ADD_OPENS for Java modules" {
    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [[ "$ADD_OPENS" == *"--add-opens=java.base/java.lang=ALL-UNNAMED"* ]]
    [[ "$ADD_OPENS" == *"--add-opens=java.base/java.util=ALL-UNNAMED"* ]]
    [[ "$ADD_OPENS" == *"--add-opens=java.base/javax.net.ssl=ALL-UNNAMED"* ]]
}

@test "apiml-common-scripts: sets LIBPATH with Java paths" {
    . "${SCRIPTS_DIR}/apiml-common-scripts.sh"

    [[ "$LIBPATH" == *"/lib"* ]]
    [[ "$LIBPATH" == *"/usr/lib"* ]]
    [[ "$LIBPATH" == *"${JAVA_HOME}/bin"* ]]
}
