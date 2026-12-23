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

# JVM-level helpers for the APIML launcher (#5168 AC 5).
#
# This script is sourced by the thin start.sh. It derives no configuration: every
# configuration value is read from the merged zowe.yaml by the Java loader
# (ZoweYamlEnvironmentPostProcessor in the apiml module).
#
# Usage: . "${SCRIPT_DIR}/apiml-common-scripts.sh"
#
# After sourcing, the following JVM-level variables will be set:
#   - QUICK_START (z/OS only)
#   - SHARED_CLASSES_OPTS (z/OS only)
#   - COMMON_LIB
#   - LIBRARY_PATH
#   - LIBPATH
#   - ADD_OPENS
#   - JVM_SECURITY_PROPERTIES
#   - JAVA_BIN_DIR

################################################################################
# Common library path setup
################################################################################
if [ -z "${CMMN_LB}" ]; then
    if [ -d "apiml-common-lib/bin/BOOT-INF/lib/" ]; then
        COMMON_LIB="apiml-common-lib/bin/BOOT-INF/lib/"
    else
        COMMON_LIB="../apiml-common-lib/bin/BOOT-INF/lib/"
    fi
else
    COMMON_LIB="${CMMN_LB}"
fi

if [ -z "${LIBRARY_PATH}" ]; then
    if [ -d "common-java-lib/bin/" ]; then
        LIBRARY_PATH="common-java-lib/bin/"
    else
        LIBRARY_PATH="../common-java-lib/bin/"
    fi
fi

################################################################################
# JVM security properties (JVM-level: java.security.properties is classified
# launcher by design Q7, the JVM reads it during security initialization)
################################################################################
JVM_SECURITY_PROPERTIES=""
if [ "${JVM_SECURITY_PROPERTIES_OVERRIDE:-false}" = "true" ]; then
    if [ -f "apiml-common-lib/bin/jvm.security.override.properties" ]; then
        JVM_SECURITY_PROPERTIES="-Djava.security.properties=apiml-common-lib/bin/jvm.security.override.properties"
    else
        JVM_SECURITY_PROPERTIES="-Djava.security.properties=../apiml-common-lib/bin/jvm.security.override.properties"
    fi
fi

################################################################################
# Platform detection: z/OS JVM options
################################################################################
if [ "$(uname)" = "OS/390" ]; then
    QUICK_START="-Xquickstart"
    SHARED_CLASSES_OPTS="-Xshareclasses:name=apiml_shared_classes,nonfatal,silent"
fi

################################################################################
# LIBPATH setup
################################################################################
LIBPATH="$LIBPATH":"/lib"
LIBPATH="$LIBPATH":"/usr/lib"
LIBPATH="$LIBPATH":"${JAVA_HOME}/bin"
LIBPATH="$LIBPATH":"${JAVA_HOME}/bin/classic"
LIBPATH="$LIBPATH":"${JAVA_HOME}/bin/j9vm"
LIBPATH="$LIBPATH":"${JAVA_HOME}/lib/s390x/classic"
LIBPATH="$LIBPATH":"${JAVA_HOME}/lib/s390x/default"
LIBPATH="$LIBPATH":"${JAVA_HOME}/lib/s390x/j9vm"
LIBPATH="$LIBPATH":"${LIBRARY_PATH}"

################################################################################
# Java module opens for reflection
################################################################################
ADD_OPENS="--add-opens=java.base/java.lang=ALL-UNNAMED
        --add-opens=java.base/java.lang.invoke=ALL-UNNAMED
        --add-opens=java.base/java.nio.channels.spi=ALL-UNNAMED
        --add-opens=java.base/java.util=ALL-UNNAMED
        --add-opens=java.base/java.util.concurrent=ALL-UNNAMED
        --add-opens=java.base/javax.net.ssl=ALL-UNNAMED
        --add-opens=java.base/sun.nio.ch=ALL-UNNAMED
        --add-opens=java.base/java.io=ALL-UNNAMED"

################################################################################
# Java binary directory
################################################################################
if [ -n "${ZWE_java_home}" ]; then
    JAVA_BIN_DIR=${ZWE_java_home}/bin/
fi
