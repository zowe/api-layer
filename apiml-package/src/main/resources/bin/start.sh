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

# Thin JVM launcher for API ML (#5168 AC 5).
#
# API ML reads its configuration from the merged zowe.yaml that zwe writes
# (ZWE_HA_INSTANCE_CONFIG, or ZWE_CLI_PARAMETER_CONFIG when the instance file is not
# set). ZoweYamlEnvironmentPostProcessor in the apiml module loads the components.apiml
# subtree, applies the legacy component namespaces as deprecated fallbacks and derives
# every value this launcher used to compute. The launcher passes JVM-level options
# only; it no longer maps zowe.yaml keys to -D lines.
#
# Variables the launcher still reads, and why (no other ZWE_configs_* variable is read):
#
# - ZWE_configs_heap_init, ZWE_configs_heap_max, and their deprecated fallbacks
#   ZWE_components_gateway_heap_init / ZWE_components_gateway_heap_max - the initial and
#   maximum heap size, passed as -Xms / -Xmx. The heap is fixed before the JVM starts.
# - ZWE_configs_jvm_* - free-form JVM options, expanded by scripts/parse_jvm_args.sh
#   (design Q7: jvm.* options must be set before startup).
# - ZWE_configs_sslDebug and its deprecated fallbacks ZWE_components_gateway_sslDebug /
#   ZWE_components_discovery_sslDebug - passed as -Djavax.net.debug. JSSE debug
#   configuration is classified launcher in jvm-system-properties.txt (design Q7: the
#   first read is not provably after the loader).
# - ZWE_configs_zowe_network_client_tls_ciphers, ZWE_configs_zowe_network_server_tls_ciphers
#   and their deprecated ZWE_components_gateway_* and zowe.* fallbacks - passed as
#   -Djdk.tls.client.cipherSuites. The JSSE client default is classified launcher in
#   jvm-system-properties.txt (design Q7); the server and API ML client cipher lists are
#   still derived in Java (server.ssl.ciphers, apiml.service.ssl.ciphers), so the list
#   below is only the JVM-wide default for other TLS clients.
# - ZWE_HA_INSTANCE_CONFIG, ZWE_CLI_PARAMETER_CONFIG - only to check that the merged
#   zowe.yaml exists and to print the Q10 warning when it does not.
# - ZWE_zowe_job_prefix - _BPX_JOBNAME prefix (design Q8: computed by zwe at runtime).
# - ZWE_java_home - the JVM to start (JAVA_BIN_DIR, design Q8).
# - ZWE_GATEWAY_SHARED_LIBS, ZWE_DISCOVERY_SHARED_LIBS - -Dloader.path entries (design Q8).
# - ZWE_GATEWAY_LIBRARY_PATH - native library path entry (design Q8).
#
# Environment variables owned by the JVM or the operating system:
# - JAVA_HOME - assembles LIBPATH (scripts/apiml-common-scripts.sh).
# - CMMN_LB / LIBRARY_PATH - override the common library and native library directories.
# - TMPDIR - default of java.io.tmpdir.
# - JVM_SECURITY_PROPERTIES_OVERRIDE - switch for java.security.properties.
# - LAUNCH_COMPONENT - directory of the unpacked component (JAR and scripts location).
# - QUICK_START, SHARED_CLASSES_OPTS, ADD_OPENS, LIBPATH, JAVA_BIN_DIR, COMMON_LIB,
#   JVM_SECURITY_PROPERTIES, CUSTOM_JVM_OPTS - computed by the sourced scripts.
#
# JVM-level options classified launcher by design Q7 (jvm-system-properties.txt):
# -Dfile.encoding, -Dibm.serversocket.recover, -Djava.io.tmpdir, -Djava.library.path,
# -Djava.protocol.handler.pkgs, -Djavax.net.debug, -Djdk.tls.client.cipherSuites,
# -Dloader.path, -Djava.security.properties.

# JAR file location
if [ -n "${LAUNCH_COMPONENT}" ]; then
    JAR_FILE="${LAUNCH_COMPONENT}/apiml-lite.jar"
    . "scripts/apiml-common-scripts.sh"
    . "scripts/parse_jvm_args.sh"
else
    JAR_FILE="$(pwd)/bin/apiml-lite.jar"
    . "$(pwd)/bin/apiml-common-scripts.sh"
    . "$(pwd)/bin/parse_jvm_args.sh"
fi
echo "jar file: ${JAR_FILE}"

# APIML-lite loader path (includes IRRRacf.jar on z/OS)
if [ "$(uname)" = "OS/390" ]; then
    APIML_LOADER_PATH=${COMMON_LIB},/usr/include/java_classes/IRRRacf.jar
else
    APIML_LOADER_PATH=${COMMON_LIB}
fi

# Check if the directory containing the shared JARs was set and append it to the loader path
if [ -n "${ZWE_GATEWAY_SHARED_LIBS}" ]; then
    APIML_LOADER_PATH=${ZWE_GATEWAY_SHARED_LIBS},${APIML_LOADER_PATH}
fi
if [ -n "${ZWE_DISCOVERY_SHARED_LIBS}" ]; then
    APIML_LOADER_PATH=${ZWE_DISCOVERY_SHARED_LIBS},${APIML_LOADER_PATH}
fi
echo "Setting loader path: ${APIML_LOADER_PATH}"

# Gateway-specific library path
if [ -n "${ZWE_GATEWAY_LIBRARY_PATH}" ]; then
    LIBPATH="$LIBPATH":"${ZWE_GATEWAY_LIBRARY_PATH}"
fi

# Design Q10: one warning when no merged zowe.yaml is readable, then start with the
# packaged Spring defaults
if [ ! -r "${ZWE_HA_INSTANCE_CONFIG:-}" ] && [ ! -r "${ZWE_CLI_PARAMETER_CONFIG:-}" ]; then
    echo "WARN: Neither ZWE_HA_INSTANCE_CONFIG nor ZWE_CLI_PARAMETER_CONFIG points to a readable merged zowe.yaml. No configuration is loaded from zowe.yaml; API ML starts with its packaged defaults." >&2
fi

# Default JSSE client cipher suites, kept for -Djdk.tls.client.cipherSuites only
# (design Q7 launcher classification; reference apiml-common-scripts.sh:226,231,235)
DEFAULT_CIPHERS="TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,TLS_DHE_RSA_WITH_AES_256_GCM_SHA384,TLS_DHE_DSS_WITH_AES_256_GCM_SHA384,TLS_DHE_RSA_WITH_AES_128_GCM_SHA256,TLS_DHE_DSS_WITH_AES_128_GCM_SHA256,TLS_ECDH_ECDSA_WITH_AES_256_GCM_SHA384,TLS_ECDH_RSA_WITH_AES_256_GCM_SHA384,TLS_ECDH_ECDSA_WITH_AES_128_GCM_SHA256,TLS_ECDH_RSA_WITH_AES_128_GCM_SHA256,TLS_RSA_WITH_AES_256_GCM_SHA384,TLS_RSA_WITH_AES_128_GCM_SHA256,TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256,TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256,TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA384,TLS_AES_128_GCM_SHA256,TLS_AES_256_GCM_SHA384,TLS_RSA_WITH_AES_256_CBC_SHA256,TLS_RSA_WITH_AES_128_CBC_SHA256,TLS_RSA_WITH_AES_256_CBC_SHA,TLS_RSA_WITH_AES_128_CBC_SHA,TLS_EMPTY_RENEGOTIATION_INFO_SCSV"

APIML_CODE=AG
_BPXK_AUTOCVT=OFF
_BPX_JOBNAME=${ZWE_zowe_job_prefix}${APIML_CODE} ${JAVA_BIN_DIR}java \
    -Xms${ZWE_configs_heap_init:-${ZWE_components_gateway_heap_init:-32}}m -Xmx${ZWE_configs_heap_max:-${ZWE_components_gateway_heap_max:-512}}m \
    -XX:+ExitOnOutOfMemoryError \
    ${QUICK_START} \
    ${SHARED_CLASSES_OPTS} \
    ${ADD_OPENS} \
    ${JVM_SECURITY_PROPERTIES} \
    ${CUSTOM_JVM_OPTS} \
    -Dfile.encoding=UTF-8 \
    -Dibm.serversocket.recover=true \
    -Djava.io.tmpdir=${TMPDIR:-/tmp} \
    -Djava.library.path=${LIBPATH} \
    -Djava.protocol.handler.pkgs=com.ibm.crypto.provider \
    -Djavax.net.debug=${ZWE_configs_sslDebug:-${ZWE_components_gateway_sslDebug:-${ZWE_components_discovery_sslDebug:-}}} \
    -Djdk.tls.client.cipherSuites=${ZWE_configs_zowe_network_client_tls_ciphers:-${ZWE_components_gateway_zowe_network_client_tls_ciphers:-${ZWE_zowe_network_client_tls_ciphers:-${ZWE_configs_zowe_network_server_tls_ciphers:-${ZWE_components_gateway_zowe_network_server_tls_ciphers:-${ZWE_zowe_network_server_tls_ciphers:-${DEFAULT_CIPHERS}}}}}}} \
    -Dloader.path=${APIML_LOADER_PATH} \
    -jar "${JAR_FILE}" &

pid=$!
echo "pid=${pid}"

wait %1
