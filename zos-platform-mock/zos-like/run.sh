#!/bin/sh
# Starts a packaged API ML on Linux the way it starts on z/OS: through the unchanged bin/start.sh,
# configured only with the ZWE_* variables zwe exports from zowe.yaml.
#
# What makes start.sh and API ML take their z/OS paths:
#   - uname answers OS/390 (zos-like/bin/uname), so start.sh adds the "zos" profile, -Xquickstart,
#     -Xshareclasses and the loader path /usr/include/java_classes/IRRRacf.jar
#   - that path holds the z/OS platform mock jar, so the SAF, PassTicket, audit and JZOS classes API ML
#     looks up by name exist and answer from the scenario file
#
# Required:
#   APIML_PACKAGE_DIR  unzipped apiml-package (contains bin/start.sh and bin/apiml.jar)
#   ZOS_MOCK_JAR       zos-platform-mock jar
#   ZWE_java_home      IBM Semeru (OpenJ9) Java, the JVM family used on z/OS
#   ZWE_*              the configuration of the instance
# Optional:
#   ZOS_MOCK_SCENARIO  scenario file; the default scenario of the mock is used without it
#
# Never use this on a real system: the mock accepts the users and passwords of the scenario file.
set -e

HERE=$(cd "$(dirname "$0")" && pwd)
RACF_JAR=/usr/include/java_classes/IRRRacf.jar

fail() {
    echo "zos-like: $1" >&2
    exit 1
}

[ -f "${APIML_PACKAGE_DIR:-}/bin/start.sh" ] || fail "APIML_PACKAGE_DIR must point to an unzipped apiml-package"
[ -f "${ZOS_MOCK_JAR:-}" ] || fail "ZOS_MOCK_JAR must point to the zos-platform-mock jar"
[ -x "${ZWE_java_home:-}/bin/java" ] || fail "ZWE_java_home must point to a Java home"
if [ "$(/usr/bin/uname 2>/dev/null || /bin/uname)" = "OS/390" ]; then
    fail "this is z/OS; the platform mock must not be used here"
fi
if ! "${ZWE_java_home}/bin/java" -version 2>&1 | grep -q "OpenJ9"; then
    fail "ZWE_java_home is not IBM Semeru (OpenJ9); start.sh passes OpenJ9 options on z/OS"
fi

mock_jar=$(cd "$(dirname "$ZOS_MOCK_JAR")" && pwd)/$(basename "$ZOS_MOCK_JAR")
if [ -L "$RACF_JAR" ]; then
    ln -sfn "$mock_jar" "$RACF_JAR"
elif [ -e "$RACF_JAR" ]; then
    fail "$RACF_JAR exists and is not a link created by this script"
else
    mkdir -p "$(dirname "$RACF_JAR")" || fail "cannot create $(dirname "$RACF_JAR"); run as root or create the link first"
    ln -s "$mock_jar" "$RACF_JAR"
fi

PATH="$HERE/bin:$PATH"
JAVA_HOME="$ZWE_java_home"
export PATH JAVA_HOME
[ -z "${ZOS_MOCK_SCENARIO:-}" ] || export ZOS_MOCK_SCENARIO

echo "zos-like: uname=$(uname), loader path $RACF_JAR -> $mock_jar, scenario ${ZOS_MOCK_SCENARIO:-<default>}"
cd "$APIML_PACKAGE_DIR"
exec sh bin/start.sh
